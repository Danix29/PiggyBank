package io.github.danix29.piggybank

import io.github.danix29.piggybank.update.isTrustedUpdateHost
import io.github.danix29.piggybank.update.newestTag
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class UpdateChannelTest {
    @Test fun `only github and its file servers are trusted`() {
        listOf("github.com", "api.github.com", "objects.githubusercontent.com", "release-assets.githubusercontent.com").forEach { assertTrue(it, isTrustedUpdateHost(it)) }
        listOf("evil.com", "github.com.evil.com", "githubusercontent.com", "evilgithubusercontent.com", "example.com.githubusercontent.com.evil.org", "").forEach { assertFalse(it, isTrustedUpdateHost(it)) }
    }

    @Test fun `the test channel takes the newest release, drafts aside`() {
        val list = """[{"tag_name":"v2.0.0","draft":true},{"tag_name":"v1.10.0","prerelease":true,"draft":false},{"tag_name":"v1.9.1"}]"""
        assertEquals("v1.10.0", newestTag(list))
        assertNull(newestTag("""[{"tag_name":"../evil"}]"""))
        assertNull(newestTag("[]"))
        assertNull(newestTag("<html>"))
    }
}
