package app.quartz.bridge

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ChecksTest {
    @Suppress("unused")
    private class Sample {
        fun report(value: String, time: Long) = Unit

        companion object {
            init {
                error("A check must not run a class's initializer")
            }
        }
    }

    private val loader = javaClass.classLoader!!

    private fun target(method: String, vararg parameters: String) =
        Target(Sample::class.java.name, method, parameters.toList())

    @Test
    fun `finds a method by name and parameters without initializing its class`() =
        assertTrue(exists(target("report", "String", "long"), loader))

    @Test
    fun `changed parameters, methods and classes count as missing`() {
        assertFalse(exists(target("report", "String"), loader))
        assertFalse(exists(target("gone"), loader))
        assertFalse(exists(Target("no.such.Type", "gone", emptyList()), loader))
    }

    @Test
    fun `nothing is active until a process answers`() {
        val status = Status(emptyMap())
        assertFalse(status.active)
        assertTrue(describe(status).startsWith("Not active"))
    }

    @Test
    fun `old code still running after an update isn't active`() {
        val status = Status(mapOf(Check.CELL to emptyList()), outdated = true)
        assertFalse(status.active)
        assertTrue(describe(status).startsWith("Updated"))
    }

    @Test
    fun `a feature needs every one of its checks to answer with nothing missing`() {
        val hotspot = mapOf(Check.UPSTREAM to emptyList<String>(), Check.OFFLOAD to emptyList())
        assertTrue(Status(hotspot).supports(Feature.HOTSPOT))
        assertFalse(Status(hotspot).supports(Feature.MOCK))
        assertFalse(Status(hotspot - Check.OFFLOAD).supports(Feature.HOTSPOT))
        assertFalse(Status(hotspot + (Check.OFFLOAD to listOf("x"))).supports(Feature.HOTSPOT))
    }

    @Test
    fun `check keys are unique`() =
        assertEquals(Check.entries.size, Check.entries.map { it.key }.toSet().size)
}
