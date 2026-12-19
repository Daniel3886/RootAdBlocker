package io.github.daniel3886.rootadblocker

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

class ReleasesTest {

    private val hex = "8b7f6025dd373e53a5c03bd509e9068b4485f8d9c2545bec24ff877980fae18f"

    @Test
    fun `reads GitHub's sha256 digest`() {
        assertEquals(hex, Releases.parseDigest("sha256:$hex"))
        assertEquals(hex, Releases.parseDigest("sha256:${hex.uppercase()}"))
    }

    @Test
    fun `refuses anything it can't verify against`() {
        assertNull(Releases.parseDigest(""))
        assertNull(Releases.parseDigest(hex))
        assertNull(Releases.parseDigest("sha512:$hex"))
        assertNull(Releases.parseDigest("sha256:${hex.dropLast(1)}"))
        assertNull(Releases.parseDigest("sha256:${hex.dropLast(1)}g"))
    }
}
