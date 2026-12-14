package com.saule.lang.lexer

import com.intellij.lexer.LexerBase
import com.intellij.psi.TokenType
import com.intellij.psi.tree.IElementType
import com.saule.lang.lexer.SauleTokenTypes as T

/**
 * A single-pass, hand-written lexer for Saule.
 *
 * It is intentionally *forgiving*: unknown bytes become [TokenType.BAD_CHARACTER]
 * rather than aborting, and unterminated strings / block comments simply run to
 * end-of-file. Real error reporting is the `saule-lsp` server's job; this lexer
 * exists only to drive editor colouring, brace matching and commenting.
 *
 * Mirrors the token rules in `crates/saule-lexer/src/lib.rs`.
 *
 * A quoted string with a `${…}` in it is several tokens: [T.STRING] for the
 * text around each value, quotes included, [T.INTERPOLATION] for each `${`
 * and `}`, the value's own tokens, and [T.FORMAT_SPEC] for a `:spec`. The
 * values open, innermost last, are a stack; the state is 0 only outside
 * every string, so the editor restarts lexing only there.
 */
class SauleLexer : LexerBase() {

    private var buffer: CharSequence = ""
    private var endOffset = 0
    private var tokenStart = 0
    private var tokenEnd = 0
    private var currentToken: IElementType? = null

    /** The quote of the string each open `${…}` sits in, innermost last. */
    private val valueQuotes = ArrayList<Char>()

    /** How many brackets are open in each of those values, so the `}` of a
     *  table is not taken for the one that ends the value. */
    private val valueDepths = ArrayList<Int>()

    /** The quote of the string whose text comes next, or [NONE]. */
    private var inString = NONE

    /** The state where the current token starts, as [getState] reports it. */
    private var stateAtStart = 0

    override fun start(buffer: CharSequence, startOffset: Int, endOffset: Int, initialState: Int) {
        this.buffer = buffer
        this.endOffset = endOffset
        this.tokenStart = startOffset
        this.tokenEnd = startOffset
        valueQuotes.clear()
        valueDepths.clear()
        inString = NONE
        advance()
    }

    override fun getState(): Int = stateAtStart
    override fun getTokenType(): IElementType? = currentToken
    override fun getTokenStart(): Int = tokenStart
    override fun getTokenEnd(): Int = tokenEnd
    override fun getBufferSequence(): CharSequence = buffer
    override fun getBufferEnd(): Int = endOffset

    private fun peek(offset: Int): Char =
        if (tokenStart + offset < endOffset) buffer[tokenStart + offset] else '\u0000'

    override fun advance() {
        tokenStart = tokenEnd
        stateAtStart = if (inString == NONE && valueQuotes.isEmpty()) 0 else 1
        if (tokenStart >= endOffset) {
            currentToken = null
            return
        }

        val c = buffer[tokenStart]

        // A quoted string ends with its line, and the values open in it too.
        if (c == '\n') {
            inString = NONE
            valueQuotes.clear()
            valueDepths.clear()
        }

        // The string's text goes on after a value, spaces included.
        if (inString != NONE) {
            scanString(inString, tokenStart)
            return
        }

        // Inside a `${…}`, a `}` with no bracket open ends the value, and a
        // `:` with none open starts its format, which runs to that `}`.
        val top = valueDepths.lastIndex
        if (top >= 0 && valueDepths[top] == 0) {
            if (c == '}') {
                valueDepths.removeAt(top)
                inString = valueQuotes.removeAt(top)
                emit(1, T.INTERPOLATION)
                return
            }
            if (c == ':') {
                var i = tokenStart + 1
                while (i < endOffset && buffer[i] != '}' && buffer[i] != '\n') i++
                tokenEnd = i
                currentToken = T.FORMAT_SPEC
                return
            }
        }

        when {
            c.isWhitespace() -> { scanWhitespace(); currentToken = TokenType.WHITE_SPACE }

            // Comments: `--[[ … ]]` block, `--` line. Must be checked before the `-` operator.
            c == '-' && peek(1) == '-' -> scanComment()

            // Both quote styles, as in Lua; the opening quote is the only
            // one that closes the literal.
            c == '"' || c == '\'' -> scanString(c, tokenStart + 1)

            // `[[ … ]]` and `[==[ … ]==]`: a multi-line string, the text as
            // written. Before the operators, where `[` is a bracket.
            c == '[' && longLevel(tokenStart) >= 0 -> {
                tokenEnd = longEnd(tokenStart, longLevel(tokenStart))
                currentToken = T.STRING
            }

            c.isDigit() -> scanNumber()

            // A leading `.` followed by a digit is a float (e.g. `.5`); otherwise punctuation.
            c == '.' && peek(1).isDigit() -> scanNumber()

            isIdentStart(c) -> scanIdentifierOrKeyword()

            else -> scanOperatorOrPunctuation()
        }
    }

