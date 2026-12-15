package com.example.net_switch.priv

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class NetworkModeLogicTest {

    private val gsmUmts = NetworkBits.GPRS or NetworkBits.EDGE or NetworkBits.UMTS or
        NetworkBits.HSDPA or NetworkBits.HSUPA or NetworkBits.HSPA or NetworkBits.HSPAP or NetworkBits.GSM

    // ----------------------------------------------------------- bit values

    @Test
    fun bitValuesMatchAospTelephonyManager() {
        // TelephonyManager.NETWORK_TYPE_BITMASK_* values from AOSP
        assertEquals(1L, NetworkBits.GPRS)
        assertEquals(4096L, NetworkBits.LTE)          // 1 << 12
        assertEquals(16384L, NetworkBits.HSPAP)       // 1 << 14
        assertEquals(32768L, NetworkBits.GSM)         // 1 << 15
        assertEquals(262144L, NetworkBits.LTE_CA)     // 1 << 18
        assertEquals(524288L, NetworkBits.NR)         // 1 << 19
        // Value documented in README as the "restore default" mask.
        assertEquals("10001101001110000111", NetworkModeLogic.toBinaryArg(NetworkBits.DEFAULT_ALL_WITH_NR))
    }

    // ------------------------------------------------------------- parsing

    @Test
    fun parsesTypicalPixelOutput() {
        val mask = NetworkModeLogic.parseAllowedTypes("GPRS|EDGE|UMTS|HSDPA|HSUPA|HSPA|LTE|HSPA+|GSM|LTE_CA|NR\n")
        assertEquals(gsmUmts or NetworkBits.LTE or NetworkBits.LTE_CA or NetworkBits.NR, mask)
    }

    @Test
    fun parsesAospCdmaNamesWithSpaces() {
        val mask = NetworkModeLogic.parseAllowedTypes(
            "CDMA|CDMA - EvDo rev. 0|CDMA - EvDo rev. A|CDMA - 1xRTT|CDMA - EvDo rev. B|LTE|CDMA - eHRPD|iDEN"
        )!!
        assertTrue(mask and NetworkBits.EVDO_0 != 0L)
        assertTrue(mask and NetworkBits.EVDO_A != 0L)
        assertTrue(mask and NetworkBits.EVDO_B != 0L)
        assertTrue(mask and NetworkBits.RTT_1X != 0L)
        assertTrue(mask and NetworkBits.EHRPD != 0L)
        assertTrue(mask and NetworkBits.IDEN != 0L)
        assertTrue(mask and NetworkBits.LTE != 0L)
    }

    @Test
    fun parsesUnknownAsZeroAndGarbageAsNull() {
        assertEquals(0L, NetworkModeLogic.parseAllowedTypes("UNKNOWN"))
        assertNull(NetworkModeLogic.parseAllowedTypes("cmd: Can't find service: phone"))
        assertNull(NetworkModeLogic.parseAllowedTypes(""))
        assertNull(NetworkModeLogic.parseAllowedTypes(null))
    }

    @Test
    fun parsesLastNonEmptyLine() {
        assertEquals(NetworkBits.LTE, NetworkModeLogic.parseAllowedTypes("some warning\nLTE\n\n"))
    }

    // ------------------------------------------------------- classification

    @Test
    fun classifiesModes() {
        assertEquals(TargetNetworkMode.FIVE_G_PREFERRED, NetworkModeLogic.classify(gsmUmts or NetworkBits.LTE or NetworkBits.NR))
        assertEquals(TargetNetworkMode.FOUR_G_PREFERRED, NetworkModeLogic.classify(gsmUmts or NetworkBits.LTE))
        assertEquals(TargetNetworkMode.FOUR_G_ONLY, NetworkModeLogic.classify(NetworkBits.LTE))
        assertEquals(TargetNetworkMode.FOUR_G_ONLY, NetworkModeLogic.classify(NetworkBits.LTE or NetworkBits.LTE_CA))
        assertEquals(TargetNetworkMode.FOUR_G_ONLY, NetworkModeLogic.classify(NetworkBits.LTE or NetworkBits.IWLAN))
        assertEquals(TargetNetworkMode.LEGACY_ONLY, NetworkModeLogic.classify(gsmUmts))
        assertEquals(TargetNetworkMode.UNKNOWN, NetworkModeLogic.classify(0L))
        assertEquals(TargetNetworkMode.UNKNOWN, NetworkModeLogic.classify(null))
    }

    // ----------------------------------------------------------- computeMask

    @Test
    fun fiveGToFourGPreferredRemovesOnlyNr() {
        val current = gsmUmts or NetworkBits.LTE or NetworkBits.LTE_CA or NetworkBits.NR
        val next = NetworkModeLogic.computeMask(current, TargetNetworkMode.FOUR_G_PREFERRED)
        assertEquals(current and NetworkBits.NR.inv(), next)
        assertEquals(TargetNetworkMode.FOUR_G_PREFERRED, NetworkModeLogic.classify(next))
    }

    @Test
    fun fourGPreferredToFiveGAddsNrAndKeepsFallback() {
        val current = gsmUmts or NetworkBits.LTE
        val next = NetworkModeLogic.computeMask(current, TargetNetworkMode.FIVE_G_PREFERRED)
        assertEquals(current or NetworkBits.NR, next)
    }

    @Test
    fun fourGOnlyKeepsJustLteAndCa() {
        val current = gsmUmts or NetworkBits.LTE or NetworkBits.LTE_CA or NetworkBits.NR
        assertEquals(
            NetworkBits.LTE or NetworkBits.LTE_CA,
            NetworkModeLogic.computeMask(current, TargetNetworkMode.FOUR_G_ONLY)
        )
        assertEquals(NetworkBits.LTE, NetworkModeLogic.computeMask(null, TargetNetworkMode.FOUR_G_ONLY))
    }

    @Test
    fun leavingFourGOnlyRestoresRememberedLegacyBits() {
        val remembered = NetworkBits.GSM or NetworkBits.UMTS or NetworkBits.CDMA
        val next = NetworkModeLogic.computeMask(NetworkBits.LTE, TargetNetworkMode.FIVE_G_PREFERRED, remembered)
        assertEquals(NetworkBits.LTE or NetworkBits.NR or remembered, next)
    }

    @Test
    fun leavingFourGOnlyWithoutMemoryUsesDefaultLegacy() {
        val next = NetworkModeLogic.computeMask(NetworkBits.LTE, TargetNetworkMode.FOUR_G_PREFERRED, null)
        assertEquals(NetworkBits.LTE or NetworkBits.DEFAULT_LEGACY, next)
        assertFalse(next and NetworkBits.NR != 0L)
    }

    @Test
    fun unreadableCurrentFallsBackToDefaults() {
        assertEquals(NetworkBits.DEFAULT_ALL_WITH_NR,
            NetworkModeLogic.computeMask(null, TargetNetworkMode.FIVE_G_PREFERRED))
        assertEquals(NetworkBits.DEFAULT_ALL_WITH_NR and NetworkBits.NR.inv(),
            NetworkModeLogic.computeMask(0L, TargetNetworkMode.FOUR_G_PREFERRED))
    }

    @Test(expected = IllegalArgumentException::class)
    fun rejectsNonSelectableTarget() {
        NetworkModeLogic.computeMask(NetworkBits.LTE, TargetNetworkMode.UNKNOWN)
    }

    // -------------------------------------------------------------- tile

    @Test
    fun tileToggles() {
        val pref = TargetNetworkMode.FOUR_G_PREFERRED
        val only = TargetNetworkMode.FOUR_G_ONLY
        assertEquals(pref, NetworkModeLogic.nextTileMode(TargetNetworkMode.FIVE_G_PREFERRED, pref))
        assertEquals(only, NetworkModeLogic.nextTileMode(TargetNetworkMode.FIVE_G_PREFERRED, only))
        assertEquals(TargetNetworkMode.FIVE_G_PREFERRED, NetworkModeLogic.nextTileMode(pref, pref))
        assertEquals(TargetNetworkMode.FIVE_G_PREFERRED, NetworkModeLogic.nextTileMode(only, pref))
        assertEquals(TargetNetworkMode.FIVE_G_PREFERRED, NetworkModeLogic.nextTileMode(TargetNetworkMode.UNKNOWN, pref))
    }

    // ------------------------------------------------------------ commands

    @Test
    fun buildsCommands() {
        assertEquals(
            listOf("cmd", "phone", "get-allowed-network-types-for-users", "-s", "1"),
            NetworkModeLogic.getCommand(1)
        )
        assertEquals(
            listOf("cmd", "phone", "set-allowed-network-types-for-users", "-s", "0", "1000000000000"),
            NetworkModeLogic.setCommand(0, NetworkBits.LTE)
        )
        assertEquals(
            listOf("su", "-c", "cmd phone get-allowed-network-types-for-users -s 0"),
            NetworkModeLogic.asRoot(NetworkModeLogic.getCommand(0))
        )
    }

    @Test(expected = IllegalArgumentException::class)
    fun refusesEmptyMask() {
        NetworkModeLogic.toBinaryArg(0L)
    }

    @Test
    fun binaryArgRoundTrips() {
        val mask = gsmUmts or NetworkBits.LTE or NetworkBits.NR
        assertEquals(mask, java.lang.Long.parseLong(NetworkModeLogic.toBinaryArg(mask), 2))
    }

    // ---------------------------------------------------- result handling

    @Test
    fun setResultUsesStdoutNotExitCode() {
        // AOSP exits 0 for both outcomes.
        assertTrue(NetworkModeLogic.interpretSetResult(0, "set-allowed-network-types-for-users completed\n", "").isSuccess)
        assertTrue(NetworkModeLogic.interpretSetResult(0, "set-allowed-network-types-for-users failed\n", "").isFailure)
    }

    @Test
    fun setResultDetectsNonShellCaller() {
        val res = NetworkModeLogic.interpretSetResult(255, "", "")
        assertTrue(res.exceptionOrNull() is SecurityException)
    }

    @Test
    fun setResultReportsTimeoutAndStderr() {
        assertEquals("Command timed out.",
            NetworkModeLogic.interpretSetResult(ShellRunner.EXIT_TIMEOUT, "", "x").exceptionOrNull()?.message)
        assertEquals("No valid subscription found.",
            NetworkModeLogic.interpretSetResult(255, "", "No valid subscription found.").exceptionOrNull()?.message)
    }

    @Test
    fun getResultHandling() {
        assertEquals(NetworkBits.LTE or NetworkBits.NR,
            NetworkModeLogic.interpretGetResult(0, "LTE|NR\n", "").getOrNull())
        assertTrue(NetworkModeLogic.interpretGetResult(255, "", "").exceptionOrNull() is SecurityException)
        assertTrue(NetworkModeLogic.interpretGetResult(255, "", "Unknown command: get-allowed")
            .exceptionOrNull() is UnsupportedOperationException)
    }

    @Test
    fun maskToNamesIsReadable() {
        assertEquals("LTE|NR", NetworkModeLogic.maskToNames(NetworkBits.LTE or NetworkBits.NR))
        assertEquals("UNKNOWN", NetworkModeLogic.maskToNames(0L))
    }

    // ----------------------------------------------------------- shell codec

    @Test
    fun shellOutputEncodeDecodeRoundTrip() {
        val out = ShellRunner.Output(0, "LTE|NR\n", "warn|x")
        assertEquals(out, ShellRunner.decode(out.encode()))
        assertEquals(ShellRunner.EXIT_ERROR, ShellRunner.decode(null).exitCode)
    }
}
