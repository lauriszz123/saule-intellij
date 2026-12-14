package com.saule.lang.lexer

import com.intellij.psi.TokenType
import com.intellij.psi.tree.IElementType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import com.saule.lang.lexer.SauleTokenTypes as T

/**
 * The lexer that colours the editor, checked against the one that compiles.
 *
 * `tokens.sau` holds every kind of token the language has, and `tokens.txt`
 * is what the real lexer (`crates/saule-lexer` in the `saule` repository)
 * makes of it: one token a line, its kind and its text. [SauleLexer] is a
 * second implementation of the same rules, and it has drifted before: `1e9`
 * is one float in the language and was an integer and a name here. Both
 * files are copies; the originals are in `grammar/conformance/` over there.
 *
 * The lexer is a plain class, so none of this needs an IDE fixture.
 */
class SauleLexerTest {

    private data class Lexeme(val kind: String, val text: String)

    private fun lex(source: CharSequence): List<Pair<IElementType, String>> {
        val lexer = SauleLexer()
        lexer.start(source, 0, source.length, 0)
        val out = ArrayList<Pair<IElementType, String>>()
        while (true) {
            val type = lexer.tokenType ?: break
            assertTrue("a token is never empty", lexer.tokenEnd > lexer.tokenStart)
            out.add(type to source.subSequence(lexer.tokenStart, lexer.tokenEnd).toString())
            lexer.advance()
        }
        return out
    }

    /** What the real lexer would call a token of this type. */
    private fun kindOf(type: IElementType): String = when (type) {
        T.LINE_COMMENT, T.BLOCK_COMMENT -> "comment"
        T.STRING -> "string"
        T.INTEGER -> "integer"
        T.INTERPOLATION -> "interp"
        T.FORMAT_SPEC -> "format"
        T.FLOAT -> "float"
        T.CONSTANT -> "constant"
        T.KW_CONTROL, T.KW_DECL, T.KW_OPERATOR, T.KW_SELF -> "keyword"
        T.IDENTIFIER, T.TYPE_REF, T.FUNCTION_CALL, T.PRIMITIVE_TYPE -> "name"
        TokenType.BAD_CHARACTER -> "bad"
        else -> "op"
    }

    private fun lexemes(source: CharSequence): List<Lexeme> =
        lex(source)
            .filter { it.first != TokenType.WHITE_SPACE }
            .map { Lexeme(kindOf(it.first), it.second) }

    private fun recorded(): List<Lexeme> =
        javaClass.getResource("/tokens.txt")!!.readText()
            .split("\n")
            .filter { it.isNotEmpty() }
            .map { line ->
                val tab = line.indexOf('\t')
                Lexeme(line.substring(0, tab), unescape(line.substring(tab + 1)))
            }

    private fun unescape(text: String): String {
        val out = StringBuilder()
        var i = 0
        while (i < text.length) {
            val c = text[i]
            if (c == '\\' && i + 1 < text.length) {
                out.append(
                    when (val next = text[i + 1]) {
                        'n' -> '\n'
                        't' -> '\t'
                        'r' -> '\r'
                        else -> next
                    },
                )
                i += 2
            } else {
                out.append(c)
                i++
            }
        }
        return out.toString()
    }

    private fun kindsOf(source: String): List<String> =
        lexemes(source).map { "${it.kind} ${it.text}" }

    private fun typeOf(source: String, text: String): IElementType =
        lex(source).first { it.second == text }.first

    @Test
    fun `agrees with the real lexer on every kind of token`() {
        val source = javaClass.getResource("/tokens.sau")!!.readText().replace("\r\n", "\n")
        val want = recorded()
        val got = lexemes(source)
        for (i in 0 until minOf(want.size, got.size)) {
            assertEquals(
                "token ${i + 1}, after `${want.subList(maxOf(0, i - 3), i).joinToString(" ") { it.text }}`",
                want[i],
                got[i],
            )
        }
        assertEquals("the same number of tokens", want.size, got.size)
    }

    @Test
    fun `every character of the source is in exactly one token`() {
        val source = javaClass.getResource("/tokens.sau")!!.readText()
        assertEquals(source, lex(source).joinToString("") { it.second })
    }

    @Test
    fun `nothing in an ordinary program is a bad character`() {
        val source = javaClass.getResource("/tokens.sau")!!.readText()
        assertEquals(emptyList<String>(), lex(source).filter { it.first == TokenType.BAD_CHARACTER }.map { it.second })
    }

