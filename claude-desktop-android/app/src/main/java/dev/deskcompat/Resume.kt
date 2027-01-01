package dev.deskcompat

import java.net.URI

object Resume {
    private val homes = setOf("", "/", "/new", "/epitaxy", "/task/new")

    // A full start opens the home page of the mode used last, marked coldLaunch except after a crash, which is how Android ending us looks.
    fun isHome(url: String) = runCatching { URI(url) }.getOrNull()?.let { it.host == "claude.ai" && it.path.orEmpty() in homes && it.query in setOf(null, "coldLaunch=1") } ?: false
    fun at(start: String, last: String?) = if (last == null || runCatching { URI(last).path == URI(start).path }.getOrDefault(true)) start else last
}
