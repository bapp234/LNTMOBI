package com.lnt.mobi.ui

import android.content.Context
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import android.view.View
import android.widget.Toast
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
import java.util.Locale
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors

class MainActivity : AppCompatActivity() {

    private lateinit var binding: ActivityMainBinding
    private lateinit var profiler: AndroidDeviceProfiler
    private lateinit var powerManager: PowerManager
    private val scanExecutor: ExecutorService = Executors.newSingleThreadExecutor()

    // Event-driven thermal callback: registered ONLY while Activity is resumed (0% CPU in background)
    private val thermalListener = PowerManager.OnThermalStatusChangedListener {
        runScan()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)

        profiler = AndroidDeviceProfiler(applicationContext)
        powerManager = getSystemService(Context.POWER_SERVICE) as PowerManager

        binding.tvAppTitle.text = "${getString(R.string.app_name)} ${BuildConfig.VERSION_NAME}"
        binding.btnRescan.setOnClickListener { runScan() }
    }

    override fun onResume() {
        super.onResume()
        runCatching { powerManager.addThermalStatusListener(thermalListener) }
        runScan()
    }

    override fun onPause() {
        runCatching { powerManager.removeThermalStatusListener(thermalListener) }
        super.onPause()
    }

    override fun onDestroy() {
        scanExecutor.shutdownNow()
        super.onDestroy()
    }

    private fun runScan() {
        if (scanExecutor.isShutdown) return
        scanExecutor.execute {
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
