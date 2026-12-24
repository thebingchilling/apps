package dev.deskcompat

import org.json.JSONArray
import org.junit.Assert.*
import org.junit.Test

class ReleaseTest {
    private fun one(tag: String, digest: String? = "sha256:ab", extra: String = "") = """{"tag_name":"$tag"$extra,"assets":[{"name":"other.apk","browser_download_url":"x"},{"name":"app.apk","browser_download_url":"https://e/$tag"${if (digest == null) "" else ",\"digest\":\"$digest\""}}]}"""
    private fun of(vararg r: String) = Release.newest(JSONArray(r.joinToString(",", "[", "]")), "app-", "app.apk")

    @Test fun takesTheHighestBuildOfThisApp() { val r = of(one("app-0.1-9"), one("app-0.1-20"), one("zzz-1-99"), one("app-0.1-11"))!!; assertEquals(20, r.build); assertEquals("https://e/app-0.1-20", r.url); assertEquals("ab", r.sha256) }

    @Test fun skipsWhatCannotBeChecked() { assertEquals(3, of(one("app-0.1-5", null), one("app-0.1-4", extra = ",\"prerelease\":true"), one("app-0.1-3"), one("app-x"))!!.build); assertNull(of()) }
}
