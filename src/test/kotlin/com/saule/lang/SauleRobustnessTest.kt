package com.saule.lang

import com.intellij.psi.tree.IElementType
import com.saule.lang.format.SauleIndentModel
import com.saule.lang.lexer.SauleLexer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The lexer and the indent model run on every keystroke, on whatever the file
 * is at that moment: half a string, a block comment not yet closed, an `if`
 * without its `then`. An exception there is an IDE error balloon on every
 * keypress, and a token that skips or repeats a character breaks highlighting
 * for the rest of the file.
 *
 * So both are run on every prefix of the conformance programs, which is every
 * state the files pass through while being typed out, and on the programs
 * with each single character deleted, which is most of the ways a file is
 * broken while being edited.
 */
class SauleRobustnessTest {

    private val programs: List<Pair<String, String>> = listOf("/tokens.sau", "/indent-conformance.sau")
        .map { it to javaClass.getResource(it)!!.readText().replace("\r\n", "\n") }

    private fun lex(source: CharSequence, from: Int = 0): List<Triple<IElementType, Int, Int>> {
        val lexer = SauleLexer()
        lexer.start(source, from, source.length, 0)
        val out = ArrayList<Triple<IElementType, Int, Int>>()
        while (true) {
            val type = lexer.tokenType ?: break
            out.add(Triple(type, lexer.tokenStart, lexer.tokenEnd))
            lexer.advance()
        }
        return out
    }

    /** Every character of `source` from `from` on is in exactly one token. */
    private fun assertCovers(what: String, source: CharSequence, from: Int = 0) {
        var at = from
        for ((type, start, end) in lex(source, from)) {
            assertEquals("$what: $type starts where the last token ended", at, start)
            assertTrue("$what: $type at $start is not empty", end > start)
            at = end
        }
        assertEquals("$what: the tokens reach the end", source.length, at)
    }

    /** The start and end of the line holding `offset`. */
    private fun lineAround(text: CharSequence, offset: Int): Pair<Int, Int> {
        val at = offset.coerceIn(0, text.length)
        var start = at
        while (start > 0 && text[start - 1] != '\n') start--
        var end = at
        while (end < text.length && text[end] != '\n') end++
        return start to end
    }

    private fun assertIndentable(what: String, text: CharSequence, offset: Int) {
        val (start, end) = lineAround(text, offset)
        val indent = SauleIndentModel.indentForLine(text, start, end)
        assertTrue("$what: blocks ${indent.blocks}", indent.blocks >= 0)
        assertTrue("$what: continuations ${indent.continuations}", indent.continuations >= 0)
    }

    @Test
    fun `every prefix of a file lexes and indents`() {
        for ((name, text) in programs) {
            for (cut in 0..text.length) {
                val prefix = text.substring(0, cut)
                assertCovers("$name cut at $cut", prefix)
                assertIndentable("$name cut at $cut", prefix, cut)
            }
        }
    }

    @Test
    fun `a file with any one character deleted lexes and indents`() {
        for ((name, text) in programs) {
            for (gone in text.indices) {
                val broken = text.removeRange(gone, gone + 1)
                assertCovers("$name without character $gone", broken)
                assertIndentable("$name without character $gone", broken, gone)
            }
        }
    }

    @Test
    fun `every line of a whole file indents`() {
        for ((name, text) in programs) {
            var start = 0
            for ((i, line) in text.split("\n").withIndex()) {
                assertIndentable("$name line ${i + 1}", text, start)
                start += line.length + 1
            }
        }
    }

    @Test
    fun `a lexer restarted at any token reads the same tokens to the end`() {
        // The editor relexes from the last token before an edit whose state
        // is 0, which the lexer says of every boundary outside a string, so
        // every one of those has to be a safe place to restart.
        for ((name, text) in programs) {
            val whole = lex(text)
            val lexer = SauleLexer()
            lexer.start(text, 0, text.length, 0)
            for ((i, token) in whole.withIndex()) {
                if (lexer.state == 0) {
                    assertEquals("$name restarted at token $i", whole.subList(i, whole.size), lex(text, token.second))
                }
                lexer.advance()
            }
        }
    }
}
