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
import java.util.Locale
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors

class MainActivity : AppCompatActivity() {

    private lateinit var binding: ActivityMainBinding
    private lateinit var profiler: AndroidDeviceProfiler
    private lateinit var powerManager: PowerManager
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

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)

        profiler = AndroidDeviceProfiler(applicationContext)
        powerManager = getSystemService(Context.POWER_SERVICE) as PowerManager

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
    }

    override fun onResume() {
        super.onResume()
        runCatching { powerManager.addThermalStatusListener(thermalListener) }
        ContextCompat.registerReceiver(
            this,
            shieldStateReceiver,
            IntentFilter(NetworkShieldVpnService.ACTION_SHIELD_STATE_CHANGED),
            ContextCompat.RECEIVER_NOT_EXPORTED
        )
        runScan()
        refreshAppsAndShieldCard()
    }

    override fun onPause() {
        runCatching { powerManager.removeThermalStatusListener(thermalListener) }
        runCatching { unregisterReceiver(shieldStateReceiver) }
        super.onPause()
    }

    override fun onDestroy() {
        workerExecutor.shutdownNow()
        super.onDestroy()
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
            .setTitle("App bị chặn mạng nền khi bật Shield")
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
        binding.tvThermalSub.text = thermal.headroomForecast?.let {
            String.format(Locale.US, "Headroom 10s: %.0f%%", it * 100f)
        } ?: "Theo dõi sự kiện nhiệt OS"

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
