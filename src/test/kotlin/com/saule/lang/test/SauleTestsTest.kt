package com.saule.lang.test

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** Finding tests in a file the way `saule test --list` finds them. */
class SauleTestsTest {

    private val source = """
        from shapes import Circle

        --- A helper; the `test` inside it is no test of the file's.
        fn helper()
          test "hidden" do
          end
        end

        describe "Circle" do
          before do
            reset()
          end

          describe 'empty' do
            test "has no area" do
              if true then
                test "nested in an if" do
                end
              end
            end
          end

          test("has an area", fn()
            expect(1).toBe(1)
          end)
        end

        test "says \"hi\"" do
        end

        test "made ${'$'}{1 + 1}" do
        end

        fn test_old()
        end

        fn test_with(n: integer)
        end
    """.trimIndent()

    private val items = SauleTests.find(source)

    @Test
    fun `tests and groups are found with their full names`() {
        assertEquals(
            listOf(
                "Circle" to SauleTests.Kind.GROUP,
                "Circle › empty" to SauleTests.Kind.GROUP,
                "Circle › empty › has no area" to SauleTests.Kind.BLOCK,
                "Circle › has an area" to SauleTests.Kind.BLOCK,
                "says \"hi\"" to SauleTests.Kind.BLOCK,
                "test_old" to SauleTests.Kind.FUNCTION,
            ),
            items.map { it.name to it.kind },
        )
    }

    @Test
    fun `each starts at its first word and ends after its end`() {
        val circle = items.first { it.name == "Circle" }
        assertEquals(source.indexOf("describe \"Circle\""), circle.offset)
        assertEquals(source.indexOf("test \"says"), circle.end)
        val old = items.first { it.name == "test_old" }
        assertEquals(source.indexOf("fn test_old"), old.offset)
    }

    @Test
    fun `the innermost test or group is found around a place`() {
        assertEquals("Circle › empty › has no area", SauleTests.at(items, source.indexOf("nested in an if"))?.name)
        assertEquals("Circle", SauleTests.at(items, source.indexOf("reset()"))?.name)
        assertEquals("Circle › has an area", SauleTests.at(items, source.indexOf("expect(1)"))?.name)
        assertNull(SauleTests.at(items, source.indexOf("from shapes")))
    }

    @Test
    fun `string labels are read as written`() {
        assertEquals("a\tb", SauleTests.unquote("\"a\\tb\""))
        assertEquals("it's", SauleTests.unquote("'it\\'s'"))
        assertEquals("long ]] one", SauleTests.unquote("[=[long ]] one]=]"))
        assertNull(SauleTests.unquote("\"made \${n}\""))
    }
}
