package com.saule.lang.test

import com.intellij.execution.lineMarker.ExecutorAction
import com.intellij.execution.lineMarker.RunLineMarkerContributor
import com.intellij.icons.AllIcons
import com.intellij.psi.PsiElement
import com.saule.lang.lexer.SauleTokenTypes as T

/**
 * A ▶ in the gutter beside each test and group, showing how it went last
 * time it ran. Its menu runs that test or group alone.
 */
class SauleTestLineMarker : RunLineMarkerContributor() {

    override fun getInfo(element: PsiElement): Info? {
        if (element.firstChild != null) return null
        val type = element.node?.elementType
        if (type != T.FUNCTION_CALL && type != T.KW_DECL) return null
        val word = element.text
        if (word != "test" && word != "describe" && word != "fn") return null
        val file = element.containingFile ?: return null
        val start = element.textRange.startOffset
        val item = SauleTestConfigurationProducer.itemsOf(file).firstOrNull { it.offset == start } ?: return null
        val path = file.virtualFile?.path ?: return null
        val isGroup = item.kind == SauleTests.Kind.GROUP
        val icon = getTestStateIcon(SauleTestLocator.url(path, item.name), element.project, isGroup)
            ?: if (isGroup) AllIcons.RunConfigurations.TestState.Run_run else AllIcons.RunConfigurations.TestState.Run
        return Info(icon, { "Run ${item.name}" }, *ExecutorAction.getActions(0))
    }
}
