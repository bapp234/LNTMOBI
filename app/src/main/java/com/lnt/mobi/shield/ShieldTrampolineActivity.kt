package com.lnt.mobi.shield

import android.app.Activity
import android.net.VpnService
import android.os.Bundle
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat

/**
 * Transparent 1-shot Activity used only when the Quick Settings Tile needs
 * the user's one-time OS VPN consent, then immediately starts Shield and finishes
 * so zero UI/Graphics RAM stays allocated.
 */
class ShieldTrampolineActivity : AppCompatActivity() {

    private val vpnConsentLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == Activity.RESULT_OK) {
            ContextCompat.startForegroundService(this, NetworkShieldVpnService.startIntent(this))
        }
        finishAndRemoveTask()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val prepareIntent = VpnService.prepare(this)
        if (prepareIntent == null) {
            ContextCompat.startForegroundService(this, NetworkShieldVpnService.startIntent(this))
            finishAndRemoveTask()
        } else {
            vpnConsentLauncher.launch(prepareIntent)
        }
    }
}
