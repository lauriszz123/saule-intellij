package com.saule.lang.format

import com.intellij.psi.TokenType
import com.intellij.psi.codeStyle.CommonCodeStyleSettings
import com.intellij.psi.tree.IElementType
import com.saule.lang.SauleIndentDefaults
import com.saule.lang.lexer.SauleLexer
import com.saule.lang.lexer.SauleTokenTypes as T

/**
 * How far one source line is indented.
 *
 * Split in two because the Code Style page has two knobs: [blocks] is counted in
 * *Indent* units (one per enclosing `class` / `fn` / `if` / … block) and
 * [continuations] in *Continuation indent* units (one per still-open bracket).
 */
data class SauleIndent(val blocks: Int, val continuations: Int) {

    /** Render as literal indent text, honouring tabs / spaces / sizes. */
    fun render(options: CommonCodeStyleSettings.IndentOptions): String {
        val indentSize = options.INDENT_SIZE.takeIf { it > 0 } ?: SauleIndentDefaults.INDENT
        val continuationSize =
            options.CONTINUATION_INDENT_SIZE.takeIf { it > 0 } ?: indentSize

        if (!options.USE_TAB_CHARACTER) {
            return " ".repeat(blocks * indentSize + continuations * continuationSize)
        }
        // "Smart tabs" is the platform's name for tabs-to-indent, spaces-to-align.
        // A continuation is alignment inside an unclosed bracket, so it gets
        // spaces; the block levels are real indentation and get hard tabs.
        return if (options.SMART_TABS) {
            "\t".repeat(blocks) + " ".repeat(continuations * continuationSize)
        } else {
            "\t".repeat(blocks + continuations)
        }
    }

    companion object {
        val ZERO = SauleIndent(0, 0)
    }
}

/**
 * Works out the indentation of any line of Saule source.
 *
 * `saule-lsp` owns *formatting*, but it is not in the loop while you type, so
 * the IDE needs its own answer to "how far in does this line start?" for
 * pressing Enter, for `Adjust Indent`, and for the auto-dedent of `end`.
 *
 * The model is a stack machine over the token stream rather than the PSI —
 * [com.saule.lang.SauleParserDefinition] builds a deliberately flat tree, and a
 * stack is anyway what matches Saule's `keyword … end` block syntax. Everything
 * here is derived from the printer in `crates/saule-fmt/src/lib.rs`; keep the
 * two in step or the editor and `saule fmt` will disagree.
 */
object SauleIndentModel {

    /**
     * A block that is currently open.
     *
     * [INTERFACE] is tracked separately because an interface body holds bare
     * method *signatures* — `fn foo()` with no `end` — so `fn` must not open a
     * block there ([saule_fmt::method_sig]).
     *
     * [CASE] is a `match` arm: `case … then` followed by a newline indents its
     * statements, and the arm is closed by the next `case` or by the `match`'s
     * `end` rather than by one of its own.
     *
     * [LOOP_HEADER] is a `for` / `while` whose header has not reached its
     * `do` yet, and [IF_HEADER] an `if` / `elseif` that has not reached its
     * `then`. Neither is a level until then: a condition broken inside a
     * call's brackets is one level in from the keyword, where `saule fmt`
     * puts it, and the body after the `do` or the `then` is one level in too.
     *
     * The rest are what keep this in step with `saule fmt`:
     *
     * [FN_HEADER] is a `fn` whose parameter list has not closed. Its body has
     * not started, so it is no level yet.
     *
     * [INLINE_CASE] is `case … then value`. An arm on one line steps nothing in.
     *
     * [BRACKET] is open with nothing decided. [SETTLED_BRACKET] was followed by
     * a line break, so its contents are one level in. [HUGGED_BRACKET] holds a
     * block on the line it opened on (`f(fn()`) and stays no level at all.
     */
    private enum class Frame {
        BLOCK,
        LOOP_HEADER,
        IF_HEADER,
        INTERFACE,
        CASE,
        BRACKET,
        FN_HEADER,
        INLINE_CASE,
        SETTLED_BRACKET,
        HUGGED_BRACKET,
    }

