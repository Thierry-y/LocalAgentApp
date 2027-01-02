package com.yty.localagent.domain.chat

/**
 * 聊天里常见的 LaTeX 数学片段转成可读的 Unicode 文本。
 * 只覆盖集合、希腊字母、常用运算符、上下标和 \frac / \sqrt；不追求完整 LaTeX 排版，
 * 但至少不会再让用户看到原始 `$\mathbb{C}$`、`\frac{a}{b}` 这类源码。
 */
object MathText {
    private val MULTI_SPACE = Regex("[ \\t]+")

    fun format(latex: String, display: Boolean = false): String {
        val parsed = Parser(latex, display).parse()
        // 去掉排版产生的多余空格，行内公式和矩阵行看起来更干净。
        return parsed.lines().joinToString("\n") { line ->
            line.trim().replace(MULTI_SPACE, " ")
        }.trim()
    }

    private class Parser(private val source: String, private val display: Boolean) {
        private var pos = 0

        fun parse(): String {
            val out = StringBuilder()
            parseInto(out, stopAtBrace = false)
            return out.toString().trim()
        }

        private fun parseInto(out: StringBuilder, stopAtBrace: Boolean) {
            while (pos < source.length) {
                val c = source[pos]
                if (c == '}' && stopAtBrace) return
                when {
                    c == '{' -> out.append(readGroup())
                    c == '}' -> pos++ // 多余的右括号直接丢弃
                    c == '\\' -> parseCommand(out)
                    c == '^' || c == '_' -> {
                        pos++
                        val arg = readArgument()
                        out.append(if (c == '^') superscript(arg) else subscript(arg))
                    }
                    c == '&' -> {
                        out.append(' ')
                        pos++
                    }
                    c == '~' -> {
                        out.append(' ')
                        pos++
                    }
                    else -> {
                        out.append(c)
                        pos++
                    }
                }
            }
        }

