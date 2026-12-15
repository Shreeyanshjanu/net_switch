package com.example.net_switch.priv

/**
 * Pure-Kotlin network mode logic (no Android framework references) so it can be
 * covered by plain JVM unit tests (`./gradlew :app:testDebugUnitTest`).
 *
 * Bit layout mirrors AOSP `TelephonyManager.getBitMaskForNetworkType(type)`:
 *     bitmask = 1L shl (NETWORK_TYPE_xxx - 1)
 * and the output format of `cmd phone get-allowed-network-types-for-users`,
 * which prints `TelephonyManager.convertNetworkTypeBitmaskToString(mask)`,
 * i.e. `getNetworkTypeName()` names joined with "|", or "UNKNOWN" if empty.
 */
enum class TargetNetworkMode(val id: String, val label: String) {
    FIVE_G_PREFERRED("5g_preferred", "5G Auto"),
    FOUR_G_PREFERRED("4g_preferred", "4G / LTE"),
    FOUR_G_ONLY("4g_only", "4G Only"),
    LEGACY_ONLY("legacy_only", "2G / 3G"),
    UNKNOWN("unknown", "Unknown");

    companion object {
        fun fromId(id: String?): TargetNetworkMode =
            entries.firstOrNull { it.id == id } ?: UNKNOWN

        /** Modes a user is allowed to request. */
        val SELECTABLE = setOf(FIVE_G_PREFERRED, FOUR_G_PREFERRED, FOUR_G_ONLY)
    }
}

object NetworkBits {
    private fun bit(networkType: Int): Long = 1L shl (networkType - 1)

    // TelephonyManager.NETWORK_TYPE_* values
    val GPRS = bit(1)
    val EDGE = bit(2)
    val UMTS = bit(3)
    val CDMA = bit(4)
    val EVDO_0 = bit(5)
    val EVDO_A = bit(6)
    val RTT_1X = bit(7)
    val HSDPA = bit(8)
    val HSUPA = bit(9)
    val HSPA = bit(10)
    val IDEN = bit(11)
    val EVDO_B = bit(12)
    val LTE = bit(13)
    val EHRPD = bit(14)
    val HSPAP = bit(15)
    val GSM = bit(16)
    val TD_SCDMA = bit(17)
    val IWLAN = bit(18)
    val LTE_CA = bit(19)
    val NR = bit(20)
    val NB_IOT_NTN = bit(21)

    /** All 2G / 3G / CDMA technologies (voice + data fallback when LTE is lost). */
    val LEGACY = GPRS or EDGE or UMTS or CDMA or EVDO_0 or EVDO_A or RTT_1X or
        HSDPA or HSUPA or HSPA or IDEN or EVDO_B or EHRPD or HSPAP or GSM or TD_SCDMA

    /** Typical GSM/UMTS fallback set used when the current mask cannot be read. */
    val DEFAULT_LEGACY = GPRS or EDGE or GSM or UMTS or HSDPA or HSUPA or HSPA or HSPAP

    val DEFAULT_ALL_WITH_NR = NR or LTE or DEFAULT_LEGACY

    /** Bits that do not make LTE "not-only" (LTE_CA is LTE, IWLAN is Wi-Fi calling). */
    private val LTE_FAMILY = LTE or LTE_CA or IWLAN or NB_IOT_NTN

    fun isLteOnly(mask: Long): Boolean =
        (mask and LTE) != 0L && (mask and LTE_FAMILY.inv()) == 0L

    /** Names produced by TelephonyManager.getNetworkTypeName() plus legacy aliases. */
    private val NAME_TO_BIT: Map<String, Long> = mapOf(
        "GPRS" to GPRS,
        "EDGE" to EDGE,
        "UMTS" to UMTS,
        "CDMA" to CDMA,
        "CDMA - EVDO REV. 0" to EVDO_0, "EVDO_0" to EVDO_0,
        "CDMA - EVDO REV. A" to EVDO_A, "EVDO_A" to EVDO_A,
        "CDMA - 1XRTT" to RTT_1X, "1XRTT" to RTT_1X,
        "HSDPA" to HSDPA,
        "HSUPA" to HSUPA,
        "HSPA" to HSPA,
        "IDEN" to IDEN,
        "CDMA - EVDO REV. B" to EVDO_B, "EVDO_B" to EVDO_B,
        "LTE" to LTE,
        "CDMA - EHRPD" to EHRPD, "EHRPD" to EHRPD,
        "HSPA+" to HSPAP, "HSPAP" to HSPAP,
        "GSM" to GSM,
        "TD_SCDMA" to TD_SCDMA, "TD-SCDMA" to TD_SCDMA,
        "IWLAN" to IWLAN,
        "LTE_CA" to LTE_CA,
        "NR" to NR,
        "NB_IOT_NTN" to NB_IOT_NTN,
    )

