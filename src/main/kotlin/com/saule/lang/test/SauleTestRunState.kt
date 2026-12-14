package com.saule.lang.test

import com.intellij.execution.DefaultExecutionResult
import com.intellij.execution.ExecutionException
import com.intellij.execution.ExecutionResult
import com.intellij.execution.Executor
import com.intellij.execution.configurations.CommandLineState
import com.intellij.execution.configurations.GeneralCommandLine
import com.intellij.execution.process.KillableColoredProcessHandler
import com.intellij.execution.process.ProcessHandler
import com.intellij.execution.process.ProcessTerminatedListener
import com.intellij.execution.runners.ExecutionEnvironment
import com.intellij.execution.runners.ProgramRunner
import com.intellij.execution.testframework.TestConsoleProperties
import com.intellij.execution.testframework.sm.SMCustomMessagesParsing
import com.intellij.execution.testframework.sm.SMTestRunnerConnectionUtil
import com.intellij.execution.testframework.sm.runner.OutputToGeneralTestEventsConverter
import com.intellij.execution.testframework.sm.runner.SMTRunnerConsoleProperties
import com.intellij.execution.testframework.sm.runner.SMTestLocator
import com.saule.lang.SauleToolchain
import java.io.File

/** Runs `saule test … --json` and shows what it says as a tree of tests. */
class SauleTestRunState(
    private val config: SauleTestConfiguration,
    environment: ExecutionEnvironment,
) : CommandLineState(environment) {

    override fun startProcess(): ProcessHandler {
        val handler = KillableColoredProcessHandler(commandLine())
        ProcessTerminatedListener.attach(handler)
        return handler
    }

    override fun execute(executor: Executor, runner: ProgramRunner<*>): ExecutionResult {
        val handler = startProcess()
        val properties = SauleTestConsoleProperties(config, executor)
        val console = SMTestRunnerConnectionUtil.createAndAttachConsole(FRAMEWORK, handler, properties)
        return DefaultExecutionResult(console, handler, *createActions(console, handler, executor))
    }

    /** The command this configuration runs; apart so it can be asked for without starting it. */
    @Throws(ExecutionException::class)
    internal fun commandLine(): GeneralCommandLine {
        val project = environment.project
        val located = if (config.exePath.isNotBlank()) {
            SauleToolchain.Located(config.exePath, null, found = File(config.exePath).isFile)
        } else {
            SauleToolchain.locate(project, base = "saule", overrideEnv = "SAULE_PATH", overrideProp = "saule.path")
        }
        if (!located.found) {
            throw ExecutionException(
                "Could not find the 'saule' executable. Set the toolchain location in " +
                    "Settings | Languages & Frameworks | Saule, set this configuration's " +
                    "\"Saule executable\" field, or add 'saule' to your PATH.",
            )
        }
        val cmd = GeneralCommandLine(located.command)
            .withCharset(Charsets.UTF_8)
            .withEnvironment("NO_COLOR", "1")
        val workDir = config.workingDirectory.ifBlank {
            projectOf(config.target) ?: located.workingDir ?: project.basePath
        }
        workDir?.let { cmd.withWorkDirectory(it) }
        cmd.addParameter("test")
        if (config.target.isNotBlank()) cmd.addParameter(config.target)
        cmd.addParameter("--json")
        if (config.testName.isNotBlank()) cmd.addParameters("--filter", config.testName, "--exact")
        if (config.updateSnapshots) cmd.addParameter("--update-snapshots")
        return cmd
    }

    companion object {
        const val FRAMEWORK = "Saule"

        /** The nearest folder at or above [target] holding a `saule.config`. */
        fun projectOf(target: String): String? {
            if (target.isBlank()) return null
            var dir: File? = File(target).let { if (it.isDirectory) it else it.parentFile }
            var depth = 0
            while (dir != null && depth < 24) {
                if (File(dir, "saule.config").isFile) return dir.path
                dir = dir.parentFile
                depth++
            }
            return File(target).let { if (it.isDirectory) it.path else it.parent }
        }
    }
}

/** Reads `--json` lines as test events, and finds a test's place from its tree node. */
class SauleTestConsoleProperties(config: SauleTestConfiguration, executor: Executor) :
    SMTRunnerConsoleProperties(config, SauleTestRunState.FRAMEWORK, executor),
    SMCustomMessagesParsing {

    init {
        isIdBasedTestTree = false
    }

    override fun createTestEventsConverter(
        testFrameworkName: String,
        consoleProperties: TestConsoleProperties,
    ): OutputToGeneralTestEventsConverter = SauleTestEventsConverter(testFrameworkName, consoleProperties)

    override fun getTestLocator(): SMTestLocator = SauleTestLocator
}
