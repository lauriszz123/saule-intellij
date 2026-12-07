package com.saule.lang.run

import com.intellij.execution.ExecutionException
import com.intellij.execution.actions.ConfigurationContext
import com.intellij.execution.configurations.RuntimeConfigurationError
import com.intellij.execution.executors.DefaultRunExecutor
import com.intellij.execution.runners.ExecutionEnvironmentBuilder
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import org.jdom.Element
import java.io.File
import java.nio.file.Files

/**
 * Running a Saule program from the IDE: which configuration a file gets,
 * what is kept of it between sessions, what is refused, and the command it
 * comes down to.
 */
class SauleRunConfigurationTest : BasePlatformTestCase() {

    private fun newConfiguration(): SauleRunConfiguration =
        SauleRunConfigurationType.getInstance().factory
            .createTemplateConfiguration(project) as SauleRunConfiguration

    private fun commandLineOf(config: SauleRunConfiguration) =
        SauleCommandLineState(
            config,
            ExecutionEnvironmentBuilder.create(DefaultRunExecutor.getRunExecutorInstance(), config).build(),
        ).commandLine()

    /** A real directory with a file in it that passes for `saule`. */
    private fun fakeToolchain(): Pair<File, File> {
        val dir = Files.createTempDirectory("saule-run-test").toFile()
        val exe = File(dir, "saule").apply { writeText("") }
        return dir to exe
    }

    // ── which configuration a file gets ──────────────────────────────────────

    fun `test a file on its own is run as a script`() {
        val file = myFixture.addFileToProject("solo.sau", "println(1)\n")
        val settings = ConfigurationContext(file).configuration
        assertNotNull("a Saule file can be run", settings)
        val config = settings!!.configuration as SauleRunConfiguration
        assertEquals(file.virtualFile.path, config.scriptPath)
        assertEquals(file.virtualFile.parent.path, config.workingDirectory)
        assertEquals("solo.sau", config.name)
    }

    fun `test a file in a project runs the project`() {
        val marker = myFixture.addFileToProject("game/saule.config", "name: \"game\"\n")
        val file = myFixture.addFileToProject("game/src/scenes/menu.sau", "class Menu\nend\n")
        val config = ConfigurationContext(file).configuration!!.configuration as SauleRunConfiguration
        assertEquals("project mode: no script", "", config.scriptPath)
        assertEquals(marker.virtualFile.parent.path, config.workingDirectory)
        assertEquals("game (project)", config.name)
    }

    fun `test a file that is not Saule gets no Saule configuration`() {
        val file = myFixture.addFileToProject("notes.txt", "hello\n")
        val settings = ConfigurationContext(file).configuration
        assertFalse(settings?.configuration is SauleRunConfiguration)
    }

    fun `test the same file is recognised as the configuration it made`() {
        val file = myFixture.addFileToProject("again.sau", "println(1)\n")
        val other = myFixture.addFileToProject("other.sau", "println(2)\n")
        val producer = SauleRunConfigurationProducer()
        val config = ConfigurationContext(file).configuration!!.configuration as SauleRunConfiguration
        assertTrue(producer.isConfigurationFromContext(config, ConfigurationContext(file)))
        assertFalse(producer.isConfigurationFromContext(config, ConfigurationContext(other)))
    }

    // ── what is kept ─────────────────────────────────────────────────────────

    fun `test a configuration comes back as it was saved`() {
        val saved = newConfiguration().apply {
            scriptPath = "/work/app/main.sau"
            workingDirectory = "/work/app"
            programArguments = "--level 3 \"two words\""
            exePath = "/opt/saule/bin/saule"
        }
        val element = Element("configuration")
        saved.writeExternal(element)
        val loaded = newConfiguration().apply { readExternal(element) }
        assertEquals(saved.scriptPath, loaded.scriptPath)
        assertEquals(saved.workingDirectory, loaded.workingDirectory)
        assertEquals(saved.programArguments, loaded.programArguments)
        assertEquals(saved.exePath, loaded.exePath)
    }