    @Test
    fun `numbers of every form are one token each`() {
        val forms = listOf(
            "42" to T.INTEGER,
            "0xFF_ff" to T.INTEGER,
            "0b1010_0101" to T.INTEGER,
            "3.14" to T.FLOAT,
            ".5" to T.FLOAT,
            "1e9" to T.FLOAT,
            "1.5e-3" to T.FLOAT,
            "6E+23" to T.FLOAT,
            "2f" to T.FLOAT,
            "1.5F" to T.FLOAT,
        )
        for ((number, type) in forms) {
            assertEquals(number, listOf(type to number), lex(number))
        }
    }

    @Test
    fun `a number stops where the real lexer stops it`() {
        assertEquals(listOf("integer 1", "op ..", "integer 2"), kindsOf("1..2"))
        assertEquals(listOf("integer 1", "keyword end"), kindsOf("1end"))
        assertEquals(listOf("integer 1", "name e"), kindsOf("1e"))
        assertEquals(listOf("integer 1", "name foo"), kindsOf("1foo"))
        assertEquals(listOf("integer 1", "op .", "name x"), kindsOf("1.x"))
        assertEquals(listOf("float 1e5", "op +", "integer 2"), kindsOf("1e5+2"))
    }

    @Test
    fun `strings close on their own quote and stop at the end of the line`() {
        assertEquals(listOf("string \"a 'b' \\\" c\""), kindsOf("\"a 'b' \\\" c\""))
        assertEquals(listOf("string 'it\\'s'"), kindsOf("'it\\'s'"))
        assertEquals(listOf("string \"a -- b\""), kindsOf("\"a -- b\""))
        // Unterminated: the next line is code again.
        assertEquals(listOf("string \"open", "keyword end"), kindsOf("\"open\nend"))
    }

    @Test
    fun `comments are a line, or a block that runs to its close or the end`() {
        assertEquals(listOf("name x", "comment -- end fn"), kindsOf("x -- end fn"))
        assertEquals(listOf("comment --- doc"), kindsOf("--- doc"))
        assertEquals(listOf("comment --[[ a\nb ]]", "name x"), kindsOf("--[[ a\nb ]] x"))
        assertEquals(listOf("comment --[[ never closed\nend"), kindsOf("--[[ never closed\nend"))
        assertEquals(T.BLOCK_COMMENT, typeOf("--[[ a ]]", "--[[ a ]]"))
        assertEquals(T.LINE_COMMENT, typeOf("-- a", "-- a"))
    }

    @Test
    fun `operators take the longest spelling`() {
        for (op in listOf(
            "...", "..=", "<<=", ">>=", "..", "?.", "??", "==", "!=", "<=", ">=", "<<", ">>",
            "->", "=>", "+=", "-=", "*=", "/=", "%=", "^=", "&=", "|=",
        )) {
            assertEquals(op, listOf("name a", "op $op", "name b"), kindsOf("a $op b"))
        }
    }

    @Test
    fun `keywords are bucketed by what they do`() {
        for (word in listOf("if", "then", "else", "elseif", "end", "for", "while", "repeat", "until",
            "do", "in", "break", "continue", "return", "throw", "try", "catch", "finally", "match",
            "case", "when")) {
            assertEquals(word, T.KW_CONTROL, typeOf(word, word))
        }
        for (word in listOf("class", "interface", "enum", "type", "fn", "local", "const", "static",
            "export", "import", "from", "as", "extends", "implements")) {
            assertEquals(word, T.KW_DECL, typeOf(word, word))
        }
        for (word in listOf("and", "or", "not", "is")) assertEquals(word, T.KW_OPERATOR, typeOf(word, word))
        for (word in listOf("self", "super")) assertEquals(word, T.KW_SELF, typeOf(word, word))
        for (word in listOf("true", "false", "nil")) assertEquals(word, T.CONSTANT, typeOf(word, word))
    }

    @Test
    fun `names are a type, a call or a plain name`() {
        assertEquals(T.TYPE_REF, typeOf("local e: Error = x", "Error"))
        assertEquals(T.PRIMITIVE_TYPE, typeOf("local xs: integer[] = {}", "integer"))
        assertEquals(T.FUNCTION_CALL, typeOf("println(x)", "println"))
        assertEquals(T.IDENTIFIER, typeOf("println(x)", "x"))
        assertEquals(T.FUNCTION_CALL, typeOf("list.push (1)", "push"))
        // Type arguments before the call's paren.
        assertEquals(T.FUNCTION_CALL, typeOf("filter<integer>(nums)", "filter"))
        assertEquals(T.FUNCTION_CALL, typeOf("wrap<table<integer>>(nums)", "wrap"))
        // A comparison is not a call with type arguments.
        assertEquals(T.IDENTIFIER, typeOf("a < b and c > (d)", "a"))
        assertEquals(T.IDENTIFIER, typeOf("a < b\n(c)", "a"))
    }