    fun bitForName(name: String): Long? = NAME_TO_BIT[name.trim().uppercase()]
}

object NetworkModeLogic {

    /**
     * Parses stdout of `cmd phone get-allowed-network-types-for-users`.
     * Returns the bitmask, 0 for "UNKNOWN" (nothing allowed / unreadable on modem),
     * or null when the text is not recognisable telephony output.
     */
    fun parseAllowedTypes(output: String?): Long? {
        if (output == null) return null
        val line = output.lineSequence()
            .map { it.trim() }
            .lastOrNull { it.isNotEmpty() } ?: return null
        if (line.equals("UNKNOWN", ignoreCase = true)) return 0L

        var mask = 0L
        var recognised = 0
        for (token in line.split('|')) {
            val bit = NetworkBits.bitForName(token) ?: continue
            mask = mask or bit
            recognised++
        }
        return if (recognised == 0) null else mask
    }

    fun classify(mask: Long?): TargetNetworkMode = when {
        mask == null || mask == 0L -> TargetNetworkMode.UNKNOWN
        (mask and NetworkBits.NR) != 0L -> TargetNetworkMode.FIVE_G_PREFERRED
        NetworkBits.isLteOnly(mask) -> TargetNetworkMode.FOUR_G_ONLY
        (mask and NetworkBits.LTE) != 0L -> TargetNetworkMode.FOUR_G_PREFERRED
        (mask and NetworkBits.LEGACY) != 0L -> TargetNetworkMode.LEGACY_ONLY
        else -> TargetNetworkMode.UNKNOWN
    }

    /**
     * Computes the new allowed-network-types mask for [target].
     *
     * - Preserves whatever 2G/3G/CDMA bits the device/carrier currently allows,
     *   so voice fallback (CSFB) keeps working.
     * - When leaving "4G Only", restores the remembered legacy bits
     *   ([rememberedLegacyBits]) or a sane GSM/UMTS default.
     * - "4G Only" keeps only LTE (+LTE_CA if it was present).
     */
    fun computeMask(
        current: Long?,
        target: TargetNetworkMode,
        rememberedLegacyBits: Long? = null,
    ): Long {
        require(target in TargetNetworkMode.SELECTABLE) { "Mode $target cannot be requested" }

        if (target == TargetNetworkMode.FOUR_G_ONLY) {
            val ca = (current ?: 0L) and NetworkBits.LTE_CA
            return NetworkBits.LTE or ca
        }

        val base: Long = when {
            current == null || current == 0L -> NetworkBits.DEFAULT_ALL_WITH_NR
            (current and NetworkBits.LEGACY) != 0L -> current
            rememberedLegacyBits != null && (rememberedLegacyBits and NetworkBits.LEGACY) != 0L ->
                current or (rememberedLegacyBits and NetworkBits.LEGACY)
            else -> current or NetworkBits.DEFAULT_LEGACY
        }

        return when (target) {
            TargetNetworkMode.FIVE_G_PREFERRED -> base or NetworkBits.NR or NetworkBits.LTE
            TargetNetworkMode.FOUR_G_PREFERRED ->
                (base and NetworkBits.NR.inv()) or NetworkBits.LTE
            else -> error("unreachable")
        }
    }

    /** Next mode when the Quick Settings tile is tapped. */
    fun nextTileMode(current: TargetNetworkMode, tileFourGMode: TargetNetworkMode): TargetNetworkMode {
        val fourG = if (tileFourGMode == TargetNetworkMode.FOUR_G_ONLY) {
            TargetNetworkMode.FOUR_G_ONLY
        } else {
            TargetNetworkMode.FOUR_G_PREFERRED
        }
        return if (current == TargetNetworkMode.FIVE_G_PREFERRED) fourG else TargetNetworkMode.FIVE_G_PREFERRED
    }

