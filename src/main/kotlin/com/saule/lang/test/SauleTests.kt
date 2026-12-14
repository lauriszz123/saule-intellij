package com.saule.lang.test

import com.intellij.psi.TokenType
import com.intellij.psi.tree.IElementType
import com.saule.lang.format.SauleIndentModel
import com.saule.lang.lexer.SauleLexer
import com.saule.lang.lexer.SauleTokenTypes as T

/**
 * The tests in a file, found the way `saule test` finds them
 * (`saule_ast::test_items`): `test "name" do … end` and `describe "name" do
 * … end` written as statements at the top of the file or straight inside a
 * `describe`, and `fn test_name()` with no parameters at the top.
 *
 * A test's full name is its groups' names and its own, joined with
 * [SEPARATOR], as `saule test --filter NAME --exact` takes it. A label with a
 * `${…}` in it is only known once the file runs, so it is left out, as
 * `saule test --list` leaves it out.
 */
object SauleTests {

    /** What `saule test` joins a group's name and its tests' with. */
    const val SEPARATOR = " › "

    enum class Kind { GROUP, BLOCK, FUNCTION }

    /**
     * A test or group: its full name, the offset of the word that starts it,
     * and the offset of the line after its `end`.
     */
    data class Item(val name: String, val kind: Kind, val offset: Int, val end: Int)

    private data class Token(val type: IElementType, val text: String, val start: Int)

    fun find(text: CharSequence): List<Item> {
        val tokens = tokens(text)
        val depths = SauleIndentModel.lineDepths(text)
        val found = ArrayList<Pair<Item, Int>>()
        // The groups open around the line being read, with their depths.
        val groups = ArrayList<Pair<String, Int>>()
        for ((index, token) in tokens.withIndex()) {
            val depth = depths[token.start] ?: continue
            while (groups.isNotEmpty() && groups.last().second >= depth.blocks) groups.removeLast()
            if (depth.continuations > 0 || depth.blocks != groups.size) continue
            val (label, kind) = itemAt(tokens, index, topLevel = groups.isEmpty()) ?: continue
            val name = (groups.map { it.first } + label).joinToString(SEPARATOR)
            found.add(Item(name, kind, token.start, text.length) to depth.blocks)
            if (kind == Kind.GROUP) groups.add(label to depth.blocks)
        }
        // An item ends where a line is no deeper than the item's own.
        return found.map { (item, blocks) ->
            val end = depths.entries.firstOrNull { (start, d) -> start > item.offset && d.blocks <= blocks }?.key
            if (end == null) item else item.copy(end = end)
        }
    }

    /** The innermost test or group around [offset]. */
    fun at(items: List<Item>, offset: Int): Item? =
        items.filter { offset >= it.offset && offset < it.end }.maxByOrNull { it.offset }

    /** The test or group that begins at `tokens[index]`, if one does. */
    private fun itemAt(tokens: List<Token>, index: Int, topLevel: Boolean): Pair<String, Kind>? {
        val word = tokens[index].text
        fun at(i: Int): Token? = tokens.getOrNull(index + i)
        if (word == "test" || word == "describe") {
            val kind = if (word == "test") Kind.BLOCK else Kind.GROUP
            // `test "name" do`
            val label = at(1)
            if (label?.type == T.STRING && at(2)?.text == "do") {
                return unquote(label.text)?.let { it to kind }
            }
            // `test("name", fn() … end)`
            if (at(1)?.text == "(" && at(2)?.type == T.STRING && at(3)?.text == "," && at(4)?.text == "fn") {
                return unquote(at(2)!!.text)?.let { it to kind }
            }
            return null
        }
        if (word == "fn" && topLevel) {
            val name = at(1)?.text ?: return null
            if (name.startsWith("test_") && at(2)?.text == "(" && at(3)?.text == ")") {
                return name to Kind.FUNCTION
            }
        }
        return null
    }

    /** The text of a plain string literal; null for one that is not plain. */
    internal fun unquote(literal: String): String? {
        if (literal.length < 2) return null
        // `[[ … ]]` and `[==[ … ]==]` hold their text as written.
        Regex("""^\[(=*)\[([\s\S]*)]\1]$""").matchEntire(literal)?.let { return it.groupValues[2] }
        val quote = literal[0]
        if ((quote != '"' && quote != '\'') || literal.last() != quote) return null
        val out = StringBuilder()
        var i = 1
        while (i < literal.length - 1) {
            val c = literal[i]
            if (c == '\\' && i + 1 < literal.length - 1) {
                out.append(
                    when (val next = literal[i + 1]) {
                        'n' -> '\n'
                        't' -> '\t'
                        'r' -> '\r'
                        '0' -> '\u0000'
                        else -> next
                    },
                )
                i += 2
                continue
            }
            if (c == '$' && literal.getOrNull(i + 1) == '{') return null
            out.append(c)
            i++
        }
        return out.toString()
    }

    private fun tokens(text: CharSequence): List<Token> {
        val out = ArrayList<Token>()
        val lexer = SauleLexer()
        lexer.start(text, 0, text.length, 0)
        while (true) {
            val type = lexer.tokenType ?: break
            if (type != TokenType.WHITE_SPACE && type != T.LINE_COMMENT && type != T.BLOCK_COMMENT) {
                out.add(Token(type, text.subSequence(lexer.tokenStart, lexer.tokenEnd).toString(), lexer.tokenStart))
            }
            lexer.advance()
        }
        return out
    }
}
