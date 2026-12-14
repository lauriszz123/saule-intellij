package com.saule.lang.test

import com.intellij.execution.Location
import com.intellij.execution.PsiLocation
import com.intellij.execution.testframework.sm.runner.SMTestLocator
import com.intellij.openapi.project.Project
import com.intellij.openapi.vfs.LocalFileSystem
import com.intellij.psi.PsiManager
import com.intellij.psi.search.GlobalSearchScope

/**
 * A test's place: `saule://FILE` for a file, `saule://FILE::NAME` for a test
 * or group by its full name. The test tree jumps there, and the gutter reads
 * the last result kept under it.
 */
object SauleTestLocator : SMTestLocator {

    const val PROTOCOL = "saule"

    fun url(file: String, name: String): String =
        if (name.isEmpty()) "$PROTOCOL://$file" else "$PROTOCOL://$file::$name"

    override fun getLocation(
        protocol: String,
        path: String,
        project: Project,
        scope: GlobalSearchScope,
    ): List<Location<*>> {
        if (protocol != PROTOCOL) return emptyList()
        val file = path.substringBefore("::")
        val name = path.substringAfter("::", "")
        val virtual = LocalFileSystem.getInstance().findFileByPath(file) ?: return emptyList()
        val psi = PsiManager.getInstance(project).findFile(virtual) ?: return emptyList()
        if (name.isEmpty()) return listOf(PsiLocation(psi))
        val item = SauleTests.find(psi.text).firstOrNull { it.name == name } ?: return listOf(PsiLocation(psi))
        val element = psi.findElementAt(item.offset) ?: psi
        return listOf(PsiLocation(element))
    }
}