    fun toBinaryArg(mask: Long): String {
        require(mask > 0L) { "Refusing to set an empty network type mask" }
        return java.lang.Long.toBinaryString(mask)
    }

    fun getCommand(slotIndex: Int): List<String> =
        listOf("cmd", "phone", "get-allowed-network-types-for-users", "-s", slotIndex.toString())

    fun setCommand(slotIndex: Int, mask: Long): List<String> =
        listOf(
            "cmd", "phone", "set-allowed-network-types-for-users",
            "-s", slotIndex.toString(), toBinaryArg(mask)
        )

    /** Wraps a command for `su -c` (arguments are digits / fixed words only). */
    fun asRoot(command: List<String>): List<String> = listOf("su", "-c", command.joinToString(" "))

    /**
     * Interprets the result of `set-allowed-network-types-for-users`.
     * AOSP returns exit code 0 for both outcomes and prints
     * "set-allowed-network-types-for-users completed" or "... failed".
     * A non-zero exit with no output means the caller was not shell/root.
     */
    fun interpretSetResult(exitCode: Int, stdout: String, stderr: String): Result<Unit> {
        val out = stdout.trim()
        val err = stderr.trim()
        return when {
            out.contains("completed", ignoreCase = true) -> Result.success(Unit)
            out.contains("failed", ignoreCase = true) -> Result.failure(
                IllegalStateException("Telephony rejected the change (modem/carrier refused).")
            )
            exitCode == -2 -> Result.failure(IllegalStateException("Command timed out."))
            exitCode != 0 && err.isEmpty() && out.isEmpty() -> Result.failure(
                SecurityException("cmd phone refused the caller (needs shell or root UID).")
            )
            else -> Result.failure(
                IllegalStateException(err.ifEmpty { out.ifEmpty { "Unexpected result (exit=$exitCode)." } })
            )
        }
    }

    fun interpretGetResult(exitCode: Int, stdout: String, stderr: String): Result<Long> {
        if (exitCode == 0) {
            val mask = parseAllowedTypes(stdout)
            if (mask != null) return Result.success(mask)
        }
        val err = stderr.trim().ifEmpty { stdout.trim() }
        return Result.failure(
            when {
                exitCode == -2 -> IllegalStateException("Command timed out.")
                err.isEmpty() && exitCode != 0 ->
                    SecurityException("cmd phone refused the caller (needs shell or root UID).")
                err.contains("Unknown command", ignoreCase = true) ->
                    UnsupportedOperationException("This ROM does not provide get-allowed-network-types-for-users.")
                else -> IllegalStateException(err.ifEmpty { "Unreadable output (exit=$exitCode)." })
            }
        )
    }

    /** Human-readable "LTE|NR|..." list for a mask. */
    fun maskToNames(mask: Long): String {
        if (mask == 0L) return "UNKNOWN"
        val names = listOf(
            NetworkBits.GPRS to "GPRS", NetworkBits.EDGE to "EDGE", NetworkBits.UMTS to "UMTS",
            NetworkBits.CDMA to "CDMA", NetworkBits.EVDO_0 to "EVDO_0", NetworkBits.EVDO_A to "EVDO_A",
            NetworkBits.RTT_1X to "1xRTT", NetworkBits.HSDPA to "HSDPA", NetworkBits.HSUPA to "HSUPA",
            NetworkBits.HSPA to "HSPA", NetworkBits.IDEN to "iDEN", NetworkBits.EVDO_B to "EVDO_B",
            NetworkBits.LTE to "LTE", NetworkBits.EHRPD to "eHRPD", NetworkBits.HSPAP to "HSPA+",
            NetworkBits.GSM to "GSM", NetworkBits.TD_SCDMA to "TD_SCDMA", NetworkBits.IWLAN to "IWLAN",
            NetworkBits.LTE_CA to "LTE_CA", NetworkBits.NR to "NR", NetworkBits.NB_IOT_NTN to "NB_IOT_NTN",
        )
        return names.filter { (bit, _) -> (mask and bit) != 0L }.joinToString("|") { it.second }
    }
}
