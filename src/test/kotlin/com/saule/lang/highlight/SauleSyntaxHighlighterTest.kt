package com.saule.lang.highlight

import com.intellij.openapi.editor.colors.TextAttributesKey
import com.intellij.psi.TokenType
import com.saule.lang.lexer.SauleLexer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import com.saule.lang.highlight.SauleSyntaxHighlighter as H

/**
 * Which colour each token is given.
 *
 * The lexer decides what a piece of text is ([com.saule.lang.lexer.SauleLexerTest]);
 * this is the step after it, the table from kinds of token to colour keys. A
 * kind with no row in that table is drawn in the default colour, silently.
 */
class SauleSyntaxHighlighterTest {

    private val highlighter = H()

    /** The colour key of the first token of [source] whose text is [text]. */
    private fun keyOf(source: String, text: String): TextAttributesKey? {
        val lexer = SauleLexer()
        lexer.start(source, 0, source.length, 0)
        while (lexer.tokenType != null) {
            if (source.substring(lexer.tokenStart, lexer.tokenEnd) == text) {
                return highlighter.getTokenHighlights(lexer.tokenType!!).singleOrNull()
            }
            lexer.advance()
        }
        throw AssertionError("no token `$text` in `$source`")
    }

    @Test
    fun `every token of the conformance program has a colour`() {
        val source = javaClass.getResource("/tokens.sau")!!.readText().replace("\r\n", "\n")
        val lexer = highlighter.highlightingLexer
        lexer.start(source, 0, source.length, 0)
        var tokens = 0
        while (lexer.tokenType != null) {
            val type = lexer.tokenType!!
            if (type != TokenType.WHITE_SPACE) {
                tokens++
                val keys = highlighter.getTokenHighlights(type)
                val text = source.substring(lexer.tokenStart, lexer.tokenEnd)
                assertEquals("one colour for $type `$text`", 1, keys.size)
            }
            lexer.advance()
        }
        assertTrue("the program was read", tokens > 700)
    }

    @Test
    fun `each kind of word has its own key`() {
        val src = "export class Point extends Shape\n" +
            "  fn area(self) -> float\n" +
            "    if not ok and x is integer then return nil end\n" +
            "    return self.width * scale(2.5) -- twice\n" +
            "  end\n" +
            "end\n"
        assertEquals(H.DECL_KEYWORD, keyOf(src, "export"))
        assertEquals(H.DECL_KEYWORD, keyOf(src, "class"))
        assertEquals(H.DECL_KEYWORD, keyOf(src, "fn"))
        assertEquals(H.TYPE_REF, keyOf(src, "Point"))
        assertEquals(H.PRIMITIVE_TYPE, keyOf(src, "float"))
        assertEquals(H.KEYWORD, keyOf(src, "if"))
        assertEquals(H.KEYWORD, keyOf(src, "return"))
        assertEquals(H.KEYWORD, keyOf(src, "end"))
        assertEquals(H.OPERATOR_KEYWORD, keyOf(src, "not"))
        assertEquals(H.OPERATOR_KEYWORD, keyOf(src, "is"))
        assertEquals(H.SELF_KEYWORD, keyOf(src, "self"))
        assertEquals(H.CONSTANT, keyOf(src, "nil"))
        assertEquals(H.IDENTIFIER, keyOf(src, "width"))
        assertEquals(H.FUNCTION_CALL, keyOf(src, "scale"))
        assertEquals(H.NUMBER, keyOf(src, "2.5"))
        assertEquals(H.OPERATOR, keyOf(src, "*"))
        assertEquals(H.OPERATOR, keyOf(src, "->"))
        assertEquals(H.DOT, keyOf(src, "."))
        assertEquals(H.PARENTHESES, keyOf(src, "("))
        assertEquals(H.LINE_COMMENT, keyOf(src, "-- twice"))
    }

    @Test
    fun `strings, block comments, brackets and separators have theirs`() {
        val src = "local t = {\"a\", [1]}; --[[ note ]]"
        assertEquals(H.STRING, keyOf(src, "\"a\""))
        assertEquals(H.BRACES, keyOf(src, "{"))
        assertEquals(H.BRACKETS, keyOf(src, "["))
        assertEquals(H.COMMA, keyOf(src, ","))
        assertEquals(H.SEMICOLON, keyOf(src, ";"))
        assertEquals(H.BLOCK_COMMENT, keyOf(src, "--[[ note ]]"))
    }

    @Test
    fun `a keyword after a dot is coloured as the member it is`() {
        assertEquals(H.FUNCTION_CALL, keyOf("String.match(s, p)", "match"))
        assertEquals(H.IDENTIFIER, keyOf("return range.end", "end"))
        assertEquals(H.SELF_KEYWORD, keyOf("self.super(name)", "super"))
    }

    @Test
    fun `every key is on the colour settings page, under a name`() {
        val page = SauleColorSettingsPage()
        val shown = page.attributeDescriptors.map { it.key }.toSet()
        val all = listOf(
            H.LINE_COMMENT, H.BLOCK_COMMENT, H.STRING, H.NUMBER, H.KEYWORD, H.DECL_KEYWORD,
            H.OPERATOR_KEYWORD, H.SELF_KEYWORD, H.CONSTANT, H.PRIMITIVE_TYPE, H.TYPE_REF,
            H.FUNCTION_CALL, H.IDENTIFIER, H.OPERATOR, H.PARENTHESES, H.BRACES, H.BRACKETS,
            H.COMMA, H.SEMICOLON, H.DOT,
        )
        for (key in all) {
            assertTrue("${key.externalName} can be recoloured", key in shown)
        }
        for (descriptor in page.attributeDescriptors) {
            assertTrue(descriptor.displayName.isNotBlank())
        }
        assertNotNull(page.highlighter)
    }

    @Test
    fun `the colour settings preview is a program the lexer reads whole`() {
        val demo = SauleColorSettingsPage().demoText
        val lexer = SauleLexer()
        lexer.start(demo, 0, demo.length, 0)
        while (lexer.tokenType != null) {
            val text = demo.substring(lexer.tokenStart, lexer.tokenEnd)
            assertTrue("`$text` is not a bad character", lexer.tokenType != TokenType.BAD_CHARACTER)
            lexer.advance()
        }
    }
}
