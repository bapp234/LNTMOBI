package com.lnt.mobi.ui

import android.Manifest
import android.app.Activity
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.net.VpnService
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import android.view.View
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import com.lnt.mobi.BuildConfig
import com.lnt.mobi.R
import com.lnt.mobi.boost.DeepBoostCommandBuilder
import com.lnt.mobi.boost.ShizukuBridge
import com.lnt.mobi.boost.ShizukuStatus
import com.lnt.mobi.databinding.ActivityMainBinding
import com.lnt.mobi.databinding.ItemFindingBinding
import com.lnt.mobi.oem.OemAdapter
import com.lnt.mobi.profiler.AndroidDeviceProfiler
import com.lnt.mobi.profiler.DeviceProfileReport
import com.lnt.mobi.profiler.DiagnosisFinding
import com.lnt.mobi.profiler.OemActionType
import com.lnt.mobi.profiler.Severity
import com.lnt.mobi.shield.AppInventoryScanner
import com.lnt.mobi.shield.DndShieldController
import com.lnt.mobi.shield.InstalledAppInfo
import com.lnt.mobi.shield.NetworkShieldVpnService
import com.lnt.mobi.shield.ShieldRuleEngine
import com.lnt.mobi.shield.ShieldStateStore
import com.lnt.mobi.shield.StaleSessionReconciler
import rikka.shizuku.Shizuku
import java.util.Locale
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors

class MainActivity : AppCompatActivity() {

    private lateinit var binding: ActivityMainBinding
    private lateinit var profiler: AndroidDeviceProfiler
    private lateinit var powerManager: PowerManager
    private lateinit var shizukuBridge: ShizukuBridge
    private val workerExecutor: ExecutorService = Executors.newSingleThreadExecutor()

    private var cachedInstalledApps: List<InstalledAppInfo> = emptyList()
    private var cachedBlockedPackages: List<String> = emptyList()

