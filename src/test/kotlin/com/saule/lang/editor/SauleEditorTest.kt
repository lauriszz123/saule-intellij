package com.saule.lang.editor

import com.intellij.codeInsight.highlighting.BraceMatchingUtil
import com.intellij.lang.LanguageCommenters
import com.intellij.lang.LanguageParserDefinitions
import com.intellij.openapi.actionSystem.IdeActions
import com.intellij.openapi.fileTypes.FileTypeManager
import com.intellij.openapi.fileTypes.SyntaxHighlighterFactory
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import com.saule.lang.SauleCommenter
import com.saule.lang.SauleFile
import com.saule.lang.SauleFileType
import com.saule.lang.SauleLanguage
import com.saule.lang.SauleParserDefinition
import com.saule.lang.highlight.SauleSyntaxHighlighter

/**
 * The plugin in an editor: a headless IDE with the plugin loaded from its
 * `plugin.xml`, a `.sau` file open, and keys pressed.
 *
 * The indent model, the lexer and the toolchain search have tests of their
 * own that need no IDE. These are for what only shows once the pieces are
 * registered: that Enter asks the model, that `end` steps out as it is
 * typed, that Ctrl+/ knows what a comment is.
 */
class SauleEditorTest : BasePlatformTestCase() {

    private fun open(text: String) {
        myFixture.configureByText("main.sau", text)
    }

    private val text: String get() = myFixture.editor.document.text

    // ── what a .sau file is ──────────────────────────────────────────────────

    fun `test a sau file is a Saule file`() {
        open("class Main\nend\n")
        assertEquals(SauleFileType, myFixture.file.virtualFile.fileType)
        assertEquals(SauleLanguage, myFixture.file.language)
        assertTrue(myFixture.file is SauleFile)
        assertEquals(SauleFileType, FileTypeManager.getInstance().getFileTypeByExtension("sau"))
    }

    fun `test the language's parts are the registered ones`() {
        open("")
        assertTrue(LanguageParserDefinitions.INSTANCE.forLanguage(SauleLanguage) is SauleParserDefinition)
        assertTrue(LanguageCommenters.INSTANCE.forLanguage(SauleLanguage) is SauleCommenter)
        val highlighter = SyntaxHighlighterFactory.getSyntaxHighlighter(
            SauleLanguage, project, myFixture.file.virtualFile,
        )
        assertTrue(highlighter is SauleSyntaxHighlighter)
    }

    fun `test the file's text is all in its tree`() {
        // The tree is flat, but it has to hold every character: anything
        // that walks it (the commenter, brace matching) reads the file there.
        val source = javaClass.getResource("/tokens.sau")!!.readText().replace("\r\n", "\n")
        open(source)
        assertEquals(source, myFixture.file.text)
        assertEquals(source.length, myFixture.file.textLength)
    }

    // ── indentation while typing ─────────────────────────────────────────────

    fun `test typing a program indents it line by line`() {
        open("")
        // No indentation is typed here: every level is the editor's doing.
        val typed = listOf(
            "class Counter",
            "local count: integer = 0",
            "",
            "fn bump(by: integer) -> integer",
            "if by > 0 then",
            "self.count += by",
            "elseif by < 0 then",
            "self.count -= 1",
            "else",
            "return 0",
            "end",
            "for i = 1, by do",
            "println(i)",
            "end",
            "local label = match by",
            "case 1 then 1",
            "case n then",
            "println(n)",
            "n",
            "end",
            "local found = String.match(label, pattern)",
            "try",
            "throw Error(label)",
            "catch e: Error",
            "println(e.message)",
            "finally",
            "println(found)",
            "end",
            "return self.count",
            "end",
            "end",
        )
        for (line in typed) {
            myFixture.type(line)
            myFixture.type("\n")
        }
        assertEquals(
            listOf(
                "class Counter",
                "  local count: integer = 0",
                "",
                "  fn bump(by: integer) -> integer",
                "    if by > 0 then",
                "      self.count += by",
                "    elseif by < 0 then",
                "      self.count -= 1",
                "    else",
                "      return 0",
                "    end",
                "    for i = 1, by do",
                "      println(i)",
                "    end",
                "    local label = match by",
                "      case 1 then 1",
                "      case n then",
                "        println(n)",
                "        n",
                "    end",
                "    local found = String.match(label, pattern)",
                "    try",
                "      throw Error(label)",
                "    catch e: Error",
                "      println(e.message)",
                "    finally",
                "      println(found)",
                "    end",
                "    return self.count",
                "  end",
                "end",
                "",
            ).joinToString("\n"),
            // Trailing spaces on the blank line are the editor's, until a save.
            text.lines().joinToString("\n") { it.trimEnd() },
        )
    }

