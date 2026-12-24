package dev.deskcompat

import org.junit.Assert.assertEquals
import org.junit.Test

class FileNameTest {
    private val url = "https://claude.ai/api/organizations/o/agent_session_files/file_1/content"
    private fun name(url: String, header: String? = null, link: String? = null, ext: String? = "txt") = FileName.of(url, header, link, ext)

    @Test fun keepsTheGivenName() {
        assertEquals("claude-desktop.apk", name(url, "attachment; filename=\"claude-desktop.apk\""))
        assertEquals("claude-desktop.apk", name(url, "attachment; filename=claude-desktop.apk; size=3"))
        assertEquals("Caf\u00e9 1+1.apk", name(url, "attachment; filename=\"Caf_.apk\"; filename*=UTF-8''Caf%C3%A9%201+1.apk"))
        assertEquals("a.b.tar.gz", name(url, "attachment; filename*=utf-8''a.b.tar.gz"))
        assertEquals("a;_b_.md", name(url, "attachment; filename=\"a;\\\"b\\\".md\""))
        assertEquals("Makefile", name(url, "attachment; filename=\"Makefile\"")) }

    @Test fun fallsBackToTheLinkThenTheAddress() {
        assertEquals("app.apk", name(url, "attachment", "app.apk")); assertEquals("app.apk", name(url, null, "app.apk"))
        assertEquals("app one.apk", name("https://claude.ai/x/wiggle/download-file?a=1&path=%2Fmnt%2Fout%2Fapp%20one.apk#x"))
        assertEquals("app.apk", name("https://github.com/a/b/releases/download/1/app.apk?x=/y.txt"))
        assertEquals("content.txt", name(url)); assertEquals("content", name(url, ext = null)); assertEquals("download.pdf", name("https://example.com/", ext = "pdf")) }

    @Test fun staysInsideDownloads() { assertEquals("passwd", name(url, "attachment; filename=\"../../etc/passwd\"")); assertEquals("x.apk", name(url, "attachment; filename*=UTF-8''..%2F..%2Fx.apk")); assertEquals("_.._x", name("https://e.com/%5C..%5Cx", ext = null))
        FileName.clean("n".repeat(300) + ".apk").let { assertEquals(120, it.length); assertEquals("n.apk", it.takeLast(5)) } }
}
