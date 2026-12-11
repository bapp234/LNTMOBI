package com.lnt.mobi.boost

/**
 * Pure, allowlisted command builder for verified non-root Shizuku optimizations.
 * Deliberately excludes `cmd package compile -m speed` (proven counterproductive on weak flash/SoC).
 */
object DeepBoostCommandBuilder {

    private val validPackageRegex = Regex("^[a-zA-Z0-9._]+$")
    val supportedScales = setOf("0.75", "0.85")

    fun isValidPackageName(packageName: String): Boolean {
        return packageName.isNotBlank() &&
            packageName.contains('.') &&
            validPackageRegex.matches(packageName)
    }

    fun buildGameDownscaleCommands(packageName: String, scale: String): List<Array<String>> {
        require(isValidPackageName(packageName)) { "Invalid package name: $packageName" }
        require(scale in supportedScales) { "Unsupported downscale ratio: $scale" }

        return listOf(
            arrayOf("cmd", "game", "set", "--mode", "2", "--downscale", scale, packageName),
            arrayOf("cmd", "game", "mode", "performance", packageName)
        )
    }

    fun buildGameResetCommand(packageName: String): Array<String> {
        require(isValidPackageName(packageName)) { "Invalid package name: $packageName" }
        return arrayOf("cmd", "game", "reset", packageName)
    }

    fun buildStandbyRestrictedCommands(packages: List<String>): List<Array<String>> {
        val commands = mutableListOf<Array<String>>()
        for (pkg in packages.distinct()) {
            if (!isValidPackageName(pkg)) continue
            commands.add(arrayOf("am", "set-standby-bucket", pkg, "restricted"))
            commands.add(arrayOf("cmd", "appops", "set", pkg, "RUN_ANY_IN_BACKGROUND", "ignore"))
            commands.add(arrayOf("am", "force-stop", pkg))
        }
        return commands
    }

    fun buildStandbyRestoreCommands(packages: List<String>): List<Array<String>> {
        val commands = mutableListOf<Array<String>>()
        for (pkg in packages.distinct()) {
            if (!isValidPackageName(pkg)) continue
            commands.add(arrayOf("am", "set-standby-bucket", pkg, "active"))
            commands.add(arrayOf("cmd", "appops", "set", pkg, "RUN_ANY_IN_BACKGROUND", "allow"))
        }
        return commands
    }

    fun isAllowedCommand(cmd: Array<String>): Boolean {
        if (cmd.size < 3) return false
        return when (cmd[0]) {
            "cmd" -> (cmd[1] == "game" && (cmd[2] == "set" || cmd[2] == "mode" || cmd[2] == "reset")) ||
                (cmd[1] == "appops" && cmd[2] == "set" && cmd.size >= 6 && cmd[4] == "RUN_ANY_IN_BACKGROUND")
            "am" -> (cmd[1] == "set-standby-bucket" || cmd[1] == "force-stop")
            else -> false
        }
    }
}
