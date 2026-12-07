package com.saule.lang.editor

import com.intellij.codeInsight.editorActions.enter.EnterHandlerDelegate
import com.intellij.codeInsight.editorActions.enter.EnterHandlerDelegateAdapter
import com.intellij.openapi.actionSystem.DataContext
import com.intellij.openapi.editor.Editor
import com.intellij.openapi.editor.actionSystem.EditorActionHandler
import com.intellij.openapi.util.Ref
import com.intellij.psi.PsiFile
import com.saule.lang.SauleLanguage
import com.saule.lang.format.SauleReindent

/**
 * Indents the line Enter just created.
 *
 * [com.saule.lang.format.SauleLineIndentProvider] already answers the same
 * question on the way in, but only on the platform's fast path — which is
 * skipped when another delegate (unmatched-bracket completion, Enter inside a
 * comment) rewrites the document first. Running again afterwards costs nothing
 * when the indent is already right, and is what makes the result reliable.
 *
 * It also splits a pair of square brackets. Enter between `(` and `)` or
 * between `{` and `}` puts the closer on a line of its own, which is the
 * platform's doing, and the platform stops there: between `[` and `]` the
 * closer stayed on the caret's line, and what was typed next ran into it.
 */
class SauleEnterHandler : EnterHandlerDelegateAdapter() {

    override fun preprocessEnter(
        file: PsiFile,
        editor: Editor,
        caretOffset: Ref<Int>,
        caretAdvance: Ref<Int>,
        dataContext: DataContext,
        originalHandler: EditorActionHandler?,
    ): EnterHandlerDelegate.Result {
        if (!file.language.isKindOf(SauleLanguage)) return EnterHandlerDelegate.Result.Continue

        val document = editor.document
        val text = document.charsSequence
        val offset = caretOffset.get()
        if (offset in 1 until text.length && text[offset - 1] == '[' && text[offset] == ']') {
            // The closer's own line break. The caret stays in front of it, so
            // the Enter being handled lands between the two brackets.
            document.insertString(offset, "\n")
        }
        return EnterHandlerDelegate.Result.Continue
    }

    override fun postProcessEnter(
        file: PsiFile,
        editor: Editor,
        dataContext: DataContext,
    ): EnterHandlerDelegate.Result {
        if (!file.language.isKindOf(SauleLanguage)) return EnterHandlerDelegate.Result.Continue

        val document = editor.document
        val caret = editor.caretModel.offset
        if (caret > document.textLength) return EnterHandlerDelegate.Result.Continue

        // Only touch a caret still sitting in the fresh line's leading
        // whitespace. Anything else means a delegate has moved on to real text
        // and re-indenting would fight it.
        val lineStart = document.getLineStartOffset(document.getLineNumber(caret))
        val beforeCaret = document.charsSequence.subSequence(lineStart, caret)
        if (beforeCaret.any { !it.isWhitespace() }) return EnterHandlerDelegate.Result.Continue

        var changed = SauleReindent.line(file.project, editor, caret)

        // A closing bracket left on the line below belongs under the line
        // that opened it, wherever the split put it.
        val below = document.getLineNumber(editor.caretModel.offset) + 1
        if (below < document.lineCount) {
            val start = document.getLineStartOffset(below)
            val end = document.getLineEndOffset(below)
            val text = document.charsSequence
            var first = start
            while (first < end && (text[first] == ' ' || text[first] == '\t')) first++
            if (first < end && text[first] in CLOSING_BRACKETS) {
                changed = SauleReindent.line(file.project, editor, start) || changed
            }
        }
        return if (changed) EnterHandlerDelegate.Result.Stop else EnterHandlerDelegate.Result.Continue
    }

    private companion object {
        const val CLOSING_BRACKETS = ")]}"
    }
}
