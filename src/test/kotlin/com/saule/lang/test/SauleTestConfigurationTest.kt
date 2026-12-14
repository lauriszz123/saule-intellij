package com.saule.lang.test

import com.intellij.execution.actions.ConfigurationContext
import com.intellij.execution.executors.DefaultRunExecutor
import com.intellij.execution.runners.ExecutionEnvironmentBuilder
import com.intellij.psi.util.PsiTreeUtil
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import com.saule.lang.run.SauleRunConfiguration
import org.jdom.Element
import java.nio.file.Files

/** Running tests from the IDE: which configuration a place gets, and the command it comes down to. */
class SauleTestConfigurationTest : BasePlatformTestCase() {

    private val tests = """
        describe "Cart" do
          test "adds" do
            expect(1).toBe(1)
          end
        end
    """.trimIndent() + "\n"

    fun `test the caret in a test runs that test`() {
        myFixture.addFileToProject("shop/saule.config", "name: \"shop\"\n")
        val file = myFixture.addFileToProject("shop/tests/cart_test.sau", tests)
        val element = file.findElementAt(tests.indexOf("expect"))!!
        val config = ConfigurationContext(element).configuration!!.configuration
        assertTrue("a test configuration, not a program run: $config", config is SauleTestConfiguration)
        config as SauleTestConfiguration
        assertEquals(file.virtualFile.path, config.target)
        assertEquals("Cart › adds", config.testName)
        assertEquals("adds", config.name)
    }

    fun `test a file of tests runs all of them`() {
        val file = myFixture.addFileToProject("cart_test.sau", tests)
        val config = ConfigurationContext(file).configuration!!.configuration as SauleTestConfiguration
        assertEquals("", config.testName)
        assertEquals("cart_test.sau", config.name)
    }

    fun `test a file with no tests still runs as a program`() {
        val file = myFixture.addFileToProject("main.sau", "println(1)\n")
        val config = ConfigurationContext(file).configuration!!.configuration
        assertTrue(config is SauleRunConfiguration)
    }

    fun `test the gutter has a marker beside each test and group`() {
        val file = myFixture.addFileToProject("cart_test.sau", tests)
        val document = myFixture.getDocument(file)
        val contributor = SauleTestLineMarker()
        val marked = PsiTreeUtil.collectElements(file) { it.firstChild == null }
            .filter { contributor.getInfo(it) != null }
            .map { document.getLineNumber(it.textRange.startOffset) to it.text }
        assertEquals(listOf(0 to "describe", 1 to "test"), marked)
    }

    fun `test the command runs saule test on the one test, exactly`() {
        val dir = Files.createTempDirectory("saule-test-run").toFile()
        val exe = java.io.File(dir, "saule").apply { writeText("") }
        val target = java.io.File(dir, "t.sau").apply { writeText(tests) }
        val config = SauleTestConfigurationType.getInstance().factory
            .createTemplateConfiguration(project) as SauleTestConfiguration
        config.exePath = exe.path
        config.target = target.path
        config.testName = "Cart › adds"
        val environment = ExecutionEnvironmentBuilder.create(DefaultRunExecutor.getRunExecutorInstance(), config).build()
        val cmd = SauleTestRunState(config, environment).commandLine()
        assertEquals(
            listOf("test", target.path, "--json", "--filter", "Cart › adds", "--exact"),
            cmd.parametersList.list,
        )
        assertEquals("1", cmd.environment["NO_COLOR"])
    }

    fun `test the settings are kept between sessions`() {
        val factory = SauleTestConfigurationType.getInstance().factory
        val config = factory.createTemplateConfiguration(project) as SauleTestConfiguration
        config.target = "/p/tests"
        config.testName = "Cart › adds"
        config.updateSnapshots = true
        val element = Element("configuration")
        config.writeExternal(element)
        val read = factory.createTemplateConfiguration(project) as SauleTestConfiguration
        read.readExternal(element)
        assertEquals("/p/tests", read.target)
        assertEquals("Cart › adds", read.testName)
        assertTrue(read.updateSnapshots)
    }
}