    // ── scanners ────────────────────────────────────────────────────────────

    private fun scanWhitespace() {
        tokenEnd = tokenStart + 1
        while (tokenEnd < endOffset && buffer[tokenEnd].isWhitespace()) tokenEnd++
    }

    /**
     * The number of `=` in a long bracket opening at [at]: `[[` is 0, `[==[`
     * is 2. -1 when the `[` there opens none, as `Lexer::long_open` says.
     */
    private fun longLevel(at: Int): Int {
        if (at >= endOffset || buffer[at] != '[') return -1
        var i = at + 1
        while (i < endOffset && buffer[i] == '=') i++
        return if (i < endOffset && buffer[i] == '[') i - at - 1 else -1
    }

    /**
     * Where a long bracket opening at [at] with [level] `=` ends: past the
     * `]` with as many `=` and a `]`, or at the end of the file when it is
     * never closed.
     */
    private fun longEnd(at: Int, level: Int): Int {
        var i = at + level + 2
        while (i < endOffset) {
            if (buffer[i] == ']') {
                var j = i + 1
                while (j < endOffset && buffer[j] == '=') j++
                if (j - i - 1 == level && j < endOffset && buffer[j] == ']') return j + 1
            }
            i++
        }
        return endOffset
    }

    private fun scanComment() {
        val level = longLevel(tokenStart + 2)
        if (level >= 0) {
            // Block comment, `--[[ … ]]` or `--[==[ … ]==]`: run to the
            // bracket with as many `=`, or EOF.
            tokenEnd = longEnd(tokenStart + 2, level)
            currentToken = T.BLOCK_COMMENT
        } else {
            // Line comment: run to end of line.
            var i = tokenStart + 2
            while (i < endOffset && buffer[i] != '\n') i++
            tokenEnd = i
            currentToken = T.LINE_COMMENT
        }
    }

    /**
     * A quoted string's text from [from] up to its closing quote, a `${`, or
     * the end of the line, as `Lexer::string` reads it: `\${` is text, and a
     * `$` not before a `{` is just a `$`. A `${` met before any text is read
     * is its own token, and opens a value.
     */
    private fun scanString(quote: Char, from: Int) {
        currentToken = T.STRING
        var i = from
        while (i < endOffset) {
            val ch = buffer[i]
            if (ch == '$' && i + 1 < endOffset && buffer[i + 1] == '{') {
                if (i > tokenStart) {
                    inString = quote
                    tokenEnd = i
                    return
                }
                valueQuotes.add(quote)
                valueDepths.add(0)
                inString = NONE
                tokenEnd = i + 2
                currentToken = T.INTERPOLATION
                return
            }
            when (ch) {
                '\\' -> i += 2            // skip the escaped char
                quote -> { i++; break }  // closing quote
                '\n' -> break            // unterminated — stop at newline
                else -> i++
            }
        }
        inString = NONE
        tokenEnd = i.coerceAtMost(endOffset)
    }

    private fun scanNumber() {
        var i = tokenStart
        var isFloat = false

        // A base prefix has to be checked before the decimal scan, or the `0`
        // would be eaten as an ordinary integer and `xFF` left as an
        // identifier. `_` groups digits inside these two forms only — in
        // decimal, `1_000` is `1` followed by the identifier `_000`.
        if (buffer[i] == '0' && i + 1 < endOffset) {
            val radix = when (buffer[i + 1]) {
                'x', 'X' -> 16
                'b', 'B' -> 2
                else -> 0
            }
            if (radix != 0) {
                var j = i + 2
                while (j < endOffset && (buffer[j] == '_' || digitIn(buffer[j], radix))) j++
                if (j > i + 2) {
                    tokenEnd = j
                    currentToken = T.INTEGER
                    return
                }
            }
        }

        while (i < endOffset && buffer[i].isDigit()) i++
        // Fractional part — only if a digit follows the dot, so `1..2` (concat)
        // and `1.foo` (member access) stay two tokens.
        if (i < endOffset && buffer[i] == '.' && i + 1 < endOffset && buffer[i + 1].isDigit()) {
            isFloat = true
            i++
            while (i < endOffset && buffer[i].isDigit()) i++
        }
        // Exponent: `1e9`, `1.5e-3`, `6E+23`. Always a float, as
        // `Lexer::number` reads it, and only when a digit really follows
        // the `e` and its optional sign: `1end` stays `1` then `end`.
        if (i < endOffset && (buffer[i] == 'e' || buffer[i] == 'E')) {
            var j = i + 1
            if (j < endOffset && (buffer[j] == '+' || buffer[j] == '-')) j++
            if (j < endOffset && buffer[j].isDigit()) {
                isFloat = true
                while (j < endOffset && buffer[j].isDigit()) j++
                i = j
            }
        }

        // Trailing `f` / `F` suffix forces a float, so `1f` is `1.0`. Only a
        // suffix when no further identifier character follows, which keeps
        // `1foo` as `1` then `foo` rather than `1f` then `oo`.
        if (i < endOffset && (buffer[i] == 'f' || buffer[i] == 'F') &&
            (i + 1 >= endOffset || !isIdentPart(buffer[i + 1]))
        ) {
            isFloat = true
            i++
        }
        tokenEnd = i
        currentToken = if (isFloat) T.FLOAT else T.INTEGER
    }

