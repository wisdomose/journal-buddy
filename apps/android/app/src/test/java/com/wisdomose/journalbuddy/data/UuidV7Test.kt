package com.wisdomose.journalbuddy.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.UUID

class UuidV7Test {
    private val shape = Regex("^[0-9a-f]{8}-[0-9a-f]{4}-7[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}$")

    @Test
    fun `has the RFC 9562 layout - version 7 and variant 10`() {
        repeat(1000) {
            val id = UuidV7.new()
            assertTrue(id, shape.matches(id))
            val uuid = UUID.fromString(id)
            assertEquals(7, uuid.version())
            assertEquals(2, uuid.variant())
        }
    }

    @Test
    fun `carries its creation time in milliseconds`() {
        val gen = UuidV7(clock = { 1_765_843_200_123L })
        val id = gen.next()
        assertEquals(1_765_843_200_123L, UuidV7.millisOf(id))
        assertTrue(id, id.startsWith("019b2474-e87b-"))
    }

    @Test
    fun `ids made in the same millisecond still sort in order`() {
        val gen = UuidV7(clock = { 1_765_843_200_000L })
        val ids = List(5000) { gen.next() }
        assertEquals(ids.sorted(), ids)
        assertEquals(ids.size, ids.toSet().size)
    }

    @Test
    fun `a clock that goes back does not break the order`() {
        var now = 2_000_000L
        val gen = UuidV7(clock = { now })
        val first = gen.next()
        now -= 500
        val second = gen.next()
        assertTrue(second > first)
    }
}