    private fun isBracket(frame: Frame?): Boolean =
        frame == Frame.BRACKET || frame == Frame.SETTLED_BRACKET || frame == Frame.HUGGED_BRACKET

    /** Turn the undecided brackets on top of the stack into [to]. */
    private fun decideBrackets(stack: ArrayList<Frame>, to: Frame) {
        var i = stack.lastIndex
        while (i >= 0 && stack[i] == Frame.BRACKET) {
            stack[i] = to
            i--
        }
    }

    /**
     * A line has ended with brackets still undecided: their contents start
     * on the next line.
     *
     * However many opened on that line, the contents are one level in, not
     * one per bracket: `HStack(children: {` steps what follows in once, and
     * the `})` that closes both sits back where the line began. So the
     * innermost bracket carries the level and the ones it opened inside
     * carry none.
     */
    private fun settleBrackets(stack: ArrayList<Frame>) {
        var i = stack.lastIndex
        var innermost = true
        while (i >= 0 && stack[i] == Frame.BRACKET) {
            stack[i] = if (innermost) Frame.SETTLED_BRACKET else Frame.HUGGED_BRACKET
            innermost = false
            i--
        }
    }

    /** Push a frame that opens a block, which hugs any bracket still undecided. */
    private fun pushBlock(stack: ArrayList<Frame>, frame: Frame) {
        decideBrackets(stack, Frame.HUGGED_BRACKET)
        stack.add(frame)
    }

    /** Keywords that open a block closed by `end` (or, for `repeat`, `until`). */
    private val BLOCK_OPENERS = setOf("class", "enum", "repeat", "try", "match")

    /**
     * Loop keywords, whose header runs up to a `do`.
     *
     * Kept apart from [BLOCK_OPENERS] only so that `do` can tell the two uses
     * of itself apart: it terminates a loop header (which has already opened a
     * block), and anywhere else it opens a *trailing block* —
     * `Canvas() do … end`, the sugar for a call whose last argument is a
     * block-bodied lambda ([saule_fmt::trailing_block_arg]). Both bodies are
     * one level in.
     */
    private val LOOP_OPENERS = setOf("while", "for")

    /** Keywords that continue the enclosing block: written one level out. */
    private val CONTINUATIONS = setOf("else", "elseif", "catch", "finally")

    /** Keywords that close the enclosing block: also written one level out. */
    private val CLOSERS = setOf("end", "until")

    /**
     * Every keyword that sits one level out from the body above it.
     *
     * `case` is in here because a `match` arm with a block body is closed by the
     * next `case`, not by an `end`. Typing any of these as the whole of a line
     * is what triggers the editor's auto-dedent.
     */
    val DEDENT_KEYWORDS: Set<String> = CLOSERS + CONTINUATIONS + "case"

    private val OPEN_BRACKETS = setOf("(", "[", "{")
    private val CLOSE_BRACKETS = setOf(")", "]", "}")

    /**
     * Tokens after which an `fn` starts a *type* rather than a definition.
     *
     * `fn(T) -> U` written as a parameter's type, a local's annotation or a
     * return type has no body and no `end`. Treating its `fn` as a block
     * opener left a frame on the stack that nothing ever closed, and the
     * damage compounded: with a stray block on top, the `)` closing the
     * enclosing parameter list no longer matched a `BRACKET` frame, so that
     * stayed open too. Every later line in the file was then indented by the
     * leftovers — a file with two such signatures put new lines two blocks
     * and two continuations deep.
     *
     * Only these contexts qualify, and each admits nothing but a type:
     * `:` ascribes one, `->` introduces a return type, `<` opens a generic
     * argument list, `as` casts to one and `is` tests against one. (The
     * right-hand side of a `type Name = …` declaration is a type as well, but
     * nothing about the token before a `fn` there says so: the scan tracks
     * that line by line.) Notably absent are `,` and `(` —
     * an anonymous function passed as an argument (`map(xs, fn(x) … end)`)
     * follows those, and it really is a block.
     */
    private val TYPE_POSITION = setOf(":", "->", "<", "as", "is")