    private fun scanIdentifierOrKeyword() {
        var i = tokenStart + 1
        while (i < endOffset && isIdentPart(buffer[i])) i++
        tokenEnd = i
        val text = buffer.subSequence(tokenStart, tokenEnd).toString()

        currentToken = when {
            // Straight after a `.` or a `?.` a word is a member's name,
            // whatever it spells: `String.match(s, p)` is a call, not the
            // start of a `match`. The parser reads it the same way
            // (`Parser::member_name`). `super` keeps its colour, because
            // `self.super(...)` is the parent's constructor and not a field.
            followsMemberDot() && text != "super" -> when {
                text[0].isUpperCase() -> T.TYPE_REF
                followedByCallParen(i) -> T.FUNCTION_CALL
                else -> T.IDENTIFIER
            }
            text in T.CONSTANT_KEYWORDS -> T.CONSTANT           // true/false/nil (before types: `nil`)
            text in T.CONTROL_KEYWORDS -> T.KW_CONTROL
            text in T.DECL_KEYWORDS -> T.KW_DECL
            text in T.OPERATOR_KEYWORDS -> T.KW_OPERATOR
            text in T.SELF_KEYWORDS -> T.KW_SELF
            text in T.PRIMITIVE_TYPES -> T.PRIMITIVE_TYPE
            text[0].isUpperCase() -> T.TYPE_REF                  // PascalCase → class/interface/enum/module
            followedByCallParen(i) -> T.FUNCTION_CALL
            followedByTrailingBlock(text, i) -> T.FUNCTION_CALL
            else -> T.IDENTIFIER
        }
    }

    /**
     * True if the name ending at [from] is called with a trailing block and
     * no parentheses, as tests are written: `test "adds" do`, `describe "Cart"
     * do`, and the hooks `before do` and `after do`.
     *
     * Only a quoted string may stand between the name and its `do`, and only
     * `before` and `after` may have nothing there: `while running do` is a
     * loop, and `running` no call.
     */
    private fun followedByTrailingBlock(name: String, from: Int): Boolean {
        var j = skipBlanks(from)
        if (j >= endOffset) return false
        val quote = buffer[j]
        if (quote == '"' || quote == '\'') {
            if (j == from) return false
            j++
            while (j < endOffset && buffer[j] != quote) {
                if (buffer[j] == '\n') return false
                if (buffer[j] == '\\') j++
                j++
            }
            if (j >= endOffset) return false
            j = skipBlanks(j + 1)
        } else if (name != "before" && name != "after") {
            return false
        }
        if (j == from) return false
        return j + 2 <= endOffset && buffer[j] == 'd' && buffer[j + 1] == 'o' &&
            (j + 2 == endOffset || !isIdentPart(buffer[j + 2]))
    }

    /**
     * True if the token being scanned starts right after a member dot: `.`
     * or `?.`, and not the second dot of `..`.
     */
    private fun followsMemberDot(): Boolean {
        val dot = tokenStart - 1
        if (dot < 0 || buffer[dot] != '.') return false
        return dot == 0 || buffer[dot - 1] != '.'
    }

    /**
     * True if what follows [from] opens a call — either `(` directly, or a
     * generic instantiation `<T, U>` and *then* `(`, as in
     * `filter<integer>(nums)`.
     *
     * The trailing `(` is what separates the generic form from a plain
     * `a < b`; the real parser decides the same question by speculative parse
     * (`Parser::try_eat_generic_call_args`). Scanning stops at end of line so
     * a stray `<` costs one line rather than the rest of the file.
     */
    private fun followedByCallParen(from: Int): Boolean {
        var j = skipBlanks(from)
        if (j >= endOffset) return false
        if (buffer[j] != '<') return buffer[j] == '('

        // Walk the `<...>` window. It has to close on this line and hold
        // nothing that could not be a type argument; anything else means the
        // `<` was a comparison after all.
        var depth = 0
        while (j < endOffset && buffer[j] != '\n') {
            val c = buffer[j]
            if (c == '<') {
                depth++
            } else if (c == '>') {
                depth--
                if (depth == 0) {
                    val k = skipBlanks(j + 1)
                    return k < endOffset && buffer[k] == '('
                }
            } else if (!isTypeArgChar(c)) {
                return false
            } else if (isIdentStart(c) && (j == 0 || !isIdentPart(buffer[j - 1]))) {
                // A whole word. Type arguments are names and `fn`; `and`,
                // `or`, `not` and the rest belong to an expression, so
                // `a < b and c > (d)` is two comparisons, as the parser says.
                var k = j + 1
                while (k < endOffset && isIdentPart(buffer[k])) k++
                val word = buffer.subSequence(j, k).toString()
                if (word != "fn" && word != "nil" && isReserved(word)) return false
                j = k
                continue
            }
            j++
        }
        return false
    }

