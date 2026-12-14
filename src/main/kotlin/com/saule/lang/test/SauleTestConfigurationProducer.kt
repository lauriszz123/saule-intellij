package com.saule.lang.test

import com.intellij.execution.actions.ConfigurationContext
import com.intellij.execution.actions.ConfigurationFromContext
import com.intellij.execution.actions.LazyRunConfigurationProducer
import com.intellij.execution.configurations.ConfigurationFactory
import com.intellij.openapi.util.Ref
import com.intellij.psi.PsiDirectory
import com.intellij.psi.PsiElement
import com.intellij.psi.PsiFile
import com.intellij.psi.util.CachedValueProvider
import com.intellij.psi.util.CachedValuesManager
import com.saule.lang.SauleFileType
import com.saule.lang.run.SauleRunConfiguration

/**
 * Run a test, a group, a file's tests or a folder's from where the caret or
 * the selection is: the ▶ beside a test, the editor's context menu, and the
 * project view's.
 *
 * In a file with tests this takes the place of running the file as a
 * program.
 */
class SauleTestConfigurationProducer : LazyRunConfigurationProducer<SauleTestConfiguration>() {

    override fun getConfigurationFactory(): ConfigurationFactory =
        SauleTestConfigurationType.getInstance().factory

    /** What the context runs: a target path and a test's full name ("" for all of it). */
    private data class Wanted(val target: String, val name: String)

    private fun wanted(context: ConfigurationContext): Wanted? {
        val location = context.psiLocation ?: return null
        if (location is PsiDirectory) {
            val dir = location.virtualFile
            val isTests = dir.name == "tests" || dir.findChild("saule.config") != null
            return if (isTests) Wanted(dir.path, "") else null
        }
        val file = location.containingFile ?: return null
        val virtual = file.virtualFile ?: return null
        if (virtual.fileType != SauleFileType) return null
        val items = itemsOf(file)
        if (items.isEmpty()) return null
        if (location is PsiFile) return Wanted(virtual.path, "")
        val item = SauleTests.at(items, location.textRange.startOffset)
        return Wanted(virtual.path, item?.name ?: "")
    }

    override fun setupConfigurationFromContext(
        configuration: SauleTestConfiguration,
        context: ConfigurationContext,
        sourceElement: Ref<PsiElement>,
    ): Boolean {
        val (target, name) = wanted(context) ?: return false
        configuration.target = target
        configuration.testName = name
        configuration.workingDirectory = SauleTestRunState.projectOf(target).orEmpty()
        configuration.name = configuration.suggestedName()
        return true
    }

    override fun isConfigurationFromContext(
        configuration: SauleTestConfiguration,
        context: ConfigurationContext,
    ): Boolean {
        val (target, name) = wanted(context) ?: return false
        return configuration.target == target && configuration.testName == name
    }

    override fun shouldReplace(self: ConfigurationFromContext, other: ConfigurationFromContext): Boolean =
        other.configuration is SauleRunConfiguration

    override fun isPreferredConfiguration(self: ConfigurationFromContext, other: ConfigurationFromContext): Boolean =
        other.configuration is SauleRunConfiguration

    companion object {
        /** The tests in [file], found again only when it changes. */
        fun itemsOf(file: PsiFile): List<SauleTests.Item> =
            CachedValuesManager.getCachedValue(file) {
                CachedValueProvider.Result.create(SauleTests.find(file.viewProvider.contents), file)
            }
    }
}