    fun `test a configuration saved before a field existed reads as blank`() {
        val loaded = newConfiguration().apply { readExternal(Element("configuration")) }
        assertEquals("", loaded.scriptPath)
        assertEquals("", loaded.exePath)
    }

    // ── what is refused ──────────────────────────────────────────────────────

    private fun refusal(config: SauleRunConfiguration): String? =
        try {
            config.checkConfiguration()
            null
        } catch (e: RuntimeConfigurationError) {
            e.localizedMessage
        }

    fun `test a script, a directory or an executable that is not there is refused`() {
        val (dir, exe) = fakeToolchain()
        val script = File(dir, "main.sau").apply { writeText("println(1)\n") }

        val good = newConfiguration().apply {
            scriptPath = script.path
            workingDirectory = dir.path
            exePath = exe.path
        }
        assertNull(refusal(good))

        assertEquals(
            "Script file does not exist: ${dir.path}/gone.sau",
            refusal(newConfiguration().apply { scriptPath = "${dir.path}/gone.sau" }),
        )
        assertEquals(
            "Working directory does not exist: ${dir.path}/nowhere",
            refusal(newConfiguration().apply {
                scriptPath = script.path
                workingDirectory = "${dir.path}/nowhere"
            }),
        )
        assertEquals(
            "Saule executable does not exist: ${dir.path}/no-saule",
            refusal(newConfiguration().apply {
                scriptPath = script.path
                exePath = "${dir.path}/no-saule"
            }),
        )
    }

    fun `test project mode needs a saule config at or above the directory`() {
        val (dir, _) = fakeToolchain()
        val nested = File(dir, "src/deep").apply { mkdirs() }
        val config = newConfiguration().apply { workingDirectory = nested.path }
        assertTrue(refusal(config)!!.startsWith("Project mode needs a 'saule.config'"))

        File(dir, "saule.config").writeText("name: \"t\"\n")
        assertNull("found two directories up", refusal(config))
    }

    // ── the command ──────────────────────────────────────────────────────────

    fun `test a script is run as saule run script, in its directory`() {
        val (dir, exe) = fakeToolchain()
        val command = commandLineOf(newConfiguration().apply {
            exePath = exe.path
            scriptPath = "${dir.path}/main.sau"
            workingDirectory = dir.path
        })
        assertEquals(exe.path, command.exePath)
        assertEquals(listOf("run", "${dir.path}/main.sau"), command.parametersList.list)
        assertEquals(dir, command.workDirectory)
    }

    fun `test a project is run as saule run, with nothing after it`() {
        val (dir, exe) = fakeToolchain()
        val command = commandLineOf(newConfiguration().apply {
            exePath = exe.path
            workingDirectory = dir.path
        })
        assertEquals(listOf("run"), command.parametersList.list)
        assertEquals(dir, command.workDirectory)
    }

    fun `test the program's arguments follow two dashes, quoted ones whole`() {
        val (dir, exe) = fakeToolchain()
        val command = commandLineOf(newConfiguration().apply {
            exePath = exe.path
            scriptPath = "${dir.path}/main.sau"
            workingDirectory = dir.path
            programArguments = "--level 3 \"two words\""
        })
        assertEquals(
            listOf("run", "${dir.path}/main.sau", "--", "--level", "3", "two words"),
            command.parametersList.list,
        )
    }

    fun `test an executable that is not there is an error that says where to set it`() {
        val (dir, _) = fakeToolchain()
        try {
            commandLineOf(newConfiguration().apply {
                exePath = "${dir.path}/no-saule"
                workingDirectory = dir.path
            })
            fail("expected an ExecutionException")
        } catch (e: ExecutionException) {
            assertTrue(e.message, e.message!!.contains("Could not find the 'saule' executable"))
            assertTrue(e.message, e.message!!.contains("Settings | Languages & Frameworks | Saule"))
        }
    }
}