    fun `test Enter inside a call's brackets steps in once, and the closer steps back`() {
        open("local total = sum(<caret>)")
        myFixture.type("\n")
        myFixture.type("1,")
        myFixture.type("\n")
        myFixture.type("2")
        assertEquals("local total = sum(\n  1,\n  2\n)", text)
    }

    fun `test Enter in a table inside a call steps in once for both brackets`() {
        open("HStack(children: {<caret>})")
        myFixture.type("\n")
        myFixture.type("a")
        assertEquals("HStack(children: {\n  a\n})", text)
    }

    fun `test Enter between any pair of brackets puts the closer on its own line`() {
        for ((opener, closer) in listOf("(" to ")", "{" to "}", "[" to "]")) {
            open("fn f()\n  local t = $opener<caret>$closer\nend\n")
            myFixture.type("\n")
            myFixture.type("1")
            assertEquals(
                "fn f()\n  local t = $opener\n    1\n  $closer\nend\n",
                text,
            )
        }
    }

    fun `test Enter after the last entry of a list keeps the list's level`() {
        open("local xs = [\n  1,<caret>\n]\n")
        myFixture.type("\n")
        myFixture.type("2")
        assertEquals("local xs = [\n  1,\n  2\n]\n", text)
    }

    fun `test Enter with the caret before a closer steps the closer back out`() {
        open("call(\n  a<caret>)\n")
        myFixture.type("\n")
        assertEquals("call(\n  a\n)\n", text)
    }

    fun `test a word that only starts like end puts the indent back`() {
        open("")
        myFixture.type("fn f()\nend")
        assertEquals("fn f()\nend", text)
        myFixture.type("less = 1")
        assertEquals("fn f()\n  endless = 1", text)
    }

    fun `test a keyword in the middle of a line moves nothing`() {
        open("fn f()\n  local x = <caret>\nend\n")
        myFixture.type("end")
        assertEquals("fn f()\n  local x = end\nend\n", text)
    }

    fun `test Enter after a fn type opens no block`() {
        open("class Button\n  onTap: fn() -> nil<caret>\nend\n")
        myFixture.type("\n")
        myFixture.type("label: string")
        assertEquals("class Button\n  onTap: fn() -> nil\n  label: string\nend\n", text)
    }

    fun `test Enter in the middle of a block keeps the block's level`() {
        open("fn f()\n  one()<caret>\n  three()\nend\n")
        myFixture.type("\n")
        myFixture.type("two()")
        assertEquals("fn f()\n  one()\n  two()\n  three()\nend\n", text)
    }

    // ── comments and brackets ────────────────────────────────────────────────

    fun `test toggling a line comment uses two dashes and takes them off again`() {
        open("local a = 1\nlocal <caret>b = 2\n")
        myFixture.performEditorAction(IdeActions.ACTION_COMMENT_LINE)
        val commented = text.lines()[1]
        assertTrue(commented, commented.trimStart().startsWith("--"))
        assertEquals("local a = 1", text.lines()[0])

        myFixture.editor.caretModel.moveToOffset(text.indexOf("b = 2"))
        myFixture.performEditorAction(IdeActions.ACTION_COMMENT_LINE)
        assertEquals("local a = 1\nlocal b = 2\n", text)
    }

    fun `test a block comment wraps the selection in Saule's marks`() {
        open("local <selection>b</selection> = 2\n")
        myFixture.performEditorAction(IdeActions.ACTION_COMMENT_BLOCK)
        assertTrue(text, Regex("""local --\[\[ ?b ?]] = 2\n""").matches(text))
    }

    fun `test each kind of bracket finds its partner`() {
        open("call(table[1], {a: (2)})")
        val source = text
        fun partnerOf(open: Int): Int {
            myFixture.editor.caretModel.moveToOffset(open)
            return BraceMatchingUtil.getMatchedBraceOffset(myFixture.editor, true, myFixture.file)
        }
        assertEquals(source.lastIndexOf(')'), partnerOf(source.indexOf('(')))
        assertEquals(source.indexOf(']'), partnerOf(source.indexOf('[')))
        assertEquals(source.indexOf('}'), partnerOf(source.indexOf('{')))
        assertEquals(source.indexOf(")}"), partnerOf(source.indexOf("(2")))
    }

    fun `test a bracket in a string or a comment is no bracket`() {
        open("call(\")\", 1) -- )\n")
        myFixture.editor.caretModel.moveToOffset(text.indexOf('('))
        val partner = BraceMatchingUtil.getMatchedBraceOffset(myFixture.editor, true, myFixture.file)
        assertEquals(text.indexOf(") --"), partner)
    }

    fun `test typing an opening bracket writes its closer`() {
        open("")
        myFixture.type("f(")
        assertEquals("f()", text)
        myFixture.type("x)")
        assertEquals("the typed closer goes over the written one", "f(x)", text)
    }
}
