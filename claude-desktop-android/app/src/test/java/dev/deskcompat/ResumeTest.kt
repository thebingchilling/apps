package dev.deskcompat

import org.junit.Assert.*
import org.junit.Test

class ResumeTest {
    private val site = "https://claude.ai"; private val last = "$site/epitaxy/local_1"

    @Test fun everyStartPageLeadsBackToTheLastOne() { for (p in listOf("", "/", "/new", "/new?coldLaunch=1", "/epitaxy", "/epitaxy?coldLaunch=1", "/task/new?coldLaunch=1")) { assertTrue(p, Resume.isHome(site + p)); assertEquals(last, Resume.at(site + p, last)) } }

    @Test fun otherAddressesStay() { for (u in listOf("$site/login", "$site/new?q=hi", "$site/chat/1", "https://claude.ai.example.com/", "https://example.com/new", "claude-ui://bundle/x", "not a url")) assertFalse(u, Resume.isHome(u)) }

    @Test fun nothingToGoBackTo() { val s = "$site/epitaxy?coldLaunch=1"; assertEquals(s, Resume.at(s, null)); assertEquals(s, Resume.at(s, "$site/epitaxy")) }
}
