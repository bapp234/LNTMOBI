package com.lnt.mobi.shield

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.VpnService
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.ParcelFileDescriptor
import android.service.quicksettings.TileService
import android.system.Os
import android.system.OsConstants
import android.system.StructPollfd
import androidx.core.app.NotificationCompat
import com.lnt.mobi.R
import java.io.FileInputStream

/**
 * Isolated (:shield process) zero-overhead local VPN blocker.
 *
 * CRITICAL ARCHITECTURE CHOICE:
 * Uses Builder.addAllowedApplication(pkg) ONLY for noisy background apps.
 * Result: Games (Lien Quan, etc.), Calls, Banking, DNS, and ALL system services
 * bypass the VPN TUN completely at the kernel routing level (0ms latency, 0% CPU).
 * Only listed noisy background apps enter the blackhole TUN and have packets discarded.
 */
class NetworkShieldVpnService : VpnService() {

    private val mainHandler = Handler(Looper.getMainLooper())
    private var tunInterface: ParcelFileDescriptor? = null
    private var drainThread: Thread? = null
    private var currentBlockedPackages: List<String> = emptyList()
    private var isPaused: Boolean = false

    private val resumeRunnable = Runnable {
        if (isPaused) {
            isPaused = false
            activateTunnelAndDnd(currentBlockedPackages)
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                teardownAndStop()
                return START_NOT_STICKY
            }
            ACTION_PAUSE_2M -> {
                pauseForTwoMinutes()
                return START_STICKY
            }
            ACTION_RESUME_NOW -> {
                mainHandler.removeCallbacks(resumeRunnable)
                isPaused = false
                if (currentBlockedPackages.isEmpty()) {
                    currentBlockedPackages = resolveBlockedPackages(null)
                }
                activateTunnelAndDnd(currentBlockedPackages)
                return START_STICKY
            }
            else -> {
                mainHandler.removeCallbacks(resumeRunnable)
                isPaused = false
                val passed = intent?.getStringArrayListExtra(EXTRA_BLOCKED_PACKAGES)
                currentBlockedPackages = resolveBlockedPackages(passed)
                activateTunnelAndDnd(currentBlockedPackages)
                return START_STICKY
            }
        }
    }

    override fun onRevoke() {
        teardownAndStop()
        super.onRevoke()
    }

    override fun onDestroy() {
        mainHandler.removeCallbacks(resumeRunnable)
        closeTunnel()
        DndShieldController.rollback(this)
        ShieldStateStore.update(this) {
            it.copy(shieldActive = false, pausedUntilMs = 0L, blockedCount = 0)
        }
        notifyStateChanged()
        super.onDestroy()
    }

    private fun resolveBlockedPackages(passed: List<String>?): List<String> {
        if (!passed.isNullOrEmpty()) return passed
        val state = ShieldStateStore.load(this)
        val installed = AppInventoryScanner.scanInstalledApps(this)
        return ShieldRuleEngine.resolveEffectiveBlockedPackages(
            installedApps = installed,
            userForcedBlocked = state.userForcedBlocked,
            userWhitelisted = state.userWhitelisted
        )
    }

    private fun activateTunnelAndDnd(blockedPackages: List<String>) {
        ensureNotificationChannel()
        startAsForeground(buildNotification(blockedCount = blockedPackages.size, paused = false))

        closeTunnel()

        var appliedCount = 0
        if (blockedPackages.isNotEmpty()) {
            val builder = Builder()
                .setSession("LNTMOBI Shield")
                .setMtu(1500)
                .setBlocking(true)
                .addAddress("10.254.254.1", 32)
                .addRoute("0.0.0.0", 0)

            runCatching {
                builder.addAddress("fd00:254:254::1", 128)
                builder.addRoute("::", 0)
            }

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                builder.setMetered(false)
            }

            for (pkg in blockedPackages) {
                if (pkg == packageName) continue
                val added = runCatching {
                    builder.addAllowedApplication(pkg)
                    true
                }.getOrDefault(false)
                if (added) appliedCount++
            }

            // Safety guard: NEVER establish an unscoped blackhole VPN if 0 packages were matched
            if (appliedCount > 0) {
                val pfd = runCatching { builder.establish() }.getOrNull()
                if (pfd != null) {
                    tunInterface = pfd
                    runCatching { setUnderlyingNetworks(null) }
                    startDrainThread(pfd)
                } else {
                    // VPN consent was revoked or unavailable; tear down cleanly
                    teardownAndStop()
                    return
                }
            }
        }

        val dndActive = DndShieldController.apply(this)

        ShieldStateStore.update(this) {
            it.copy(
                shieldActive = true,
                pausedUntilMs = 0L,
                blockedCount = appliedCount
            )
        }

        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        nm.notify(
            NOTIFICATION_ID,
            buildNotification(blockedCount = appliedCount, paused = false, dndActive = dndActive)
        )
        notifyStateChanged()
    }

    private fun pauseForTwoMinutes() {
        mainHandler.removeCallbacks(resumeRunnable)
        isPaused = true
        closeTunnel()
        DndShieldController.rollback(this)

        val resumeAt = System.currentTimeMillis() + PAUSE_DURATION_MS
        ShieldStateStore.update(this) {
            it.copy(shieldActive = true, pausedUntilMs = resumeAt)
        }

        ensureNotificationChannel()
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        nm.notify(NOTIFICATION_ID, buildNotification(blockedCount = 0, paused = true))
        notifyStateChanged()

        mainHandler.postDelayed(resumeRunnable, PAUSE_DURATION_MS)
    }

    private fun teardownAndStop() {
        mainHandler.removeCallbacks(resumeRunnable)
        isPaused = false
        closeTunnel()
        DndShieldController.rollback(this)
        ShieldStateStore.update(this) {
            it.copy(shieldActive = false, pausedUntilMs = 0L, blockedCount = 0)
        }
        notifyStateChanged()
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    private fun startDrainThread(pfd: ParcelFileDescriptor) {
        val thread = Thread({
            val buffer = ByteArray(4096)
            val fd = pfd.fileDescriptor
            val pollFds = arrayOf(
                StructPollfd().apply {
                    this.fd = fd
                    this.events = OsConstants.POLLIN.toShort()
                }
            )
            runCatching {
                FileInputStream(fd).use { input ->
                    while (!Thread.currentThread().isInterrupted) {
                        pollFds[0].revents = 0
                        // Sleep inside kernel until a blocked app actually sends a packet (0.0% CPU idle)
                        val ready = Os.poll(pollFds, 1000)
                        if (ready <= 0) continue

                        val revents = pollFds[0].revents.toInt()
                        if ((revents and (OsConstants.POLLERR or OsConstants.POLLHUP or OsConstants.POLLNVAL)) != 0) {
                            break
                        }
                        if ((revents and OsConstants.POLLIN) != 0) {
                            val read = input.read(buffer)
                            if (read < 0) break
                        }
                    }
                }
            }
        }, "lnt-shield-drain")
        thread.isDaemon = true
        thread.start()
        drainThread = thread
    }

    private fun closeTunnel() {
        drainThread?.interrupt()
        drainThread = null
        runCatching { tunInterface?.close() }
        tunInterface = null
    }

    private fun startAsForeground(notification: Notification) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            startForeground(
                NOTIFICATION_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
            )
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
    }

    private fun ensureNotificationChannel() {
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (nm.getNotificationChannel(CHANNEL_ID) != null) return

        val channel = NotificationChannel(
            CHANNEL_ID,
            "LNTMOBI Shield",
            NotificationManager.IMPORTANCE_LOW
        ).apply {
            description = "Trạng thái chặn mạng nền & pop-up khi chơi game"
            setShowBadge(false)
            enableLights(false)
            enableVibration(false)
            setSound(null, null)
        }
        nm.createNotificationChannel(channel)
    }

    private fun buildNotification(
        blockedCount: Int,
        paused: Boolean,
        dndActive: Boolean = false
    ): Notification {
        val stopPending = serviceActionPendingIntent(ACTION_STOP, 101)
        val builder = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_shield_tile)
            .setOngoing(true)
            .setSilent(true)
            .setOnlyAlertOnce(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)

        if (paused) {
            val resumePending = serviceActionPendingIntent(ACTION_RESUME_NOW, 102)
            builder
                .setContentTitle("LNTMOBI Shield đang tạm mở mạng (2 phút)")
                .setContentText("Mạng app nền tạm thông để nhận OTP/tin nhắn — sẽ tự bật lại.")
                .addAction(0, "Bật lại ngay", resumePending)
                .addAction(0, "Tắt Shield", stopPending)
        } else {
            val pausePending = serviceActionPendingIntent(ACTION_PAUSE_2M, 103)
            val dndNote = if (dndActive) " • DND chặn pop-up" else ""
            builder
                .setContentTitle("LNTMOBI Shield đang bật")
                .setContentText("Chặn nền $blockedCount app$dndNote • Game đi thẳng 0ms")
                .addAction(0, "Mở mạng 2p", pausePending)
                .addAction(0, "Tắt Shield", stopPending)
        }

        return builder.build()
    }

    private fun serviceActionPendingIntent(action: String, requestCode: Int): PendingIntent {
        val intent = Intent(this, NetworkShieldVpnService::class.java).setAction(action)
        return PendingIntent.getService(
            this,
            requestCode,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }

    private fun notifyStateChanged() {
        val intent = Intent(ACTION_SHIELD_STATE_CHANGED).setPackage(packageName)
        sendBroadcast(intent)
        runCatching {
            TileService.requestListeningState(
                this,
                ComponentName(this, ShieldTileService::class.java)
            )
        }
    }

    companion object {
        const val ACTION_START = "com.lnt.mobi.action.SHIELD_START"
        const val ACTION_STOP = "com.lnt.mobi.action.SHIELD_STOP"
        const val ACTION_PAUSE_2M = "com.lnt.mobi.action.SHIELD_PAUSE_2M"
        const val ACTION_RESUME_NOW = "com.lnt.mobi.action.SHIELD_RESUME_NOW"
        const val ACTION_SHIELD_STATE_CHANGED = "com.lnt.mobi.action.SHIELD_STATE_CHANGED"
        const val EXTRA_BLOCKED_PACKAGES = "extra_blocked_packages"

        private const val CHANNEL_ID = "lntmobi_shield_channel"
        private const val NOTIFICATION_ID = 2001
        private const val PAUSE_DURATION_MS = 120_000L

        fun startIntent(context: Context, blockedPackages: List<String>? = null): Intent {
            return Intent(context, NetworkShieldVpnService::class.java).apply {
                action = ACTION_START
                if (blockedPackages != null) {
                    putStringArrayListExtra(EXTRA_BLOCKED_PACKAGES, ArrayList(blockedPackages))
                }
            }
        }

        fun stopIntent(context: Context): Intent {
            return Intent(context, NetworkShieldVpnService::class.java).apply {
                action = ACTION_STOP
            }
        }
    }
}