    @Test
    fun `tests and their hooks are calls, written without parentheses`() {
        assertEquals(T.FUNCTION_CALL, typeOf("test \"adds\" do", "test"))
        assertEquals(T.FUNCTION_CALL, typeOf("describe 'Cart' do", "describe"))
        assertEquals(T.FUNCTION_CALL, typeOf("  before do", "before"))
        assertEquals(T.FUNCTION_CALL, typeOf("after do", "after"))
        assertEquals(T.FUNCTION_CALL, typeOf("test \"says \\\"hi\\\"\" do", "test"))
        // A loop's condition is no call, nor a name before a string that has no `do`.
        assertEquals(T.IDENTIFIER, typeOf("while running do", "running"))
        assertEquals(T.IDENTIFIER, typeOf("afterwards do", "afterwards"))
        assertEquals(T.IDENTIFIER, typeOf("test \"adds\"", "test"))
        assertEquals(T.IDENTIFIER, typeOf("test \"adds\ndo\"", "test"))
    }

    @Test
    fun `a word after a dot is a member's name, whatever it spells`() {
        assertEquals(T.FUNCTION_CALL, typeOf("String.match(s, p)", "match"))
        assertEquals(T.IDENTIFIER, typeOf("return range.end", "end"))
        assertEquals(T.IDENTIFIER, typeOf("local k = node?.type", "type"))
        assertEquals(T.TYPE_REF, typeOf("Shape.Circle(1.0)", "Circle"))
        // The parent's constructor keeps its colour.
        assertEquals(T.KW_SELF, typeOf("self.super(name)", "super"))
        // Not a member: the word after `..` is whatever it is.
        assertEquals(T.KW_OPERATOR, typeOf("a ..not b", "not"))
        // And a keyword with a space after the dot is a keyword again.
        assertEquals(T.KW_CONTROL, typeOf("x. end", "end"))
    }

    @Test
    fun `a value in a string is code between its own braces`() {
        // A table's `}` inside the value does not end it.
        assertEquals(
            listOf("string \"a ", "interp \${", "op {", "integer 1", "op }", "op [", "integer 1",
                "op ]", "op !", "interp }", "string  b\""),
            kindsOf("\"a \${ {1}[1]! } b\""),
        )
        // A `:` inside brackets is the call's, one outside them the format.
        assertEquals(T.FORMAT_SPEC, typeOf("\"\${f(a: x):.2f}\"", ":.2f"))
        assertEquals(T.IDENTIFIER, typeOf("\"\${f(a: x):.2f}\"", "x"))
        // `\${` is text, and so is a `$` alone.
        assertEquals(listOf("string \"\\\${end} \$5\""), kindsOf("\"\\\${end} \$5\""))
        // A string that ends with its line leaves no value open behind it.
        assertEquals(T.KW_CONTROL, typeOf("\"\${x\nend", "end"))
        assertEquals(T.KW_CONTROL, typeOf("\"\${x}\nend", "end"))
    }

    @Test
    fun `a lexer started in the middle of a file reads the same tokens`() {
        // The editor relexes from the last token before an edit whose state
        // is the initial one; inside a string with a `${…}` it is not.
        val source = javaClass.getResource("/tokens.sau")!!.readText()
        val whole = ArrayList<Triple<IElementType, Int, Int>>()
        val restartable = ArrayList<Int>()
        val lexer = SauleLexer()
        lexer.start(source, 0, source.length, 0)
        while (lexer.tokenType != null) {
            if (lexer.state == 0) restartable.add(whole.size)
            whole.add(Triple(lexer.tokenType!!, lexer.tokenStart, lexer.tokenEnd))
            lexer.advance()
        }
        val inStrings = whole.indices.filter { it !in restartable }.map { source.substring(whole[it].second, whole[it].third) }
        assertTrue("the parts of an interpolated string are not restart points: $inStrings", "\${" in inStrings && ":03d" in inStrings)
        for (from in restartable) {
            val restarted = SauleLexer()
            restarted.start(source, whole[from].second, source.length, 0)
            for (i in from until minOf(from + 40, whole.size)) {
                assertEquals(
                    "token $i after restarting at ${whole[from].second}",
                    whole[i],
                    Triple(restarted.tokenType, restarted.tokenStart, restarted.tokenEnd),
                )
                restarted.advance()
            }
        }
    }
}
