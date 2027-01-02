package com.yty.localagent.domain.chat

/** 数学片段里的相对位置。UI 用 BaselineShift 渲染，不再依赖可能缺失的 Unicode 上下标字形。 */
enum class MathStyle { NORMAL, SUPERSCRIPT, SUBSCRIPT }

data class MathSegment(val text: String, val style: MathStyle = MathStyle.NORMAL)

/**
 * 聊天里常见的 LaTeX 数学片段转成可读的结构化片段。
 * 只覆盖集合、希腊字母、常用运算符、上下标和 \frac / \sqrt；不追求完整 LaTeX 排版，
 * 但不会再让用户看到原始 `$\mathbb{C}$`、`\frac{a}{b}` 或缺失字形的方框。
 */
object MathText {
    private val MULTI_SPACE = Regex("[ \\t]+")

    fun parse(latex: String, display: Boolean = false): List<MathSegment> =
        normalize(Parser(latex, display).parse())

    /** 平坦文本（丢弃上下标样式），用于测试、兜底和简单的文本比较。 */
    fun format(latex: String, display: Boolean = false): String =
        parse(latex, display)
            .joinToString("") { it.text }
            .lines()
            .joinToString("\n") { line -> line.trim().replace(MULTI_SPACE, " ") }
            .trim()

    private class Builder {
        private val segments = ArrayList<MathSegment>()

        fun append(text: String, style: MathStyle = MathStyle.NORMAL) {
            if (text.isEmpty()) return
            val last = segments.lastOrNull()
            if (last != null && last.style == style) {
                segments[segments.lastIndex] = last.copy(text = last.text + text)
            } else {
                segments += MathSegment(text, style)
            }
        }

        fun appendAll(others: List<MathSegment>, style: MathStyle? = null) {
            for (segment in others) append(segment.text, style ?: segment.style)
        }

        fun build(): List<MathSegment> = segments.toList()
    }

    private class Parser(private val source: String, private val display: Boolean) {
        private var pos = 0

        fun parse(): List<MathSegment> {
            val out = Builder()
            parseInto(out, stopAtBrace = false)
            return out.build()
        }

        private fun parseInto(out: Builder, stopAtBrace: Boolean) {
            while (pos < source.length) {
                val c = source[pos]
                if (c == '}' && stopAtBrace) return
                when {
                    c == '{' -> out.appendAll(readGroup())
                    c == '}' -> pos++ // 多余的右括号直接丢弃
                    c == '\\' -> parseCommand(out)
                    c == '^' || c == '_' -> {
                        pos++
                        val arg = readArgument()
                        out.appendAll(
                            arg,
                            if (c == '^') MathStyle.SUPERSCRIPT else MathStyle.SUBSCRIPT,
                        )
                    }
                    c == '&' -> {
                        out.append(" ")
                        pos++
                    }
                    c == '~' -> {
                        out.append(" ")
                        pos++
                    }
                    else -> {
                        val start = pos
                        while (pos < source.length && !isSpecial(source[pos])) pos++
                        out.append(source.substring(start, pos))
                    }
                }
            }
        }

        private fun isSpecial(c: Char): Boolean =
            c == '{' || c == '}' || c == '\\' || c == '^' || c == '_' || c == '&' || c == '~'

        private fun readGroup(): List<MathSegment> {
            if (pos >= source.length || source[pos] != '{') return emptyList()
            pos++
            val out = Builder()
            parseInto(out, stopAtBrace = true)
            if (pos < source.length && source[pos] == '}') pos++
            return out.build()
        }

        private fun readRawGroup(): String {
            skipSpaces()
            if (pos >= source.length || source[pos] != '{') return ""
            pos++
            val start = pos
            var depth = 1
            while (pos < source.length && depth > 0) {
                when (source[pos]) {
                    '{' -> depth++
                    '}' -> depth--
                }
                pos++
            }
            val end = if (depth == 0) pos - 1 else pos
            return source.substring(start, end.coerceAtLeast(start))
        }

        private fun skipSpaces() {
            while (pos < source.length && source[pos].isWhitespace()) pos++
        }

