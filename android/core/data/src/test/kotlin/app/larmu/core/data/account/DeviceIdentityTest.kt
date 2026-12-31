package app.larmu.core.data.account

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class DeviceIdentityTest {
    @Test
    fun theInstallKeyIsTheOldAppsDerivation() {
        // SHA-256("larmu-install-v1:app.larmu:0123456789abcdef"), computed outside this code.
        assertEquals("53c1f6c96025ee30cf682e7e76392200f9faa028366d4597ac9c49c1f5fd25aa", DeviceIdentity.installKey("app.larmu", "0123456789abcdef"))
        assertEquals(DeviceIdentity.installKey("app.larmu", "0123456789abcdef"), DeviceIdentity.installKey("app.larmu", " 0123456789abcdef "))
    }

    @Test
    fun noSsaidNoInstallKey() {
        assertNull(DeviceIdentity.installKey("app.larmu", null))
        assertNull(DeviceIdentity.installKey("app.larmu", "  "))
        assertNull(DeviceIdentity.installKey("app.larmu", "9774d56d682e549c"))
        assertNull(DeviceIdentity.installKey("app.larmu", "9774D56D682E549C"))
    }

    @Test
    fun namesAreCleanedToTheServersRule() {
        assertEquals("Galaxy S24+", DeviceIdentity.cleanName("  Galaxy\tS24+\n"))
        assertEquals("a b", DeviceIdentity.cleanName("a\u2028\u200Bb")) // a line separator is a space, a zero-width space goes
        assertEquals("a b", DeviceIdentity.cleanName("a \u0007 b"))
        assertNull(DeviceIdentity.cleanName(" \u200B\n"))
        assertNull(DeviceIdentity.cleanName(null))
        val emoji = "😀".repeat(41)
        assertEquals(40, DeviceIdentity.cleanName(emoji)!!.codePointCount(0, 80))
        assertEquals("x".repeat(40), DeviceIdentity.cleanName("x".repeat(39) + "x yz"))
    }

    @Test
    fun emailsAreMasked() {
        assertEquals("j***@gmail.com", DeviceIdentity.maskEmail("jane.doe@gmail.com"))
        assertEquals("가***@example.com", DeviceIdentity.maskEmail("가나@example.com"))
        assertNull(DeviceIdentity.maskEmail("@example.com"))
        assertNull(DeviceIdentity.maskEmail("nobody@"))
        assertNull(DeviceIdentity.maskEmail(null))
    }
}