        private fun readGroup(): String {
            if (pos >= source.length || source[pos] != '{') return ""
            pos++
            val out = StringBuilder()
            parseInto(out, stopAtBrace = true)
            if (pos < source.length && source[pos] == '}') pos++
            return out.toString()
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

        private fun readArgument(): String {
            skipSpaces()
            if (pos >= source.length) return ""
            val c = source[pos]
            return when {
                c == '{' -> readGroup()
                c == '\\' -> {
                    val sb = StringBuilder()
                    parseCommand(sb)
                    sb.toString()
                }
                else -> {
                    pos++
                    c.toString()
                }
            }
        }

        private fun readOptionalBracket(): String? {
            skipSpaces()
            if (pos >= source.length || source[pos] != '[') return null
            pos++
            val out = StringBuilder()
            while (pos < source.length && source[pos] != ']') {
                when {
                    source[pos] == '{' -> out.append(readGroup())
                    source[pos] == '\\' -> parseCommand(out)
                    else -> {
                        out.append(source[pos])
                        pos++
                    }
                }
            }
            if (pos < source.length && source[pos] == ']') pos++
            return out.toString()
        }

        private fun parseCommand(out: StringBuilder) {
            // 调用方保证 source[pos] == '\\'
            pos++
            if (pos >= source.length) {
                out.append('\\')
                return
            }
            val next = source[pos]
            if (next == '\\') {
                pos++
                out.append(if (display) '\n' else ' ')
                return
            }
            if (next == ',' || next == ':' || next == ';' || next == ' ') {
                pos++
                out.append(' ')
                return
            }
            if (next == '!') {
                pos++
                return
            }
            if (!next.isLetter()) {
                pos++
                // \| 在 LaTeX 里是双竖线，比显示成单个 | 更接近原意。
                out.append(if (next == '|') '‖' else next)
                return
            }

            val start = pos
            while (pos < source.length && source[pos].isLetter()) pos++
            val name = source.substring(start, pos)
            if (pos < source.length && source[pos] == '*') pos++

            when (name) {
                "frac", "dfrac", "tfrac" -> {
                    val numerator = readArgument()
                    val denominator = readArgument()
                    out.append(fraction(numerator, denominator))
                    return
                }
                "sqrt" -> {
                    val index = readOptionalBracket()
                    val arg = readArgument()
                    if (index == null) {
                        out.append(if (arg.length <= 1) "√$arg" else "√($arg)")
                    } else {
                        val prefix = superscript(index)
                        out.append(if (arg.length <= 1) "$prefix√$arg" else "$prefix√($arg)")
                    }
                    return
                }
                "binom" -> {
                    val n = readArgument()
                    val k = readArgument()
                    out.append("C($n, $k)")
                    return
                }
                "mathbb" -> {
                    out.append(doubleStruck(readArgument()))
                    return
                }
                "mathbf", "mathrm", "mathit", "mathsf", "mathtt", "mathnormal",
                "boldsymbol", "textbf", "textit", "textrm", "textsf", "texttt",
                "text", "mbox", "operatorname", "boxed", "underbrace", "overbrace",
                "underline", "overline" -> {
                    out.append(readArgument())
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
                "label" -> {
                    readRawGroup()
                    return
                }
                "phantom", "vphantom", "hphantom" -> {
                    readRawGroup()
                    return
                }
                "hspace", "vspace", "color" -> {
                    readRawGroup()
                    return
                }
                "textcolor" -> {
                    readRawGroup()
                    out.append(readArgument())
                    return
                }
                "not" -> {
                    out.append("¬")
                    return
                }
                "pmod" -> {
                    out.append(" (mod ")
                    out.append(readArgument())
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
                        out.append(if (arg.length == 1) arg + mark else arg)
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

        private fun fraction(numerator: String, denominator: String): String {
            val num = if (numerator.length > 1 || numerator.any { it.isWhitespace() }) {
                "($numerator)"
            } else {
                numerator
            }
            val den = if (denominator.length > 1 || denominator.any { it.isWhitespace() }) {
                "($denominator)"
            } else {
                denominator
            }
            return "$num/$den"
        }

        private fun superscript(text: String): String = script(text, SUPERSCRIPTS, "^")

        private fun subscript(text: String): String = script(text, SUBSCRIPTS, "_")

        private fun script(text: String, map: Map<Char, Char>, notation: String): String {
            if (text.isEmpty()) return ""
            val out = StringBuilder(text.length)
            for (c in text) {
                val mapped = map[c] ?: return "$notation($text)"
                out.append(mapped)
            }
            return out.toString()
        }
    }

    private fun doubleStruck(text: String): String = buildString {
        for (c in text) append(DOUBLE_STRUCK[c] ?: c.toString())
    }

    private fun mapAlphabet(plain: String, styled: String): Map<Char, String> {
        val styledPoints = styled.codePoints().toArray()
        if (plain.length != styledPoints.size) return emptyMap()
        return plain.indices.associate { index ->
            plain[index] to String(Character.toChars(styledPoints[index]))
        }
    }

    private fun zipMap(plain: String, styled: String): Map<Char, Char> =
        plain.zip(styled).toMap()

    private val DOUBLE_STRUCK: Map<Char, String> =
        mapAlphabet("ABCDEFGHIJKLMNOPQRSTUVWXYZ", "𝔸𝔹ℂ𝔻𝔼𝔽𝔾ℍ𝕀𝕁𝕂𝕃𝕄ℕ𝕆ℙℚℝ𝕊𝕋𝕌𝕍𝕎𝕏𝕐ℤ") +
            mapAlphabet("abcdefghijklmnopqrstuvwxyz", "𝕒𝕓𝕔𝕕𝕖𝕗𝕘𝕙𝕚𝕛𝕜𝕝𝕞𝕟𝕠𝕡𝕢𝕣𝕤𝕥𝕦𝕧𝕨𝕩𝕪𝕫") +
            mapAlphabet("0123456789", "𝟘𝟙𝟚𝟛𝟜𝟝𝟞𝟟𝟠𝟡")

    private val SUPERSCRIPTS = zipMap(
        "0123456789+-=()abcdefghijklmnoprstuvwxyz",
        "⁰¹²³⁴⁵⁶⁷⁸⁹⁺⁻⁼⁽⁾ᵃᵇᶜᵈᵉᶠᵍʰⁱʲᵏˡᵐⁿᵒᵖʳˢᵗᵘᵛʷˣʸᶻ",
    )

    private val SUBSCRIPTS = zipMap(
        "0123456789+-=()aehijklmnoprstuvx",
        "₀₁₂₃₄₅₆₇₈₉₊₋₌₍₎ₐₑₕᵢⱼₖₗₘₙₒₚᵣₛₜᵤᵥₓ",
    )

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
