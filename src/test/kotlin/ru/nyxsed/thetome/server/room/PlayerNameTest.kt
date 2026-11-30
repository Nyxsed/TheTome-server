package ru.nyxsed.thetome.server.room

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class PlayerNameTest {

    @Test
    fun `spaces are trimmed and collapsed`() {
        assertEquals("Анна Мария", PlayerName.normalize("  Анна \t\n  Мария  "))
    }

    @Test
    fun `invisible and control characters are removed`() {
        // zero width space, right-to-left override, NUL
        assertEquals("Аня", PlayerName.normalize("А​н‮я\u0000"))
        assertNull(PlayerName.normalize("​​"))
    }

    @Test
    fun `the same letters in another unicode form give the same name`() {
        assertEquals(PlayerName.normalize("Й"), PlayerName.normalize("Й"))
    }

    @Test
    fun `length is counted in characters, not UTF-16 units`() {
        val dice = "🎲"
        assertEquals(dice.repeat(24), PlayerName.normalize(dice.repeat(24)))
        assertNull(PlayerName.normalize(dice.repeat(25)))
    }
}