    private fun isReserved(word: String): Boolean =
        word in T.CONTROL_KEYWORDS || word in T.DECL_KEYWORDS || word in T.OPERATOR_KEYWORDS ||
            word in T.SELF_KEYWORDS || word in T.CONSTANT_KEYWORDS

    /** Offset of the first non-blank character at/after [from], within the line. */
    private fun skipBlanks(from: Int): Int {
        var j = from
        while (j < endOffset && (buffer[j] == ' ' || buffer[j] == '\t')) j++
        return j
    }

    /** Characters legal inside `<...>`: names, separators, `?`, and `fn(...) -> T`. */
    private fun isTypeArgChar(c: Char): Boolean =
        isIdentPart(c) || c == ',' || c == '?' || c == '(' || c == ')' ||
            c == '-' || c == ' ' || c == '\t'

    private fun scanOperatorOrPunctuation() {
        val c = peek(0)
        val c1 = peek(1)
        val c2 = peek(2)

        // Longest-match on multi-char operators.
        val two = "$c$c1"
        val three = "$c$c1$c2"

        when {
            three == "..." -> emit(3, T.OPERATOR)                      // variadic
            three == "..=" -> emit(3, T.OPERATOR)                      // concat-assign
            three == "<<=" || three == ">>=" -> emit(3, T.OPERATOR)    // shift-assign
            two == ".." -> emit(2, T.OPERATOR)                         // concat
            // Compound assignment: `+=`, `-=`, `*=`, `/=`, `%=`, `^=`,
            // `&=`, `|=`. Must precede the single-char fallback below, or
            // `+=` would split into two operator tokens. (`~=` is absent on
            // purpose — see the note in `saule_lexer::Token`.)
            c in "+-*/%^&|" && c1 == '=' -> emit(2, T.OPERATOR)
            two == "?." || two == "??" -> emit(2, T.OPERATOR)          // null-safe / coalesce
            two == "==" || two == "!=" || two == "<=" || two == ">=" -> emit(2, T.OPERATOR)
            two == "<<" || two == ">>" -> emit(2, T.OPERATOR)          // shifts
            two == "->" || two == "=>" -> emit(2, T.OPERATOR)          // return-type / arrow-lambda
            c == '.' -> emit(1, T.DOT)
            c == ',' -> emit(1, T.COMMA)
            c == ';' -> emit(1, T.SEMICOLON)
            c == '(' -> emit(1, T.LPAREN)
            c == ')' -> emit(1, T.RPAREN)
            c == '{' -> emit(1, T.LBRACE)
            c == '}' -> emit(1, T.RBRACE)
            c == '[' -> emit(1, T.LBRACKET)
            c == ']' -> emit(1, T.RBRACKET)
            c in "+-*/%^=<>#!?:&|~" -> emit(1, T.OPERATOR)
            else -> emit(1, TokenType.BAD_CHARACTER)
        }
    }

    private fun emit(len: Int, type: IElementType) {
        tokenEnd = (tokenStart + len).coerceAtMost(endOffset)
        currentToken = type
        // Brackets inside a `${…}` are counted, so only its own `}` ends it.
        val top = valueDepths.lastIndex
        if (top >= 0) {
            when (type) {
                T.LPAREN, T.LBRACE, T.LBRACKET -> valueDepths[top] = valueDepths[top] + 1
                T.RPAREN, T.RBRACE, T.RBRACKET -> valueDepths[top] = valueDepths[top] - 1
            }
        }
    }

    private companion object {
        /** No string's text comes next. */
        const val NONE = '\u0000'

        fun isIdentStart(c: Char) = c == '_' || c.isLetter()
        fun isIdentPart(c: Char) = c == '_' || c.isLetterOrDigit()

        /** True if [c] is an ASCII digit in [radix], the only two bases Saule has. */
        fun digitIn(c: Char, radix: Int): Boolean = when (radix) {
            2 -> c == '0' || c == '1'
            16 -> c in '0'..'9' || c in 'a'..'f' || c in 'A'..'F'
            else -> false
        }
    }
}
