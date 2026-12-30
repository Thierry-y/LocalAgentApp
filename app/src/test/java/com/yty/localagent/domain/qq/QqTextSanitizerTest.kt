package com.yty.localagent.domain.qq

import org.junit.Assert.assertEquals
import org.junit.Test

class QqTextSanitizerTest {

    @Test
    fun removesObviousUrlsAndKeepsPlainText() {
        val input = "看 https://example.invalid/a 和 www.example.invalid 以及 [文档](https://example.invalid/doc)"
        assertEquals(
            "看 [link omitted] 和 [link omitted] 以及 文档",
            QqTextSanitizer.sanitize(input),
        )
    }

    @Test
    fun plainTextIsUnchanged() {
        val input = "今天天气不错，版本 1.2.3。"
        assertEquals(input, QqTextSanitizer.sanitize(input))
    }
}
