package com.henry.kite.update

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class GitHubReleaseTest {
    @Test
    fun `stable updates compare component numbers and supersede matching canaries`() {
        val latest = ReleaseVersion(1, 10, 0)
        assertTrue(latest.isNewerThan("1.9.8"))
        assertTrue(latest.isNewerThan("1.10.0-canary.42-ab12cd3"))
        assertFalse(latest.isNewerThan("1.10.0"))
        assertFalse(latest.isNewerThan("1.11.0-canary.80-ef12ab3"))
    }

    @Test
    fun `stable tags cannot alter the download host or path`() {
        assertNull(ReleaseVersion.parse("1.0.0-beta"))
        assertNull(ReleaseVersion.parse("1.0.0/../other"))
        assertNull(ReleaseVersion.parse("1.0.999999999999"))
        val release = GitHubRelease(ReleaseVersion(1, 2, 0), 10, null)
        assertEquals("https://github.com/itsHenry35/Kite/releases/download/v1.2.0/Kite-v1.2.0.apk", release.downloadUrl)
    }
}
