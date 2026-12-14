package com.saule.lang.test

import com.google.gson.JsonParser
import com.intellij.execution.ProgramRunnerUtil
import com.intellij.execution.RunManager
import com.intellij.execution.executors.DefaultRunExecutor
import com.intellij.openapi.actionSystem.AnActionEvent
import com.intellij.openapi.project.Project
import com.redhat.devtools.lsp4ij.commands.LSPCommand
import com.redhat.devtools.lsp4ij.commands.LSPCommandAction
import java.net.URI
import java.nio.file.Paths

/**
 * The commands behind the ▶ lenses `saule-lsp` puts over tests
 * (`crates/saule-lsp/src/server/lens.rs`). The server does not run them
 * itself, so LSP4IJ hands them to the action of the same id.
 */
object SauleTestCommands {

    /** Run the test or group [name] of [file] ("" for the whole file) as a temporary configuration. */
    fun run(project: Project, file: String, name: String) {
        val manager = RunManager.getInstance(project)
        val settings = manager.createConfiguration("", SauleTestConfigurationType.getInstance().factory)
        val config = settings.configuration as SauleTestConfiguration
        config.target = file
        config.testName = name
        config.workingDirectory = SauleTestRunState.projectOf(file).orEmpty()
        settings.name = config.suggestedName()
        settings.isTemporary = true
        manager.setTemporaryConfiguration(settings)
        ProgramRunnerUtil.executeConfiguration(settings, DefaultRunExecutor.getRunExecutorInstance())
    }

    /** The argument at [index] as text: a JSON string's value, or null. */
    fun argument(command: LSPCommand, index: Int): String? {
        val value = command.getArgumentAt(index) ?: return null
        return try {
            val json = JsonParser.parseString(value.toString())
            if (json.isJsonPrimitive) json.asString else null
        } catch (_: Exception) {
            value.toString()
        }
    }

    /** A `file://` URI's path. */
    fun pathOf(uri: String): String =
        try {
            Paths.get(URI(uri)).toString()
        } catch (_: Exception) {
            uri.removePrefix("file://")
        }
}

/** `saule.runTest`: the lens over a test or a group. */
class SauleRunTestAction : LSPCommandAction() {
    override fun commandPerformed(command: LSPCommand, e: AnActionEvent) {
        val project = e.project ?: return
        val uri = SauleTestCommands.argument(command, 0) ?: return
        val name = SauleTestCommands.argument(command, 1) ?: return
        SauleTestCommands.run(project, SauleTestCommands.pathOf(uri), name)
    }
}

/** `saule.runTestFile`: the lens over a file's first test. */
class SauleRunTestFileAction : LSPCommandAction() {
    override fun commandPerformed(command: LSPCommand, e: AnActionEvent) {
        val project = e.project ?: return
        val uri = SauleTestCommands.argument(command, 0) ?: return
        SauleTestCommands.run(project, SauleTestCommands.pathOf(uri), "")
    }
}
