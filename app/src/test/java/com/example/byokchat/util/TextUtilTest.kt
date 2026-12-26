package com.example.byokchat.util

import org.junit.Assert.assertEquals
import org.junit.Test
import java.text.Normalizer

class TextUtilTest {

    @Test
    fun ignoresUpperAndLowerCase() {
        assertEquals(listOf(0, 6, 12), TextUtil.findAll("Hello hello HELLO", "hello"))
        assertEquals(listOf(0, 6, 12), TextUtil.findAll("Hello hello HELLO", "HeLLo"))
    }

    @Test
    fun ignoresVietnameseAccents() {
        assertEquals(listOf(0), TextUtil.findAll("\u0110i\u1EC1u ki\u1EC7n", "dieu"))
        assertEquals(listOf(5), TextUtil.findAll("\u0110i\u1EC1u ki\u1EC7n", "kien"))
        assertEquals(listOf(0), TextUtil.findAll("Dieu", "\u0111i\u1EC1u"))
    }

    @Test
    fun letterDWithStrokeMatchesPlainD() {
        assertEquals(listOf(0), TextUtil.findAll("\u0110", "d"))
        assertEquals(listOf(0), TextUtil.findAll("\u0111", "D"))
        assertEquals(listOf(0), TextUtil.findAll("d", "\u0111"))
        assertEquals(listOf(0), TextUtil.findAll("\u0111\u01B0\u1EDDng", "duong"))
    }

    @Test
    fun emptyQueryReturnsEmptyList() {
        assertEquals(emptyList<Int>(), TextUtil.findAll("abc", ""))
        assertEquals(emptyList<Int>(), TextUtil.findAll("", ""))
    }

    @Test
    fun noMatchReturnsEmptyList() {
        assertEquals(emptyList<Int>(), TextUtil.findAll("abc", "xyz"))
        assertEquals(emptyList<Int>(), TextUtil.findAll("", "abc"))
    }

    @Test
    fun twoMatchesReturnTwoPositions() {
        assertEquals(listOf(0, 8), TextUtil.findAll("abc xyz abc", "abc"))
    }

    @Test
    fun matchesDoNotOverlap() {
        assertEquals(listOf(0, 2), TextUtil.findAll("aaaa", "aa"))
    }

    private fun referenceFold(c: Char): Char {
        if (c == 'đ' || c == 'Đ') return 'd'
        if (c.code < 128) return c.lowercaseChar()
        val d = Normalizer.normalize(c.toString(), Normalizer.Form.NFD)
        return if (d.isEmpty()) c else d[0].lowercaseChar()
    }

    @Test
    fun fastFoldMatchesReferenceForEveryCharacter() {
        for (code in 0..0xFFFF) {
            val ch = code.toChar()
            assertEquals("code U+%04X".format(code), referenceFold(ch).toString(), TextUtil.fold(ch.toString()))
        }
    }

    @Test
    fun vietnameseWithAccentsFoldsToPlainLetters() {
        assertEquals("an do", TextUtil.fold("\u1EAEn \u0110\u1ED3"))
    }
}
