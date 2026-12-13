package io.github.daniel3886.rootadblocker

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

class TimesTest {

    private val noonUtc = 1_765_627_200_000L // 2025-12-13T12:00:00Z

    @Test
    fun `reads UTC instants with and without fractions`() {
        assertEquals(noonUtc, Times.parseMillis("2025-12-13T12:00:00Z"))
        assertEquals(noonUtc, Times.parseMillis("2025-12-13T12:00:00.123456Z"))
    }

    @Test
    fun `applies the offset that Spring writes in its log`() {
        assertEquals(noonUtc, Times.parseMillis("2025-12-13T13:00:00.000+01:00"))
        assertEquals(noonUtc, Times.parseMillis("2025-12-13T07:30:00-04:30"))
    }

    @Test
    fun `reads epoch seconds`() {
        assertEquals(noonUtc, Times.parseMillis("1765627200"))
        assertEquals(noonUtc + 500, Times.parseMillis("1765627200.5"))
    }

    @Test
    fun `returns null for anything else`() {
        assertNull(Times.parseMillis(""))
        assertNull(Times.parseMillis("not a time at all"))
        assertNull(Times.parseMillis("2025-13-45T99:00:00Z"))
    }
}
