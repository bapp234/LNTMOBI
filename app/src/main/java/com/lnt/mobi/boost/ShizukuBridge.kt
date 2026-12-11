package com.lnt.mobi.boost

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.content.pm.PackageManager
import android.net.Uri
import android.os.IBinder
import com.lnt.mobi.BuildConfig
import rikka.shizuku.Shizuku
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

enum class ShizukuStatus(val label: String) {
    NOT_INSTALLED("Chưa cài Shizuku"),
    NOT_RUNNING("Shizuku chưa chạy"),
    PERMISSION_REQUIRED("Cần cấp quyền"),
    READY("Sẵn sàng")
}

data class BoostBatchResult(
    val succeeded: Int,
    val failed: Int,
    val lastMessage: String
)

/**
 * Manages optional Shizuku UserService binding with zero background overhead when unused.
 */
class ShizukuBridge(private val context: Context) {

    @Volatile
    private var executor: IShellExecutor? = null
    @Volatile
    private var connectLatch: CountDownLatch? = null

    private val userServiceArgs = Shizuku.UserServiceArgs(
        ComponentName(BuildConfig.APPLICATION_ID, ShizukuShellService::class.java.name)
    )
        .daemon(false)
        .processNameSuffix("shizuku_boost")
        .debuggable(BuildConfig.DEBUG)
        .version(BuildConfig.VERSION_CODE)

    private val connection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName?, service: IBinder?) {
            executor = if (service != null && service.pingBinder()) {
                IShellExecutor.Stub.asInterface(service)
            } else {
                null
            }
            connectLatch?.countDown()
        }

        override fun onServiceDisconnected(name: ComponentName?) {
            executor = null
        }
    }

    fun getStatus(): ShizukuStatus {
        val installed = isShizukuAppInstalled()
        val binderAlive = runCatching { Shizuku.pingBinder() }.getOrDefault(false)
        if (!binderAlive) {
            return if (installed) ShizukuStatus.NOT_RUNNING else ShizukuStatus.NOT_INSTALLED
        }
        val granted = runCatching {
            !Shizuku.isPreV11() && Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED
        }.getOrDefault(false)
        return if (granted) ShizukuStatus.READY else ShizukuStatus.PERMISSION_REQUIRED
    }

    fun requestPermission() {
        runCatching {
            if (Shizuku.pingBinder() && !Shizuku.isPreV11()) {
                Shizuku.requestPermission(SHIZUKU_PERMISSION_REQUEST_CODE)
            }
        }
    }

    fun openShizukuOrGuide() {
        val launchIntent = context.packageManager.getLaunchIntentForPackage(SHIZUKU_PACKAGE)
        if (launchIntent != null) {
            launchIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            runCatching { context.startActivity(launchIntent) }
            return
        }
        val webIntent = Intent(Intent.ACTION_VIEW, Uri.parse("https://shizuku.rikka.app/")).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        runCatching { context.startActivity(webIntent) }
    }

    /**
     * Executes allowlisted commands synchronously on a background worker thread.
     */
    fun runCommands(commands: List<Array<String>>): BoostBatchResult {
        if (getStatus() != ShizukuStatus.READY) {
            return BoostBatchResult(0, commands.size, "Shizuku chưa sẵn sàng")
        }

        val service = ensureBoundService()
            ?: return BoostBatchResult(0, commands.size, "Không kết nối được Shizuku UserService")

        var ok = 0
        var fail = 0
        var lastMsg = "OK"

        for (cmd in commands) {
            val out = runCatching { service.exec(cmd) }
                .getOrElse { ex -> "ERR: ${ex.message ?: "IPC failed"}" }
            lastMsg = out
            if (out.startsWith("OK")) ok++ else fail++
        }

        return BoostBatchResult(ok, fail, lastMsg)
    }

    fun release() {
        executor = null
        runCatching {
            if (Shizuku.pingBinder()) {
                Shizuku.unbindUserService(userServiceArgs, connection, true)
            }
        }
    }

    private fun ensureBoundService(): IShellExecutor? {
        executor?.let { existing ->
            if (existing.asBinder().pingBinder()) return existing
        }

        val latch = CountDownLatch(1)
        connectLatch = latch
        runCatching {
            Shizuku.bindUserService(userServiceArgs, connection)
        }.onFailure {
            return null
        }

        latch.await(4, TimeUnit.SECONDS)
        return executor
    }

    private fun isShizukuAppInstalled(): Boolean {
        return runCatching {
            context.packageManager.getPackageInfo(SHIZUKU_PACKAGE, 0)
            true
        }.getOrDefault(false)
    }

    companion object {
        const val SHIZUKU_PERMISSION_REQUEST_CODE = 4001
        private const val SHIZUKU_PACKAGE = "moe.shizuku.privileged.api"
    }
}