        private fun readArgument(): List<MathSegment> {
            skipSpaces()
            if (pos >= source.length) return emptyList()
            val c = source[pos]
            return when {
                c == '{' -> readGroup()
                c == '\\' -> {
                    val out = Builder()
                    parseCommand(out)
                    out.build()
                }
                else -> {
                    pos++
                    listOf(MathSegment(c.toString()))
                }
            }
        }

        private fun readOptionalBracket(): List<MathSegment>? {
            skipSpaces()
            if (pos >= source.length || source[pos] != '[') return null
            val start = pos + 1
            var i = start
            var depth = 0
            while (i < source.length) {
                when (source[i]) {
                    '{' -> depth++
                    '}' -> if (depth > 0) depth--
                    ']' -> if (depth == 0) break
                }
                i++
            }
            if (i >= source.length) return null
            val raw = source.substring(start, i)
            pos = i + 1
            return Parser(raw, display).parse()
        }

        private fun parseCommand(out: Builder) {
            // 调用方保证 source[pos] == '\\'
            pos++
            if (pos >= source.length) {
                out.append("\\")
                return
            }
            val next = source[pos]
            if (next == '\\') {
                pos++
                out.append(if (display) "\n" else " ")
                return
            }
            if (next == ',' || next == ':' || next == ';' || next == ' ') {
                pos++
                out.append(" ")
                return
            }
            if (next == '!') {
                pos++
                return
            }
            if (!next.isLetter()) {
                pos++
                out.append(if (next == '|') "‖" else next.toString())
                return
            }

            val start = pos
            while (pos < source.length && source[pos].isLetter()) pos++
            val name = source.substring(start, pos)
            if (pos < source.length && source[pos] == '*') pos++

            when (name) {
                "frac", "dfrac", "tfrac" -> {
                    out.appendAll(fraction(readArgument(), readArgument()))
                    return
                }
                "sqrt" -> {
                    val index = readOptionalBracket()
                    val arg = readArgument()
                    out.appendAll(sqrt(index, arg))
                    return
                }
                "binom" -> {
                    val n = readArgument()
                    val k = readArgument()
                    val b = Builder()
                    b.append("C(")
                    b.appendAll(n)
                    b.append(", ")
                    b.appendAll(k)
                    b.append(")")
                    out.appendAll(b.build())
                    return
                }
                "mathbb" -> {
                    val arg = readArgument().joinToString("") { it.text }
                    out.append(doubleStruck(arg))
                    return
                }
                "mathbf", "mathrm", "mathit", "mathsf", "mathtt", "mathnormal",
                "boldsymbol", "textbf", "textit", "textrm", "textsf", "texttt",
                "text", "mbox", "operatorname", "boxed", "underbrace", "overbrace",
                "underline", "overline" -> {
                    out.appendAll(readArgument())
                    return
                }
                "begin" -> {
                    val env = readRawGroup()
                    if (env in MATRIX_ARRAY_ENVS) readRawGroup() // array/tabular 的列格式
                    return
                }
                "end" -> {
                    readRawGroup()
                    return
                }
                "left", "right", "middle", "big", "Big", "bigg", "Bigg", "bigl", "bigr",
                "Bigl", "Bigr", "biggl", "biggr", "Biggl", "Biggr" -> {
                    // \left. / \right. 是隐形定界符；其它定界符留给主循环原样输出。
                    if (pos < source.length && source[pos] == '.') pos++
                    return
                }
                "displaystyle", "textstyle", "scriptstyle", "scriptscriptstyle",
                "limits", "nolimits", "nonumber", "notag", "hline", "mathstrut",
                "strut", "relax", "allowbreak" -> {
                    return
                }
                "quad" -> {
                    out.append("  ")
                    return
                }
                "qquad" -> {
                    out.append("    ")
                    return
                }
                "label", "phantom", "vphantom", "hphantom", "hspace", "vspace", "color" -> {
                    readRawGroup()
                    return
                }
                "textcolor" -> {
                    readRawGroup()
                    out.appendAll(readArgument())
                    return
                }
                "not" -> {
                    out.append("¬")
                    return
                }
                "pmod" -> {
                    out.append(" (mod ")
                    out.appendAll(readArgument())
                    out.append(")")
                    return
                }
                "mod" -> {
                    out.append(" mod ")
                    return
                }
                else -> {
                    ACCENTS[name]?.let { mark ->
                        val arg = readArgument()
                        val text = arg.joinToString("") { it.text }
                        if (text.length == 1) {
                            out.append(text + mark)
                        } else {
                            out.appendAll(arg)
                        }
                        return
                    }
                    SYMBOLS[name]?.let { symbol ->
                        out.append(symbol)
                        return
                    }
                    if (name in OPERATORS) {
                        out.append(name)
                        return
                    }
                    // 未收录：去掉反斜杠保留命令名，至少不把源码原样丢给用户。
                    out.append(name)
                    return
                }
            }
        }

