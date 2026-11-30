package ru.nyxsed.thetome.server.room

import java.text.Normalizer

object PlayerName {
    const val MAX_LENGTH = 24

    /**
     * Returns the cleaned up name, or null if it is empty or too long.
     * Invisible characters are dropped: they allow two names that look the same.
     */
    fun normalize(raw: String): String? {
        val visible = StringBuilder()
        Normalizer.normalize(raw, Normalizer.Form.NFC).codePoints().forEach { codePoint ->
            when {
                Character.isWhitespace(codePoint) || Character.isSpaceChar(codePoint) -> visible.append(' ')
                Character.getType(codePoint).toByte() !in HIDDEN_TYPES -> visible.appendCodePoint(codePoint)
            }
        }
        val name = visible.toString().replace(Regex(" +"), " ").trim()
        val length = name.codePointCount(0, name.length)
        return name.takeIf { length in 1..MAX_LENGTH }
    }

    private val HIDDEN_TYPES = setOf(
        Character.CONTROL,
        Character.FORMAT,
        Character.SURROGATE,
        Character.PRIVATE_USE,
        Character.UNASSIGNED,
    )
}
