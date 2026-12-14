package com.saule.lang.test

import com.intellij.execution.Executor
import com.intellij.execution.configurations.ConfigurationFactory
import com.intellij.execution.configurations.ConfigurationTypeBase
import com.intellij.execution.configurations.ConfigurationTypeUtil
import com.intellij.execution.configurations.LocatableConfigurationBase
import com.intellij.execution.configurations.RunConfiguration
import com.intellij.execution.configurations.RuntimeConfigurationError
import com.intellij.execution.runners.ExecutionEnvironment
import com.intellij.icons.AllIcons
import com.intellij.openapi.project.Project
import com.intellij.openapi.util.JDOMExternalizerUtil
import com.intellij.openapi.util.io.FileUtil
import org.jdom.Element
import java.io.File

/** The "Saule Test" entry in Run/Debug Configurations ▸ Add New Configuration. */
class SauleTestConfigurationType : ConfigurationTypeBase(
    ID,
    "Saule Test",
    "Run Saule tests with saule test",
    AllIcons.RunConfigurations.TestState.Run,
) {
    init {
        addFactory(SauleTestConfigurationFactory(this))
    }

    val factory: ConfigurationFactory
        get() = configurationFactories.first()

    companion object {
        const val ID = "SauleTestConfiguration"

        fun getInstance(): SauleTestConfigurationType =
            ConfigurationTypeUtil.findConfigurationType(SauleTestConfigurationType::class.java)
    }
}

class SauleTestConfigurationFactory(type: SauleTestConfigurationType) : ConfigurationFactory(type) {
    override fun getId(): String = "SauleTest"

    override fun createTemplateConfiguration(project: Project): RunConfiguration =
        SauleTestConfiguration(project, this, "Saule Test")
}

/**
 * `saule test [target] --json [--filter NAME --exact]`, its results shown as
 * a tree in the Run tool window.
 */
class SauleTestConfiguration(
    project: Project,
    factory: ConfigurationFactory,
    name: String,
) : LocatableConfigurationBase<Any>(project, factory, name) {

    /** A `.sau` file or a folder. Empty: the project's tests, from [workingDirectory]. */
    var target: String = ""

    /** The full name of one test or group (`Cart › adds`). Empty: every test in [target]. */
    var testName: String = ""

    /** Take each picture snapshot as drawn now (`--update-snapshots`). */
    var updateSnapshots: Boolean = false

    /** Directory to launch from. Empty: the project that holds [target]. */
    var workingDirectory: String = ""

    /** Optional explicit path to the `saule` executable (else auto-discovered). */
    var exePath: String = ""

    override fun getConfigurationEditor() = SauleTestSettingsEditor(project)

    override fun getState(executor: Executor, environment: ExecutionEnvironment) =
        SauleTestRunState(this, environment)

    override fun checkConfiguration() {
        if (target.isNotBlank() && !File(target).exists()) {
            throw RuntimeConfigurationError("No such file or folder: $target")
        }
        if (workingDirectory.isNotBlank() && !File(workingDirectory).isDirectory) {
            throw RuntimeConfigurationError("Working directory does not exist: $workingDirectory")
        }
        if (exePath.isNotBlank() && !File(exePath).isFile) {
            throw RuntimeConfigurationError("Saule executable does not exist: $exePath")
        }
    }

    override fun suggestedName(): String {
        if (testName.isNotBlank()) return testName.substringAfterLast(SauleTests.SEPARATOR)
        if (target.isNotBlank()) return File(target).name
        return "Saule tests"
    }

    override fun writeExternal(element: Element) {
        super.writeExternal(element)
        JDOMExternalizerUtil.writeField(element, TARGET, FileUtil.toSystemIndependentName(target))
        JDOMExternalizerUtil.writeField(element, NAME, testName)
        JDOMExternalizerUtil.writeField(element, SNAPSHOTS, updateSnapshots.toString())
        JDOMExternalizerUtil.writeField(element, WORKDIR, FileUtil.toSystemIndependentName(workingDirectory))
        JDOMExternalizerUtil.writeField(element, EXE, FileUtil.toSystemIndependentName(exePath))
    }

    override fun readExternal(element: Element) {
        super.readExternal(element)
        target = JDOMExternalizerUtil.readField(element, TARGET, "")
        testName = JDOMExternalizerUtil.readField(element, NAME, "")
        updateSnapshots = JDOMExternalizerUtil.readField(element, SNAPSHOTS, "false") == "true"
        workingDirectory = JDOMExternalizerUtil.readField(element, WORKDIR, "")
        exePath = JDOMExternalizerUtil.readField(element, EXE, "")
    }

    private companion object {
        const val TARGET = "TARGET"
        const val NAME = "TEST_NAME"
        const val SNAPSHOTS = "UPDATE_SNAPSHOTS"
        const val WORKDIR = "WORKING_DIRECTORY"
        const val EXE = "EXE_PATH"
    }
}