        private fun fraction(
            numerator: List<MathSegment>,
            denominator: List<MathSegment>,
        ): List<MathSegment> {
            val numText = numerator.joinToString("") { it.text }
            val denText = denominator.joinToString("") { it.text }
            val b = Builder()
            val numComplex = numText.length > 1 || numText.any { it.isWhitespace() }
            val denComplex = denText.length > 1 || denText.any { it.isWhitespace() }
            if (numComplex) b.append("(")
            b.appendAll(numerator)
            if (numComplex) b.append(")")
            b.append("/")
            if (denComplex) b.append("(")
            b.appendAll(denominator)
            if (denComplex) b.append(")")
            return b.build()
        }

        private fun sqrt(
            index: List<MathSegment>?,
            arg: List<MathSegment>,
        ): List<MathSegment> {
            val b = Builder()
            if (index != null) b.appendAll(index, MathStyle.SUPERSCRIPT)
            val argText = arg.joinToString("") { it.text }
            b.append(if (argText.length <= 1) "√" else "√(")
            b.appendAll(arg)
            if (argText.length > 1) b.append(")")
            return b.build()
        }
    }

    /**
     * 只把常见且字体一定有的 ℂ/ℍ/ℕ/ℙ/ℚ/ℝ/ℤ 映射成双线字母；
     * 其余字母保持普通大写，避免部分设备缺少数学字母字体时出现方框。
     */
    private fun doubleStruck(text: String): String = buildString {
        for (c in text) {
            append(
                when (c) {
                    'C' -> "ℂ"
                    'H' -> "ℍ"
                    'N' -> "ℕ"
                    'P' -> "ℙ"
                    'Q' -> "ℚ"
                    'R' -> "ℝ"
                    'Z' -> "ℤ"
                    else -> c.toString()
                },
            )
        }
    }

    private fun normalize(segments: List<MathSegment>): List<MathSegment> {
        val nonEmpty = segments.filter { it.text.isNotEmpty() }
        if (nonEmpty.isEmpty()) return emptyList()
        val merged = ArrayList<MathSegment>(nonEmpty.size)
        for ((index, segment) in nonEmpty.withIndex()) {
            var text = segment.text.replace(MULTI_SPACE, " ")
            if (index == 0) text = text.trimStart()
            if (index == nonEmpty.lastIndex) text = text.trimEnd()
            if (text.isEmpty()) continue
            val last = merged.lastOrNull()
            if (last != null && last.style == segment.style) {
                merged[merged.lastIndex] = last.copy(text = last.text + text)
            } else {
                merged += MathSegment(text, segment.style)
            }
        }
        return merged
    }

    private val MATRIX_ARRAY_ENVS = setOf("array", "tabular", "tabularx", "eqnarray")

    private val ACCENTS = mapOf(
        "hat" to "\u0302",
        "widehat" to "\u0302",
        "tilde" to "\u0303",
        "widetilde" to "\u0303",
        "bar" to "\u0304",
        "vec" to "\u20D7",
        "dot" to "\u0307",
        "ddot" to "\u0308",
        "acute" to "\u0301",
        "grave" to "\u0300",
        "breve" to "\u0306",
        "check" to "\u030C",
    )

    private val OPERATORS = setOf(
        "sin", "cos", "tan", "cot", "sec", "csc",
        "arcsin", "arccos", "arctan", "sinh", "cosh", "tanh", "coth",
        "log", "ln", "lg", "exp", "lim", "limsup", "liminf",
        "max", "min", "sup", "inf", "det", "dim", "ker", "deg",
        "gcd", "hom", "arg", "Pr",
    )

