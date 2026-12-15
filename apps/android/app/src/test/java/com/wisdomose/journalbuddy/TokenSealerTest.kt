package com.wisdomose.journalbuddy

import com.wisdomose.journalbuddy.data.session.TokenSealer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.util.Base64
import javax.crypto.KeyGenerator

class TokenSealerTest {
    private val key = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
    private val sealer = TokenSealer { key }

    @Test fun `round-trips a token and never stores it in the clear`() {
        val token = "kGvS0M6PxBXBwLqAOP8gqncsfhWvhHR4.uYMB7A1eveHHlED9Dn0mlCPSXT3tR651/4sFV5IsD/E="
        val sealed = sealer.seal(token)
        assertEquals(token, sealer.open(sealed))
        assertNotEquals(sealer.seal(token), sealed) // a fresh IV each time
        assertEquals(false, String(Base64.getDecoder().decode(sealed)).contains("kGvS0M6"))
    }

    @Test fun `a tampered value or another key opens to null`() {
        val sealed = Base64.getDecoder().decode(sealer.seal("token"))
        sealed[sealed.size - 1] = (sealed.last() + 1).toByte()
        assertNull(sealer.open(Base64.getEncoder().encodeToString(sealed)))
        val other = TokenSealer { KeyGenerator.getInstance("AES").apply { init(256) }.generateKey() }
        assertNull(other.open(sealer.seal("token")))
        assertNull(sealer.open("not base64 !"))
    }
}
