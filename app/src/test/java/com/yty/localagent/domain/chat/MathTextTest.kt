package com.yty.localagent.domain.chat

import org.junit.Assert.assertEquals
import org.junit.Test

class MathTextTest {

    @Test
    fun convertsBlackboardBoldAndScripts() {
        assertEquals("ℂ", MathText.format("\\mathbb{C}"))
        assertEquals("ℤ[G]", MathText.format("\\mathbb{Z}[G]"))
        assertEquals("x²", MathText.format("x^2"))
        assertEquals("x₁", MathText.format("x_1"))
        assertEquals("∑ᵢ₌₁ⁿ xᵢ", MathText.format("\\sum_{i=1}^{n} x_i"))
    }

    @Test
    fun convertsFractionsRootsAndOperators() {
        assertEquals("(a+b)/c", MathText.format("\\frac{a+b}{c}"))
        assertEquals("1/2", MathText.format("\\frac{1}{2}"))
        assertEquals("√2", MathText.format("\\sqrt{2}"))
        assertEquals("α ∈ A", MathText.format("\\alpha \\in A"))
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