    /**
     * The indent the line spanning `[lineStart, lineEnd)` of [text] should have.
     *
     * The line's own first token matters: `end`, `else` and friends sit one
     * level out from the body they close, so the caller gets the right answer
     * for a line that is already (partly) typed as well as for an empty one.
     */
    fun indentForLine(text: CharSequence, lineStart: Int, lineEnd: Int): SauleIndent {
        val all = tokens(text, lineEnd)
        val (stack, firstOnLine, previousStart) = walk(text, all, lineStart, null)

        // A line with nothing on it yet, which is every line Enter has just
        // made. No token of its own came by to say that the line before it
        // had ended, so say it here: `f({` and Enter is one level in, as it
        // is once a word is typed there, and not one level for each bracket.
        if (firstOnLine == null &&
            (previousStart until minOf(lineStart, text.length)).any { text[it] == '\n' }
        ) {
            settleBrackets(stack)
        }

        val brackets = stack.count { it == Frame.BRACKET || it == Frame.SETTLED_BRACKET }
        val blocks = stack.count {
            it == Frame.BLOCK || it == Frame.INTERFACE || it == Frame.CASE
        }
        val top = stack.lastOrNull()

        var blockDedent = 0
        var bracketDedent = 0
        when {
            firstOnLine == null -> Unit
            firstOnLine in CLOSERS -> blockDedent = 1 + openCaseFrames(stack)
            firstOnLine in CONTINUATIONS -> blockDedent = 1
            // A `case` only steps out when a previous arm is still open;
            // the first arm of a `match` already sits at the body level.
            firstOnLine == "case" -> if (top == Frame.CASE) blockDedent = 1
            firstOnLine in CLOSE_BRACKETS ->
                if (top == Frame.BRACKET || top == Frame.SETTLED_BRACKET) bracketDedent = 1
        }

        return SauleIndent(
            (blocks - blockDedent).coerceAtLeast(0),
            (brackets - bracketDedent).coerceAtLeast(0),
        )
    }

    /** Where [walk] stopped: the frames open, the word it stopped at, and where the last word read began. */
    private data class Walked(val stack: ArrayList<Frame>, val firstOnLine: String?, val previousStart: Int)

    /**
     * Read [all] up to the first word at or after [lineStart], keeping the
     * frames open. [onLineStart] is told of each word that begins a line
     * before it is read, with the frames open there.
     */
    private fun walk(
        text: CharSequence,
        all: List<Word>,
        lineStart: Int,
        onLineStart: ((Int, List<Frame>) -> Unit)?,
    ): Walked {
        val stack = ArrayList<Frame>()
        var firstOnLine: String? = null
        var previous: String? = null
        var beforePrevious: String? = null
        var previousStart = 0
        // Inside `type Name = …`, where every `fn` is a type and opens
        // nothing. An alias is one line and begins it — `type`, or
        // `export type` — so this lasts until the next line break.
        var inAlias = false
        // One entry per bracket still open, true where it is the parameter
        // list of a function *type*. Everything inside such a list is a type
        // as well, so a `fn` there opens nothing either:
        // `open: fn(string, fn(string) -> nil)`.
        val typeLists = ArrayList<Boolean>()
        var lastFnWasType = false
        for (index in all.indices) {
            val (word, start) = all[index]
            val newLine = (previousStart until start).any { text[it] == '\n' }
            if (newLine) settleBrackets(stack)
            if (start >= lineStart) {
                firstOnLine = word
                break
            }
            if (newLine || previous == null) onLineStart?.invoke(start, stack)
            if (newLine || previous == null) inAlias = false
            if (word == "type" && (newLine || previous == null || previous == "export")) {
                inAlias = true
            }
            val inTypeList = typeLists.lastOrNull() == true
            val depth = stack.size
            val typeOnly = inAlias || inTypeList ||
                (word == "fn" && previous == ":" && listClosesOnLine(text, all, index))
            apply(word, previous, beforePrevious, stack, newLine, typeOnly)
            when {
                // A `fn` that opened nothing was read as a type.
                word == "fn" -> lastFnWasType = stack.size == depth
                word in OPEN_BRACKETS ->
                    typeLists.add(inTypeList || (previous == "fn" && lastFnWasType))
                word in CLOSE_BRACKETS -> if (typeLists.isNotEmpty()) typeLists.removeLast()
            }
            beforePrevious = previous
            previous = word
            previousStart = start
        }
        return Walked(stack, firstOnLine, previousStart)
    }

