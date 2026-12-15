package dev.nomadd3v.ocrkit

import java.security.SecureRandom
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Unit tests for the pure parts of [AuthGate]: key comparison and key generation. */
class AuthGateTest {

    private val key = AuthGate.generateKey()

    @Test fun exactKeyIsAccepted() = assertTrue(AuthGate.keyMatches(key, key))

    @Test fun missingKeyIsRejected() = assertFalse(AuthGate.keyMatches(key, null))

    @Test fun emptyKeyIsRejected() = assertFalse(AuthGate.keyMatches(key, ""))

    @Test fun wrongKeyIsRejected() = assertFalse(AuthGate.keyMatches(key, AuthGate.generateKey()))

    @Test fun lastCharacterDifferenceIsRejected() =
        assertFalse(AuthGate.keyMatches(key, key.dropLast(1) + (if (key.last() == '0') "1" else "0")))

    @Test fun prefixAndExtensionAreRejected() {
        assertFalse(AuthGate.keyMatches(key, key.dropLast(1)))
        assertFalse(AuthGate.keyMatches(key, key + "0"))
    }

    @Test fun caseMattersAndWhitespaceIsNotTrimmed() {
        assertFalse(AuthGate.keyMatches(key, key.uppercase()))
        assertFalse(AuthGate.keyMatches(key, " $key"))
    }

    @Test fun emptyStoredKeyNeverMatches() = assertFalse(AuthGate.keyMatches("", ""))

    @Test fun generatedKeyIs64LowercaseHexChars() {
        val generated = AuthGate.generateKey()
        assertEquals(AuthGate.KEY_BYTES * 2, generated.length)
        assertTrue(generated.matches(Regex("[0-9a-f]{64}")))
    }

    @Test fun generatedKeysDiffer() =
        assertNotEquals(AuthGate.generateKey(SecureRandom()), AuthGate.generateKey(SecureRandom()))

    @Test fun generatedKeyMatchesItself() {
        val generated = AuthGate.generateKey()
        assertTrue(AuthGate.keyMatches(generated, generated))
    }
}
