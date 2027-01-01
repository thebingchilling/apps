package dev.deskcompat

import org.junit.Assert.*
import org.junit.Test

class EarlyTest {
    private fun script(secret: String, token: String, draw: String, more: String = "") = """const cfg={"secret":"$secret","args":["--desktop-scroll-draw=$draw"],"frameToken":"$token"};run('${'$'}1')$more"""
    private val a = "e237e6ed-52f7-4ff7-919e-0abb2fd3b1c8"; private val b = "c8f84fb4-3140-4ff6-8822-ee795e9a251a"
    @Test fun `a start with new values is the same`() = assertTrue(Early.same(Early.plain(script("s1", a, "0.891"), "s1")!!, Early.plain(script("s2", b, "0.632"), "s2")))
    @Test fun `anything else differs`() = assertFalse(Early.same(Early.plain(script("s1", a, "0.891"), "s1")!!, Early.plain(script("s1", a, "0.891", "x"), "s1")))
    @Test fun `filling puts the values back`() = assertEquals(script("s2", b, "0.5"), Early.fill(Early.plain(script("s1", a, "0.5"), "s1")!!, "s2", b))
    @Test fun `unknown scripts are left alone`() { assertNull(Early.plain("x", "s")); assertNull(Early.plain(script("s1", a, "0.5"), "other")) }
}