    /**
     * How deep each line of [text] is, by the offset of its first word: the
     * blocks around it, and the brackets still open around it.
     *
     * One pass over the file, where [indentForLine] asks about one line; the
     * test finder ([com.saule.lang.test.SauleTests]) uses it to tell which
     * `describe` a test is in.
     */
    fun lineDepths(text: CharSequence): Map<Int, SauleIndent> {
        val out = LinkedHashMap<Int, SauleIndent>()
        walk(text, tokens(text, text.length), Int.MAX_VALUE) { start, stack ->
            out[start] = SauleIndent(
                stack.count { it == Frame.BLOCK || it == Frame.INTERFACE || it == Frame.CASE },
                stack.count { isBracket(it) },
            )
        }
        return out
    }

    /** A token that matters to the block structure: its text and where it starts. */
    private data class Word(val word: String, val start: Int)

    /**
     * The significant tokens of [text] that start before [limit], in order.
     *
     * A word written straight after a `.` or a `?.` is a member's name,
     * whatever it spells: `String.match(s, p)` calls a function and opens no
     * `match`, and `range.end` closes nothing. The parser reads it the same
     * way (`Parser::member_name`), and only when nothing stands between the
     * dot and the word. Such a word is handed on with its dot, so that it is
     * no keyword to anything that asks.
     */
    private fun tokens(text: CharSequence, limit: Int): List<Word> {
        val out = ArrayList<Word>()
        val lexer = SauleLexer()
        lexer.start(text, 0, text.length, 0)
        var dotEnd = -1
        while (true) {
            val type: IElementType = lexer.tokenType ?: break
            val start = lexer.tokenStart
            if (start >= limit) break
            val word = text.subSequence(start, lexer.tokenEnd).toString()
            if (isSignificant(type)) {
                val member = dotEnd == start && (word[0] == '_' || word[0].isLetter())
                out.add(Word(if (member) ".$word" else word, start))
            }
            dotEnd = if (word == "." || word == "?.") lexer.tokenEnd else -1
            lexer.advance()
        }
        return out
    }

    /** Whitespace and comments carry no block structure. */
    private fun isSignificant(type: IElementType): Boolean =
        type != TokenType.WHITE_SPACE && type != T.LINE_COMMENT && type != T.BLOCK_COMMENT

    /**
     * Whether the bracket around the `fn` at [index] closes on the `fn`'s own
     * line, with no `end` before it does.
     *
     * `name: fn(…)` inside brackets is written two ways. As an argument or a
     * table entry it is a function with a body, `onTap: fn() … end`, and the
     * body's `end` comes before the bracket closes, on that line or a later
     * one. As a parameter of an arrow function it is a type and has no body:
     * `(done: fn(string) -> nil) => nil`. Nothing before the `fn` tells the
     * two apart, so this reads on to the end of the line.
     */
    private fun listClosesOnLine(text: CharSequence, all: List<Word>, index: Int): Boolean {
        var depth = 0
        for (i in index + 1 until all.size) {
            if ((all[i - 1].start until all[i].start).any { text[it] == '\n' }) return false
            val word = all[i].word
            when {
                word == "end" -> return false
                word in OPEN_BRACKETS -> depth++
                word in CLOSE_BRACKETS -> {
                    if (depth == 0) return true
                    depth--
                }
            }
        }
        return false
    }