    private val SYMBOLS: Map<String, String> = mapOf(
        "alpha" to "α", "beta" to "β", "gamma" to "γ", "delta" to "δ",
        "epsilon" to "ε", "varepsilon" to "ε", "zeta" to "ζ", "eta" to "η",
        "theta" to "θ", "vartheta" to "ϑ", "iota" to "ι", "kappa" to "κ",
        "varkappa" to "ϰ", "lambda" to "λ", "mu" to "μ", "nu" to "ν",
        "xi" to "ξ", "pi" to "π", "varpi" to "ϖ", "rho" to "ρ",
        "varrho" to "ϱ", "sigma" to "σ", "varsigma" to "ς", "tau" to "τ",
        "upsilon" to "υ", "phi" to "φ", "varphi" to "φ", "chi" to "χ",
        "psi" to "ψ", "omega" to "ω",
        "Gamma" to "Γ", "Delta" to "Δ", "Theta" to "Θ", "Lambda" to "Λ",
        "Xi" to "Ξ", "Pi" to "Π", "Sigma" to "Σ", "Upsilon" to "Υ",
        "Phi" to "Φ", "Psi" to "Ψ", "Omega" to "Ω",
        "times" to "×", "div" to "÷", "pm" to "±", "mp" to "∓",
        "cdot" to "·", "ast" to "∗", "star" to "⋆", "bullet" to "•",
        "circ" to "∘", "degree" to "°", "prime" to "′", "backprime" to "‵",
        "le" to "≤", "leq" to "≤", "ge" to "≥", "geq" to "≥",
        "ne" to "≠", "neq" to "≠", "ll" to "≪", "gg" to "≫",
        "approx" to "≈", "sim" to "∼", "simeq" to "≃", "cong" to "≅",
        "equiv" to "≡", "propto" to "∝",
        "in" to "∈", "notin" to "∉", "ni" to "∋",
        "subset" to "⊂", "subseteq" to "⊆", "supset" to "⊃",
        "supseteq" to "⊇", "subsetneq" to "⊊", "supsetneq" to "⊋",
        "cup" to "∪", "cap" to "∩", "setminus" to "∖",
        "emptyset" to "∅", "varnothing" to "∅", "forall" to "∀", "exists" to "∃",
        "neg" to "¬", "lnot" to "¬", "wedge" to "∧", "vee" to "∨",
        "oplus" to "⊕", "otimes" to "⊗", "perp" to "⊥", "parallel" to "∥",
        "angle" to "∠", "triangle" to "△", "square" to "□", "blacksquare" to "■",
        "mid" to "∣", "nmid" to "∤", "vert" to "|", "Vert" to "‖",
        "lvert" to "|", "rvert" to "|", "lVert" to "‖", "rVert" to "‖",
        "langle" to "⟨", "rangle" to "⟩", "lfloor" to "⌊", "rfloor" to "⌋",
        "lceil" to "⌈", "rceil" to "⌉",
        "to" to "→", "rightarrow" to "→", "leftarrow" to "←", "gets" to "←",
        "leftrightarrow" to "↔", "Rightarrow" to "⇒", "Leftarrow" to "⇐",
        "Leftrightarrow" to "⇔", "implies" to "⟹", "iff" to "⟺",
        "mapsto" to "↦", "longrightarrow" to "⟶", "longleftarrow" to "⟵",
        "uparrow" to "↑", "downarrow" to "↓",
        "ldots" to "…", "dots" to "…", "cdots" to "⋯", "vdots" to "⋮", "ddots" to "⋱",
        "sum" to "∑", "prod" to "∏", "coprod" to "∐", "int" to "∫",
        "iint" to "∬", "iiint" to "∭", "oint" to "∮",
        "bigcup" to "⋃", "bigcap" to "⋂", "bigoplus" to "⨁", "bigotimes" to "⨂",
        "partial" to "∂", "nabla" to "∇", "infty" to "∞",
        "hbar" to "ℏ", "ell" to "ℓ", "Re" to "ℜ", "Im" to "ℑ", "aleph" to "ℵ",
        "colon" to ":", "backslash" to "\\",
    )
}