    private val vpnConsentLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == Activity.RESULT_OK) {
            startShieldService()
        } else {
            Toast.makeText(this, "Cần đồng ý VPN cục bộ để chặn mạng app nền", Toast.LENGTH_SHORT).show()
        }
    }

    private val notifPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) {
        proceedStartShieldWithVpnConsent()
    }

    // Event-driven thermal callback: registered ONLY while Activity is resumed (0% CPU in background)
    private val thermalListener = PowerManager.OnThermalStatusChangedListener {
        runScan()
    }

    private val shieldStateReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            renderShieldCard()
        }
    }

    private val shizukuPermissionListener = Shizuku.OnRequestPermissionResultListener { requestCode, _ ->
        if (requestCode == ShizukuBridge.SHIZUKU_PERMISSION_REQUEST_CODE) {
            runOnUiThread { renderShizukuCard() }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)

        profiler = AndroidDeviceProfiler(applicationContext)
        powerManager = getSystemService(Context.POWER_SERVICE) as PowerManager
        shizukuBridge = ShizukuBridge(applicationContext)
        runCatching { Shizuku.addRequestPermissionResultListener(shizukuPermissionListener) }

        binding.tvAppTitle.text = "${getString(R.string.app_name)} ${BuildConfig.VERSION_NAME}"
        binding.btnRescan.setOnClickListener { runScan() }
        binding.btnToggleShield.setOnClickListener { onToggleShieldClicked() }
        binding.btnCloseUiForGame.setOnClickListener { finishAndRemoveTask() }
        binding.btnSelectApps.setOnClickListener { showBlockedAppsDialog() }
        binding.btnDndSetup.setOnClickListener {
            OemAdapter.openDndPolicySettings(this)
            Toast.makeText(this, "Bật quyền 'Không làm phiền' cho LNTMOBI để chặn pop-up trong trận", Toast.LENGTH_LONG).show()
        }
        binding.btnBatterySetup.setOnClickListener {
            OemAdapter.openAction(this, OemActionType.BATTERY_OPTIMIZATION, Build.MANUFACTURER.orEmpty())
            Toast.makeText(this, "Đặt LNTMOBI thành 'Không hạn chế' để ROM không tắt Shield giữa trận", Toast.LENGTH_LONG).show()
        }

        binding.btnPreGameCoolBoost.setOnClickListener { showGamePickerAndPreGameCoolBoost() }
        binding.btnDownscale75.setOnClickListener { showGamePickerAndApplyDownscale("0.75") }
        binding.btnDownscale85.setOnClickListener { showGamePickerAndApplyDownscale("0.85") }
        binding.btnResetGame.setOnClickListener { showGamePickerAndReset() }
        binding.btnStandbyRestrict.setOnClickListener { applyStandbyRestricted() }
        binding.btnStandbyRestore.setOnClickListener { restoreStandbyBuckets() }
    }

    override fun onResume() {
        super.onResume()
        if (StaleSessionReconciler.reconcile(this)) {
            Toast.makeText(
                this,
                "Phát hiện hệ thống đã tắt Shield ngầm — đã tự khôi phục DND sạch sẽ",
                Toast.LENGTH_LONG
            ).show()
        }
        runCatching { powerManager.addThermalStatusListener(thermalListener) }
        ContextCompat.registerReceiver(
            this,
            shieldStateReceiver,
            IntentFilter(NetworkShieldVpnService.ACTION_SHIELD_STATE_CHANGED),
            ContextCompat.RECEIVER_NOT_EXPORTED
        )
        runScan()
        refreshAppsAndShieldCard()
        renderShizukuCard()
    }

    override fun onPause() {
        runCatching { powerManager.removeThermalStatusListener(thermalListener) }
        runCatching { unregisterReceiver(shieldStateReceiver) }
        super.onPause()
    }

    override fun onDestroy() {
        runCatching { Shizuku.removeRequestPermissionResultListener(shizukuPermissionListener) }
        shizukuBridge.release()
        workerExecutor.shutdownNow()
        super.onDestroy()
    }

    private fun renderShizukuCard() {
        val status = shizukuBridge.getStatus()
        binding.tvShizukuStatus.text = status.label

        when (status) {
            ShizukuStatus.READY -> {
                binding.tvShizukuStatus.setTextColor(ContextCompat.getColor(this, R.color.severity_ok))
                binding.tvShizukuSummary.text =
                    "Giảm tải GPU ~44% bằng Game Downscale (Android 12+) và ép app nền vào Standby Restricted (+RAM trống mà không cắt mạng khi mở app)."
                binding.btnShizukuAction.visibility = View.GONE
                binding.layoutShizukuControls.visibility = View.VISIBLE
                binding.layoutGameDownscaleRow.visibility =
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) View.VISIBLE else View.GONE
            }
            ShizukuStatus.PERMISSION_REQUIRED -> {
                binding.tvShizukuStatus.setTextColor(ContextCompat.getColor(this, R.color.severity_warn))
                binding.tvShizukuSummary.text =
                    "Shizuku đang chạy! Bấm cấp quyền 1 lần để mở khóa Game Downscale 0.75x và Standby Restricted (+2GB RAM)."
                binding.btnShizukuAction.visibility = View.VISIBLE
                binding.btnShizukuAction.text = "Cấp quyền Shizuku"
                binding.btnShizukuAction.setOnClickListener { shizukuBridge.requestPermission() }
                binding.layoutShizukuControls.visibility = View.GONE
            }
            ShizukuStatus.NOT_RUNNING -> {
                binding.tvShizukuStatus.setTextColor(ContextCompat.getColor(this, R.color.severity_warn))
                binding.tvShizukuSummary.text =
                    "Đã cài Shizuku nhưng dịch vụ chưa khởi chạy. Mở Shizuku để kích hoạt (không cần Root) — hoặc dùng Hard Shield bên trên không cần Shizuku."
                binding.btnShizukuAction.visibility = View.VISIBLE
                binding.btnShizukuAction.text = "Mở Shizuku"
                binding.btnShizukuAction.setOnClickListener { shizukuBridge.openShizukuOrGuide() }
                binding.layoutShizukuControls.visibility = View.GONE
            }
            ShizukuStatus.NOT_INSTALLED -> {
                binding.tvShizukuStatus.setTextColor(ContextCompat.getColor(this, R.color.text_secondary))
                binding.tvShizukuSummary.text =
                    "Tùy chọn nâng cao không Root: cài Shizuku (Wireless ADB) để mở Game Downscale 0.75x (mát máy, tăng FPS) & Standby Restricted."
                binding.btnShizukuAction.visibility = View.VISIBLE
                binding.btnShizukuAction.text = "Hướng dẫn cài Shizuku"
                binding.btnShizukuAction.setOnClickListener { shizukuBridge.openShizukuOrGuide() }
                binding.layoutShizukuControls.visibility = View.GONE
            }
        }
    }

    private fun pickCandidateGames(): List<InstalledAppInfo> {
        val games = cachedInstalledApps.filter { app ->
            !app.isSystemApp && (app.isGame || ShieldRuleEngine.isProtected(app)) &&
                !app.packageName.startsWith("com.lnt.mobi") &&
                !app.packageName.contains("bank") &&
                !app.packageName.contains("momo") &&
                !app.packageName.contains("vnpay") &&
                !app.packageName.contains("zalopay") &&
                !app.packageName.contains("keyboard") &&
                !app.packageName.contains("inputmethod")
        }
        return games.ifEmpty {
            cachedInstalledApps.filter { !it.isSystemApp && !it.packageName.startsWith("com.lnt.mobi") }
        }
    }

    private fun showGamePickerAndPreGameCoolBoost() {
        val candidates = pickCandidateGames()
        if (candidates.isEmpty()) {
            Toast.makeText(this, "Đang tải danh sách game...", Toast.LENGTH_SHORT).show()
            refreshAppsAndShieldCard()
            return
        }

        val labels = candidates.map { "${it.label} (${it.packageName})" }.toTypedArray()
        AlertDialog.Builder(this)
            .setTitle("Vào Trận Mát Máy (0.75x + Xả RAM nền)")
            .setItems(labels) { _, which ->
                val target = candidates[which]
                val commands = DeepBoostCommandBuilder.buildPreGameCoolBoostCommands(
                    gamePackage = target.packageName,
                    scale = "0.75",
                    backgroundPackages = cachedBlockedPackages
                )
                executeShizukuCommands(
                    commands = commands,
                    successMessage = "Đã xả RAM nền (${cachedBlockedPackages.size} app) + bật Mát Máy 0.75x cho ${target.label}",
                    rescanAfter = true
                )
            }
            .setNegativeButton("Hủy", null)
            .show()
    }

    private fun showGamePickerAndApplyDownscale(scale: String) {
        val candidates = pickCandidateGames()
        if (candidates.isEmpty()) {
            Toast.makeText(this, "Đang tải danh sách game...", Toast.LENGTH_SHORT).show()
            refreshAppsAndShieldCard()
            return
        }

        val labels = candidates.map { "${it.label} (${it.packageName})" }.toTypedArray()
        AlertDialog.Builder(this)
            .setTitle("Chọn game áp dụng Mát Máy ${scale}x")
            .setItems(labels) { _, which ->
                val target = candidates[which]
                executeShizukuCommands(
                    commands = DeepBoostCommandBuilder.buildCoolDownscaleCommands(target.packageName, scale),
                    successMessage = "Đã bật Downscale Mát Máy ${scale}x cho ${target.label}"
                )
            }
            .setNegativeButton("Hủy", null)
            .show()
    }

    private fun showGamePickerAndReset() {
        val candidates = pickCandidateGames()
        if (candidates.isEmpty()) return

        val labels = candidates.map { it.label }.toTypedArray()
        AlertDialog.Builder(this)
            .setTitle("Khôi phục độ phân giải mặc định cho game")
            .setItems(labels) { _, which ->
                val target = candidates[which]
                executeShizukuCommands(
                    commands = listOf(DeepBoostCommandBuilder.buildGameResetCommand(target.packageName)),
                    successMessage = "Đã khôi phục mặc định cho ${target.label}"
                )
            }
            .setNegativeButton("Hủy", null)
            .show()
    }

    private fun applyStandbyRestricted() {
        val targets = cachedBlockedPackages
        if (targets.isEmpty()) {
            Toast.makeText(this, "Chưa có app nền nào trong danh sách hạn chế", Toast.LENGTH_SHORT).show()
            return
        }
        executeShizukuCommands(
            commands = DeepBoostCommandBuilder.buildStandbyRestrictedCommands(targets),
            successMessage = "Đã ép ${targets.size} app nền vào Standby Restricted — đang quét lại RAM trống!",
            rescanAfter = true
        )
    }

    private fun restoreStandbyBuckets() {
        val targets = cachedBlockedPackages
        if (targets.isEmpty()) return
        executeShizukuCommands(
            commands = DeepBoostCommandBuilder.buildStandbyRestoreCommands(targets),
            successMessage = "Đã nhả giới hạn nền cho ${targets.size} app"
        )
    }

    private fun executeShizukuCommands(
        commands: List<Array<String>>,
        successMessage: String,
        rescanAfter: Boolean = false
    ) {
        if (workerExecutor.isShutdown) return
        Toast.makeText(this, "Đang áp dụng qua Shizuku...", Toast.LENGTH_SHORT).show()
        workerExecutor.execute {
            val result = shizukuBridge.runCommands(commands)
            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                if (result.succeeded > 0 && result.failed == 0) {
                    Toast.makeText(this, successMessage, Toast.LENGTH_LONG).show()
                } else {
                    Toast.makeText(
                        this,
                        "Hoàn tất: ${result.succeeded} thành công, ${result.failed} lỗi (${result.lastMessage})",
                        Toast.LENGTH_LONG
                    ).show()
                }
                if (rescanAfter) runScan()
            }
        }
    }

    private fun onToggleShieldClicked() {
        val state = ShieldStateStore.load(this)
        if (state.shieldActive) {
            startService(NetworkShieldVpnService.stopIntent(this))
            return
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            notifPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        } else {
            proceedStartShieldWithVpnConsent()
        }
    }

    private fun proceedStartShieldWithVpnConsent() {
        val prepareIntent = VpnService.prepare(this)
        if (prepareIntent == null) {
            startShieldService()
        } else {
            vpnConsentLauncher.launch(prepareIntent)
        }
    }

    private fun startShieldService() {
        val packages = cachedBlockedPackages.ifEmpty { null }
        ContextCompat.startForegroundService(this, NetworkShieldVpnService.startIntent(this, packages))
    }

    private fun refreshAppsAndShieldCard() {
        if (workerExecutor.isShutdown) return
        workerExecutor.execute {
            val apps = AppInventoryScanner.scanInstalledApps(applicationContext)
            val state = ShieldStateStore.load(applicationContext)
            val effective = ShieldRuleEngine.resolveEffectiveBlockedPackages(
                installedApps = apps,
                userForcedBlocked = state.userForcedBlocked,
                userWhitelisted = state.userWhitelisted
            )
            runOnUiThread {
                if (!isFinishing && !isDestroyed) {
                    cachedInstalledApps = apps
                    cachedBlockedPackages = effective
                    renderShieldCard()
                }
            }
        }
    }

    private fun renderShieldCard() {
        val state = ShieldStateStore.load(this)
        val paused = state.pausedUntilMs > System.currentTimeMillis()
        val dndGranted = DndShieldController.hasPermission(this)
        val batteryExempt = OemAdapter.isIgnoringBatteryOptimizations(this)

        binding.btnDndSetup.text = if (dndGranted) "Pop-up ✓" else getString(R.string.shield_btn_dnd)
        binding.btnBatterySetup.text = if (batteryExempt) "Chống tắt ✓" else getString(R.string.shield_btn_battery)

        val previewNames = cachedInstalledApps
            .filter { it.packageName in cachedBlockedPackages }
            .take(4)
            .joinToString(", ") { it.label }

        when {
            state.shieldActive && paused -> {
                binding.tvShieldStatus.text = "TẠM MỞ MẠNG"
                binding.tvShieldStatus.setTextColor(ContextCompat.getColor(this, R.color.severity_warn))
                binding.tvShieldSummary.text = "Đang tạm mở mạng 2 phút để nhận tin nhắn/OTP — sẽ tự bật Shield lại."
                binding.btnToggleShield.text = getString(R.string.shield_btn_disable)
                binding.btnCloseUiForGame.visibility = View.VISIBLE
            }
            state.shieldActive -> {
                binding.tvShieldStatus.text = "ĐANG BẬT"
                binding.tvShieldStatus.setTextColor(ContextCompat.getColor(this, R.color.severity_ok))
                val dndText = if (dndGranted) " + chặn Pop-up DND" else " (chưa bật quyền DND)"
                binding.tvShieldSummary.text =
                    "Đang chặn mạng nền ${state.blockedCount} app$dndText trên tiến trình riêng :shield. Game & hệ thống đi thẳng 0ms. Bấm đóng giao diện dưới để xả toàn bộ RAM UI trước khi vào trận."
                binding.btnToggleShield.text = getString(R.string.shield_btn_disable)
                binding.btnCloseUiForGame.visibility = View.VISIBLE
            }
            else -> {
                binding.tvShieldStatus.text = "ĐANG TẮT"
                binding.tvShieldStatus.setTextColor(ContextCompat.getColor(this, R.color.text_secondary))
                val listPreview = if (previewNames.isNotEmpty()) " ($previewNames...)" else ""
                binding.tvShieldSummary.text =
                    "Sẵn sàng chặn mạng nền ${cachedBlockedPackages.size} app$listPreview. Game (Liên Quân...) đi thẳng card mạng thật 0ms. Có thể thêm nút 'LNTMOBI Shield' lên thanh cài đặt nhanh để bật/tắt ngay trong trận."
                binding.btnToggleShield.text = getString(R.string.shield_btn_enable)
                binding.btnCloseUiForGame.visibility = View.GONE
            }
        }
    }

    private fun showBlockedAppsDialog() {
        val configurableApps = cachedInstalledApps.filter { !it.isSystemApp && !ShieldRuleEngine.isProtected(it) }
        if (configurableApps.isEmpty()) {
            Toast.makeText(this, "Đang tải danh sách ứng dụng...", Toast.LENGTH_SHORT).show()
            refreshAppsAndShieldCard()
            return
        }

        val currentBlockedSet = cachedBlockedPackages.toHashSet()
        val labels = configurableApps.map { it.label }.toTypedArray()
        val checked = BooleanArray(configurableApps.size) { i ->
            configurableApps[i].packageName in currentBlockedSet
        }

        AlertDialog.Builder(this)
            .setTitle("App bị chặn nền / Standby Restricted")
            .setMultiChoiceItems(labels, checked) { _, which, isChecked ->
                checked[which] = isChecked
            }
            .setPositiveButton("Lưu") { _, _ ->
                val forcedBlocked = HashSet<String>()
                val whitelisted = HashSet<String>()
                for (i in configurableApps.indices) {
                    val app = configurableApps[i]
                    val defaultBlocked = ShieldRuleEngine.isDefaultBlocked(app)
                    if (checked[i] && !defaultBlocked) {
                        forcedBlocked.add(app.packageName)
                    } else if (!checked[i] && defaultBlocked) {
                        whitelisted.add(app.packageName)
                    }
                }
                ShieldStateStore.update(this) {
                    it.copy(userForcedBlocked = forcedBlocked, userWhitelisted = whitelisted)
                }
                refreshAppsAndShieldCard()
                if (ShieldStateStore.load(this).shieldActive) {
                    Toast.makeText(this, "Đã lưu — tắt/bật lại Shield để áp dụng danh sách mới", Toast.LENGTH_SHORT).show()
                }
            }
            .setNegativeButton("Hủy", null)
            .show()
    }

    private fun runScan() {
        if (workerExecutor.isShutdown) return
        workerExecutor.execute {
            val report = profiler.captureReport()
            runOnUiThread {
                if (!isFinishing && !isDestroyed) {
                    renderReport(report)
                }
            }
        }
    }

    private fun renderReport(report: DeviceProfileReport) {
        val caps = report.capabilities
        val mem = report.memory
        val thermal = report.thermal
        val storage = report.storage

        binding.tvDeviceSubtitle.text =
            "${caps.manufacturer} ${caps.model} • Android ${Build.VERSION.RELEASE} (API ${caps.apiLevel}) • ${caps.ramTier.label}"

        val overallColor = severityColor(report.overallSeverity)
        binding.tvOverallBadge.text = report.overallSeverity.label
        binding.tvOverallBadge.setTextColor(overallColor)

        binding.tvRamValue.text = "${mem.availRamMb} MB (${mem.freeRamPercent}%)"
        binding.tvRamSub.text = "Tổng RAM thật: ${mem.totalRamMb} MB"

        when {
            !mem.meminfoReadable -> {
                binding.tvSwapValue.text = "N/A"
                binding.tvSwapSub.text = getString(R.string.swap_unavailable)
            }
            mem.swapTotalMb <= 0L -> {
                binding.tvSwapValue.text = "0 MB"
                binding.tvSwapSub.text = getString(R.string.swap_disabled)
            }
            else -> {
                binding.tvSwapValue.text = "${mem.swapUsedMb} / ${mem.swapTotalMb} MB"
                binding.tvSwapSub.text = "Đang dùng ${mem.swapUsedPercent}% Swap"
            }
        }

        binding.tvThermalValue.text = thermal.statusLabel
        binding.tvThermalSub.text = when {
            thermal.cpuThrottlePercent != null && thermal.cpuThrottlePercent > 0 && thermal.bigCoreMaxMhz != null ->
                "Bóp xung -${thermal.cpuThrottlePercent}% (A75 còn ${thermal.bigCoreMaxMhz} MHz)"
            thermal.headroomForecast != null ->
                String.format(Locale.US, "Headroom 10s: %.0f%%", thermal.headroomForecast * 100f)
            else -> "Theo dõi sự kiện nhiệt OS"
        }

        binding.tvStorageValue.text = String.format(Locale.US, "%.1f GB", storage.freeGb)
        binding.tvStorageSub.text = String.format(
            Locale.US,
            "Trống %d%% / %.1f GB",
            storage.freePercent,
            storage.totalGb
        )

        binding.tvOemHint.text =
            getString(R.string.oem_guide_prefix) + OemAdapter.virtualRamPathHint(caps.manufacturer)

        renderFindings(report.findings, caps.manufacturer)
    }

    private fun renderFindings(findings: List<DiagnosisFinding>, manufacturer: String) {
        binding.findingsContainer.removeAllViews()
        for (finding in findings) {
            val itemBinding = ItemFindingBinding.inflate(layoutInflater, binding.findingsContainer, false)
            val color = severityColor(finding.severity)

            itemBinding.severityBar.setBackgroundColor(color)
            itemBinding.tvSeverity.text = finding.severity.label
            itemBinding.tvSeverity.setTextColor(color)
            itemBinding.tvTitle.text = finding.title
            itemBinding.tvDetail.text = finding.detail

            if (finding.actionLabel != null && finding.actionType != OemActionType.NONE) {
                itemBinding.btnAction.visibility = View.VISIBLE
                itemBinding.btnAction.text = finding.actionLabel
                itemBinding.btnAction.setOnClickListener {
                    if (finding.actionType == OemActionType.VIRTUAL_RAM_SETTINGS) {
                        Toast.makeText(
                            this,
                            OemAdapter.virtualRamPathHint(manufacturer),
                            Toast.LENGTH_LONG
                        ).show()
                    }
                    OemAdapter.openAction(this, finding.actionType, manufacturer)
                }
            } else {
                itemBinding.btnAction.visibility = View.GONE
            }

            binding.findingsContainer.addView(itemBinding.root)
        }
    }

    private fun severityColor(severity: Severity): Int {
        val colorRes = when (severity) {
            Severity.CRITICAL -> R.color.severity_critical
            Severity.WARN -> R.color.severity_warn
            Severity.OK -> R.color.severity_ok
        }
        return ContextCompat.getColor(this, colorRes)
    }
}