    private fun apply(
        word: String,
        previous: String?,
        beforePrevious: String?,
        stack: ArrayList<Frame>,
        newLine: Boolean,
        inAlias: Boolean,
    ) {
        if (previous == "then" && !newLine && stack.lastOrNull() == Frame.CASE) {
            stack[stack.lastIndex] = Frame.INLINE_CASE
        }
        when {
            word == "interface" -> stack.add(Frame.INTERFACE)
            // Also covers lambdas — `fn(x) … end` is a block like any other.
            // A `fn` in type position (`f: fn(T) -> U`) opens nothing: it is
            // a type, it has no body, and no `end` will ever come for it.
            word == "fn" -> {
                // `name: fn(x) … end` in a call or a table is a value, not an
                // annotation. Only a parameter list says `name: fn(T) -> U`.
                val below = stack.getOrNull(stack.lastIndex - 1)
                val namedValue = previous == ":" && isBracket(stack.lastOrNull()) &&
                    below != Frame.FN_HEADER && below != Frame.INTERFACE
                // `(fn() -> T)?` after a `:` is a type in brackets.
                val bracketedType = previous == "(" && beforePrevious in TYPE_POSITION
                // `v is not fn() -> nil`: the `not` belongs to the `is`.
                val negatedTest = previous == "not" && beforePrevious == "is"
                if (stack.lastOrNull() != Frame.INTERFACE && !bracketedType &&
                    !inAlias && !negatedTest &&
                    (namedValue || previous !in TYPE_POSITION)
                ) {
                    pushBlock(stack, Frame.FN_HEADER)
                }
            }
            word == "if" -> pushBlock(stack, Frame.IF_HEADER)
            // The block it continues is a header again until this `then`.
            word == "elseif" ->
                if (stack.lastOrNull() == Frame.BLOCK) stack[stack.lastIndex] = Frame.IF_HEADER
            word == "then" ->
                if (stack.lastOrNull() == Frame.IF_HEADER) stack[stack.lastIndex] = Frame.BLOCK
            word in BLOCK_OPENERS -> pushBlock(stack, Frame.BLOCK)
            word in LOOP_OPENERS -> pushBlock(stack, Frame.LOOP_HEADER)
            // Closing a loop header costs nothing — `for`/`while` opened the
            // block already — but a `do` anywhere else is a trailing block,
            // and that one is its own level.
            word == "do" ->
                if (stack.lastOrNull() == Frame.LOOP_HEADER) {
                    stack[stack.lastIndex] = Frame.BLOCK
                } else {
                    pushBlock(stack, Frame.BLOCK)
                }
            word in CLOSERS -> closeBlock(stack)
            word == "case" -> {
                if (stack.lastOrNull() == Frame.CASE || stack.lastOrNull() == Frame.INLINE_CASE) {
                    stack.removeAt(stack.lastIndex)
                }
                stack.add(Frame.CASE)
            }
            word in OPEN_BRACKETS -> {
                // `Dropdown(items) do (index: integer)`: a trailing block
                // that takes parameters. Like a `fn`, its body starts once
                // the list has closed.
                if (word == "(" && previous == "do" && stack.lastOrNull() == Frame.BLOCK) {
                    stack[stack.lastIndex] = Frame.FN_HEADER
                }
                stack.add(Frame.BRACKET)
            }
            word in CLOSE_BRACKETS -> if (isBracket(stack.lastOrNull())) {
                stack.removeAt(stack.lastIndex)
                if (stack.lastOrNull() == Frame.FN_HEADER) stack[stack.lastIndex] = Frame.BLOCK
            }
        }
    }

    /**
     * Pop one real block. Any `case` arms — and any brackets left open by
     * half-typed code — are discarded with it, mirroring how `end` closes a
     * `match` and all of its arms at once.
     */
    private fun closeBlock(stack: ArrayList<Frame>) {
        while (stack.isNotEmpty() &&
            stack.last() != Frame.BLOCK &&
            stack.last() != Frame.FN_HEADER &&
            stack.last() != Frame.LOOP_HEADER &&
            stack.last() != Frame.IF_HEADER &&
            stack.last() != Frame.INTERFACE
        ) {
            stack.removeLast()
        }
        if (stack.isNotEmpty()) stack.removeLast()
    }

    /** `match` arms open above the block that `end` is about to close. */
    private fun openCaseFrames(stack: ArrayList<Frame>): Int {
        var n = 0
        for (i in stack.indices.reversed()) {
            when (stack[i]) {
                Frame.CASE -> n++
                // Half-typed code or a one-line arm; not a level of its own here.
                Frame.BRACKET, Frame.SETTLED_BRACKET, Frame.HUGGED_BRACKET, Frame.INLINE_CASE -> Unit
                else -> return n
            }
        }
        return n
    }
}
