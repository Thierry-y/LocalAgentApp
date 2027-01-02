package com.yty.localagent.domain.chat

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MathTextTest {

    @Test
    fun convertsCommonSymbolsAndFractions() {
        assertEquals("ℂ", MathText.format("\\mathbb{C}"))
        assertEquals("ℤ[G]", MathText.format("\\mathbb{Z}[G]"))
        assertEquals("(a+b)/c", MathText.format("\\frac{a+b}{c}"))
        assertEquals("1/2", MathText.format("\\frac{1}{2}"))
        assertEquals("√2", MathText.format("\\sqrt{2}"))
        assertEquals("α ∈ A", MathText.format("\\alpha \\in A"))
    }

    @Test
    fun scriptsAreStructuredInsteadOfUnicodeGlyphs() {
        assertEquals(
            listOf(MathSegment("x"), MathSegment("2", MathStyle.SUPERSCRIPT)),
            MathText.parse("x^2"),
        )
        assertEquals(
            listOf(MathSegment("x"), MathSegment("1", MathStyle.SUBSCRIPT)),
            MathText.parse("x_1"),
        )
        assertEquals(
            listOf(
                MathSegment("∑"),
                MathSegment("i=1", MathStyle.SUBSCRIPT),
                MathSegment("n", MathStyle.SUPERSCRIPT),
                MathSegment(" x"),
                MathSegment("i", MathStyle.SUBSCRIPT),
            ),
            MathText.parse("\\sum_{i=1}^{n} x_i"),
        )
    }

    @Test
    fun multiCharacterScriptsStayInScriptStyle() {
        val segments = MathText.parse("\\lim_{n \\to \\infty} a_n")
        assertTrue(segments.any { it.style == MathStyle.SUBSCRIPT && it.text == "n → ∞" })
        assertTrue(segments.any { it.style == MathStyle.SUBSCRIPT && it.text == "n" })
        assertFalse(MathText.format("\\lim_{n \\to \\infty} a_n").contains("_("))
    }

    @Test
    fun keepsTextAndStripsEnvironmentMarkers() {
        assertEquals("Group Ring", MathText.format("\\text{Group Ring}"))
        assertEquals(
            "a b\nc d",
            MathText.format(
                "\\begin{pmatrix} a & b \\\\ c & d \\end{pmatrix}",
                display = true,
            ),
        )
    }
}
