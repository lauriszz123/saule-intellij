package com.saule.lang.test

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** What `saule test --json` writes, as the messages the test tree is built from. */
class SauleTestEventsTest {

    private fun result(file: String, name: String, ok: Boolean = true, message: String = "") =
        """{"event":"result","file":"$file","line":1,"message":"${message.replace("\n", "\\n")}","name":"$name","ok":$ok}"""

    /** The messages for [lines], shortened to their kind and name. */
    private fun run(vararg lines: String): List<String> {
        val events = SauleTestEvents()
        return lines.flatMap { events.messages(it) ?: listOf("output") }.map { message ->
            val kind = message.removePrefix("##teamcity[").substringBefore(' ')
            val name = Regex("name='([^']*)'").find(message)?.groupValues?.get(1)
            "$kind $name"
        }
    }

    @Test
    fun `tests sit in their file and groups, which open and close around them`() {
        assertEquals(
            listOf(
                "testSuiteStarted cart_test.sau",
                "testSuiteStarted Cart",
                "testSuiteStarted empty",
                "testStarted has none", "testFinished has none",
                "testSuiteFinished empty",
                "testStarted adds", "testFinished adds",
                "testSuiteFinished Cart",
                "testSuiteFinished cart_test.sau",
                "testSuiteStarted old_test.sau",
                "testStarted test_old", "testFinished test_old",
                "testSuiteFinished old_test.sau",
            ),
            run(
                result("/p/tests/cart_test.sau", "Cart › empty › has none"),
                result("/p/tests/cart_test.sau", "Cart › adds"),
                result("/p/tests/old_test.sau", "test_old"),
                """{"event":"done","failed":0,"passed":3}""",
            ),
        )
    }

    @Test
    fun `a failure carries what saule test said of it`() {
        val events = SauleTestEvents()
        val messages = events.messages(result("/p/t.sau", "adds", ok = false, message = "expected 4\ngot 5"))!!
        val failed = messages.single { it.startsWith("##teamcity[testFailed") }
        assertEquals(true, failed.contains("message='expected 4'"))
        assertEquals(true, failed.contains("details='got 5'"))
    }

    @Test
    fun `a file that could not run fails as one test`() {
        assertEquals(
            listOf("testStarted broken.sau", "testFailed broken.sau", "testFinished broken.sau"),
            run("""{"event":"fileFailed","file":"/p/broken.sau","message":"parse error","detail":"at 1:1"}"""),
        )
    }

    @Test
    fun `anything else a test prints is output`() {
        assertNull(SauleTestEvents().messages("hello"))
        assertNull(SauleTestEvents().messages("{not json"))
        assertEquals(emptyList<String>(), SauleTestEvents().messages("""{"event":"test","file":"/p/t.sau","name":"a","line":1,"group":false}"""))
    }
}
