package com.lnt.mobi.boost

import androidx.annotation.Keep
import java.util.concurrent.TimeUnit
import kotlin.system.exitProcess

/**
 * Shizuku UserService running with shell UID (2000) privileges — 0% Root.
 * Only executes strictly allowlisted `cmd game` and `am` commands.
 */
@Keep
class ShizukuShellService() : IShellExecutor.Stub() {

    override fun exec(cmd: Array<String>?): String {
        if (cmd == null || !DeepBoostCommandBuilder.isAllowedCommand(cmd)) {
            return "ERR: command not allowed"
        }

        return runCatching {
            val process = ProcessBuilder(*cmd)
                .redirectErrorStream(true)
                .start()

            val finished = process.waitFor(10, TimeUnit.SECONDS)
            if (!finished) {
                process.destroyForcibly()
                return "ERR: timeout"
            }

            val output = process.inputStream.bufferedReader().use { it.readText() }.trim()
            if (process.exitValue() == 0) {
                if (output.isEmpty()) "OK" else "OK: $output"
            } else {
                "ERR(${process.exitValue()}): $output"
            }
        }.getOrElse { ex ->
            "ERR: ${ex.message ?: ex.javaClass.simpleName}"
        }
    }

    override fun destroy() {
        exitProcess(0)
    }
}
