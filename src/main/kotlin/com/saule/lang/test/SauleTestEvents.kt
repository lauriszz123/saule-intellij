package com.saule.lang.test

import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.intellij.execution.testframework.TestConsoleProperties
import com.intellij.execution.testframework.sm.ServiceMessageBuilder
import com.intellij.execution.testframework.sm.runner.OutputToGeneralTestEventsConverter
import com.intellij.openapi.util.Key
import jetbrains.buildServer.messages.serviceMessages.ServiceMessageVisitor
import java.io.File

/**
 * Turns what `saule test --json` writes into the messages the test tree is
 * built from: a suite for each file and each `describe`, and each test in
 * its place as its result comes in.
 *
 * `saule test` names a test only once it has run, so a test starts and
 * finishes in one go; the groups open and close around them as the names
 * change.
 */
class SauleTestEvents {

    /** The suites open now: the file's, then each group's, by full name. */
    private val open = ArrayList<String>()
    private var openFile: String? = null

    /** The messages one line of output stands for; null for a line that is not an event. */
    fun messages(line: String): List<String>? {
        val text = line.trim()
        if (!text.startsWith("{")) return null
        val event = try {
            JsonParser.parseString(text) as? JsonObject
        } catch (_: Exception) {
            null
        } ?: return null
        val kind = event.get("event")?.takeIf { it.isJsonPrimitive }?.asString ?: return null
        val out = ArrayList<String>()
        when (kind) {
            "result" -> {
                val file = event.string("file")
                val name = event.string("name")
                val parts = name.split(SauleTests.SEPARATOR)
                into(file, parts.dropLast(1), out)
                val location = SauleTestLocator.url(file, name)
                val leaf = parts.last()
                out.add(ServiceMessageBuilder.testStarted(leaf).addAttribute("locationHint", location).toString())
                if (event.get("ok")?.asBoolean != true) {
                    val message = event.string("message")
                    out.add(
                        ServiceMessageBuilder.testFailed(leaf)
                            .addAttribute("message", message.substringBefore('\n'))
                            .addAttribute("details", message.substringAfter('\n', ""))
                            .toString(),
                    )
                }
                out.add(ServiceMessageBuilder.testFinished(leaf).toString())
            }
            "fileFailed" -> {
                val file = event.string("file")
                close(0, out)
                val leaf = File(file).name
                out.add(ServiceMessageBuilder.testStarted(leaf).addAttribute("locationHint", SauleTestLocator.url(file, "")).toString())
                out.add(
                    ServiceMessageBuilder.testFailed(leaf)
                        .addAttribute("message", event.string("message"))
                        .addAttribute("details", event.string("detail"))
                        .toString(),
                )
                out.add(ServiceMessageBuilder.testFinished(leaf).toString())
            }
            "done" -> close(0, out)
            // `--list` lines, and anything newer: nothing to show.
            else -> return emptyList()
        }
        return out
    }

    /** Close and open suites until the file's and then [groups] are the ones open. */
    private fun into(file: String, groups: List<String>, out: MutableList<String>) {
        if (openFile != file) {
            close(0, out)
            openFile = file
            open.add(file)
            out.add(
                ServiceMessageBuilder.testSuiteStarted(File(file).name)
                    .addAttribute("locationHint", SauleTestLocator.url(file, ""))
                    .toString(),
            )
        }
        val wanted = listOf(file) + groups.indices.map { groups.subList(0, it + 1).joinToString(SauleTests.SEPARATOR) }
        var same = 0
        while (same < open.size && same < wanted.size && open[same] == wanted[same]) same++
        close(same, out)
        for (i in same until wanted.size) {
            open.add(wanted[i])
            out.add(
                ServiceMessageBuilder.testSuiteStarted(groups[i - 1])
                    .addAttribute("locationHint", SauleTestLocator.url(file, wanted[i]))
                    .toString(),
            )
        }
    }

    /** Close the open suites down to the first [keep]. */
    private fun close(keep: Int, out: MutableList<String>) {
        while (open.size > keep) {
            val full = open.removeLast()
            val name = if (open.isEmpty()) File(full).name else full.substringAfterLast(SauleTests.SEPARATOR)
            out.add(ServiceMessageBuilder.testSuiteFinished(name).toString())
        }
        if (open.isEmpty()) openFile = null
    }

    private fun JsonObject.string(key: String): String =
        get(key)?.takeIf { it.isJsonPrimitive }?.asString ?: ""
}

/** Hands each `--json` line to [SauleTestEvents]; anything else is output. */
class SauleTestEventsConverter(name: String, properties: TestConsoleProperties) :
    OutputToGeneralTestEventsConverter(name, properties) {

    private val events = SauleTestEvents()

    override fun processServiceMessages(text: String, outputType: Key<*>, visitor: ServiceMessageVisitor): Boolean {
        val messages = events.messages(text) ?: return super.processServiceMessages(text, outputType, visitor)
        for (message in messages) super.processServiceMessages(message, outputType, visitor)
        return true
    }
}
