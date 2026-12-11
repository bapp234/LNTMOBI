package com.lnt.mobi.modules

import com.lnt.mobi.profiler.DeviceCapabilities

/**
 * Pluggable optimization module contract for Layer 4.
 * Every module must declare device support and support atomic apply/rollback
 * so a crash or unsupported OEM never leaves the phone in a broken state.
 */
interface OptimizationModule {
    val id: String
    val displayName: String

    fun isSupported(capabilities: DeviceCapabilities): Boolean
    fun isActive(): Boolean
    fun apply(): Result<Unit>
    fun rollback(): Result<Unit>
}
