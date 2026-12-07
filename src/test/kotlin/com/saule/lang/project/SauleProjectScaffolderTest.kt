package com.saule.lang.project

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.util.concurrent.TimeUnit

/**
 * What the New Project wizard writes.
 *
 * The last three tests hand the result to the real `saule`, when there is one
 * on this machine: a starter project is the first Saule a person sees, and it
 * has to check, run and already be formatted. Without `saule` they are
 * skipped, not passed.
 */
class SauleProjectScaffolderTest {

    @get:Rule
    val temp = TemporaryFolder()

    private fun scaffolded(name: String = "demo"): File {
        val root = temp.newFolder(name)
        SauleProjectScaffolder.scaffold(root, name)
        return root
    }

    @Test
    fun `a new project has a config, an entry file, a readme and a gitignore`() {
        val root = scaffolded()
        for (file in listOf("saule.config", "src/main.sau", "README.md", ".gitignore")) {
            assertTrue("$file is written", File(root, file).isFile)
        }
    }

    @Test
    fun `the config names the project and points at the entry file`() {
        val config = File(scaffolded("orbit"), "saule.config").readText()
        assertEquals(
            listOf(
                "name: \"orbit\"",
                "version: \"0.1.0\"",
                "entry: \"src/main.sau\"",
                "src_dirs: [\"src\"]",
                "min_saule_version: \"${SauleProjectScaffolder.SAULE_VERSION}\"",
            ),
            config.trim().lines(),
        )
    }

    @Test
    fun `a file that is already there is left as it is`() {
        val root = temp.newFolder("kept")
        File(root, "src").mkdirs()
        File(root, "src/main.sau").writeText("-- mine\n")
        File(root, "README.md").writeText("mine\n")
        SauleProjectScaffolder.scaffold(root, "kept")
        assertEquals("-- mine\n", File(root, "src/main.sau").readText())
        assertEquals("mine\n", File(root, "README.md").readText())
        assertTrue(File(root, "saule.config").isFile)
    }

    @Test
    fun `the entry file ends with a newline and has no tabs or trailing spaces`() {
        val main = File(scaffolded(), "src/main.sau").readText()
        assertTrue(main.endsWith("end\n"))
        for (line in main.lines()) {
            assertTrue("no tab in: $line", '\t' !in line)
            assertEquals("no trailing space in: $line", line.trimEnd(), line)
        }
    }

    // ── with the real toolchain ──────────────────────────────────────────────

    private fun saule(): String? {
        val name = if (System.getProperty("os.name").startsWith("Windows")) "saule.exe" else "saule"
        val home = System.getenv("SAULE_HOME")?.takeIf { it.isNotBlank() }
            ?: File(System.getProperty("user.home"), ".saule").path
        val dirs = listOf(File(home, "bin").path) +
            (System.getenv("PATH") ?: "").split(File.pathSeparator).filter { File(it).isAbsolute }
        return dirs.map { File(it, name) }.firstOrNull { it.isFile && it.canExecute() }?.path
    }

    private data class Ran(val exit: Int, val out: String)

    private fun run(dir: File, vararg command: String): Ran {
        val process = ProcessBuilder(*command).directory(dir).redirectErrorStream(true).start()
        process.outputStream.close()
        val out = process.inputStream.bufferedReader().readText()
        assertTrue("${command.joinToString(" ")} finished", process.waitFor(60, TimeUnit.SECONDS))
        return Ran(process.exitValue(), out)
    }

    @Test
    fun `the new project checks clean`() {
        val exe = saule()
        assumeTrue("no saule on this machine", exe != null)
        val ran = run(scaffolded(), exe!!, "check", ".")
        assertEquals(ran.out, 0, ran.exit)
    }

    @Test
    fun `the new project runs and greets`() {
        val exe = saule()
        assumeTrue("no saule on this machine", exe != null)
        val ran = run(scaffolded(), exe!!, "run")
        assertEquals(ran.out, 0, ran.exit)
        assertEquals("Hello, world", ran.out.trim())
    }

    @Test
    fun `the entry file is already laid out as saule fmt prints it`() {
        // Format on save is on by default: a starter file the first save
        // rewrites from top to bottom is not what the wizard should hand over.
        val exe = saule()
        assumeTrue("no saule on this machine", exe != null)
        val root = scaffolded()
        val ran = run(root, exe!!, "fmt", "src/main.sau")
        assertEquals(ran.out, 0, ran.exit)
        assertEquals(File(root, "src/main.sau").readText(), ran.out)
    }
}
