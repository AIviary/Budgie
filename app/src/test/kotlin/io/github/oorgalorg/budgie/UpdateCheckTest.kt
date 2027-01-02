package io.github.oorgalorg.budgie

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class UpdateCheckTest {

    private val installed = UpdateCheck.Installed(49, "2.0.2-beta.1")

    private fun release(
        tag: String,
        pre: Boolean = tag.contains("-"),
        code: Int? = null,
        url: String = "https://github.com/AIviary/Budgie/releases/tag/$tag",
    ) = UpdateCheck.Release(tag.removePrefix("v"), code, pre, url)

    // --- Version compare ---

    @Test fun `a higher version name is newer`() {
        assertTrue(UpdateCheck.compareNames("1.13.3", "1.13.2") > 0)
        assertTrue(UpdateCheck.compareNames("2.0.2", "2.0.2-beta.1") > 0)
        assertTrue(UpdateCheck.compareNames("2.0.2-beta.2", "2.0.2-beta.1") > 0)
        assertEquals(0, UpdateCheck.compareNames("v1.13.2", "1.13.2"))
        assertEquals(0, UpdateCheck.compareNames("2.0.2-beta.1-abcdef1", "2.0.2-beta.1"))
        assertFalse(UpdateCheck.isNewer(release("v2.0.2-beta.1"), installed))
        assertTrue(UpdateCheck.isNewer(release("v2.0.2"), installed))
    }

    @Test fun `versionCode wins when the release has one`() {
        val sameNameNewerCode = release("v2.0.2-beta.1", code = 50)
        assertTrue(UpdateCheck.isNewer(sameNameNewerCode, installed))
        val olderCode = release("v9.0.0", pre = false, code = 10)
        assertFalse(UpdateCheck.isNewer(olderCode, installed))
        val noCode = release("v2.0.3")
        assertTrue(UpdateCheck.isNewer(noCode, installed))
    }

    // --- Daily cache ---

    @Test fun `a check runs when none is stored, and again after a day`() {
        val day = UpdateCheck.DAY_MS
        assertTrue(UpdateCheck.needsCheck(null, 1_000L))
        assertFalse(UpdateCheck.needsCheck(1_000L, 1_000L + day - 1))
        assertTrue(UpdateCheck.needsCheck(1_000L, 1_000L + day))
        // The clock was set back: the stored time is in the future.
        assertTrue(UpdateCheck.needsCheck(1_000L + day, 1_000L))
    }

    @Test fun `a successful check stores only the newest stable and the newest of all`() {
        val prefs = FakePrefs()
        val stable = release("v2.0.3", pre = false, code = 51)
        val beta = release("v2.1.0-beta.2")
        val list = listOf(release("v1.13.2", pre = false), release("v2.0.2", pre = false), stable, release("v2.1.0-beta.1"), beta)
        UpdateCheck.storeSuccess(prefs, list, installed, 5_000L)
        assertEquals(5_000L, UpdateCheck.lastCheckMs(prefs))
        assertEquals(listOf(stable, beta), UpdateCheck.cachedReleases(prefs))
        assertEquals(stable, UpdateCheck.currentOffer(prefs, installed))
        prefs.edit().putBoolean(Prefs.INCLUDE_BETA_RELEASES.key, true).apply()
        assertEquals(beta, UpdateCheck.currentOffer(prefs, installed))
        // After the update to the offered version nothing stale is offered.
        assertNull(UpdateCheck.currentOffer(prefs, UpdateCheck.Installed(60, "2.1.0-beta.2")))
        assertFalse(UpdateCheck.needsCheck(UpdateCheck.lastCheckMs(prefs), 5_000L + 60_000L))
    }

    // --- Stable versus pre-release ---

    @Test fun `stable only skips a newer pre-release`() {
        val releases = listOf(
            release("v2.0.2-beta.1"),
            release("v2.0.3-beta.1"),
            release("v1.13.2", pre = false),
        )
        assertNull(UpdateCheck.offer(releases, installed, includeBeta = false))
        assertEquals("2.0.3-beta.1", UpdateCheck.offer(releases, installed, includeBeta = true)?.versionName)
    }

    @Test fun `a newer stable is offered with beta off`() {
        val onStable = UpdateCheck.Installed(46, "1.13.2")
        val releases = listOf(
            release("v1.13.3-beta.1"),
            release("v1.13.3", pre = false),
        )
        assertEquals("1.13.3", UpdateCheck.offer(releases, onStable, includeBeta = false)?.versionName)
        assertEquals(UiText(R.string.update_available, "1.13.3"), UpdateCheck.rowSubtitle(UpdateCheck.offer(releases, onStable, false)))
    }

    // --- Failed check ---

    @Test fun `a failed parse leaves no list, and the row stays quiet`() {
        assertNull(UpdateCheck.parseReleases("<html>no</html>"))
        assertNull(UpdateCheck.parseReleases("""{"message":"API rate limit"}"""))
        assertEquals(UiText(R.string.opens_the_github_release_page), UpdateCheck.rowSubtitle(null))
        assertEquals("https://github.com/AIviary/Budgie/releases", UpdateCheck.openUrl(null))
    }

    @Test fun `a failed check does not replace a stored list`() {
        val prefs = FakePrefs()
        val stored = listOf(release("v2.0.3", pre = false))
        UpdateCheck.storeSuccess(prefs, stored, installed, 9_000L)
        UpdateCheck.storeFailure(prefs, 10_000L)
        assertEquals(stored, UpdateCheck.cachedReleases(prefs))
        assertEquals(10_000L, UpdateCheck.lastCheckMs(prefs))
        assertEquals(UiText(R.string.update_available, "2.0.3"), UpdateCheck.rowSubtitle(UpdateCheck.offer(stored, installed, false)))
        val empty = FakePrefs()
        UpdateCheck.storeFailure(empty, 10_000L)
        assertNull(UpdateCheck.cachedReleases(empty))
        assertEquals(UiText(R.string.opens_the_github_release_page), UpdateCheck.rowSubtitle(null))
    }

    @Test fun `GitHub JSON keeps drafts out and reads a versionCode in the body`() {
        val json = """
            [
              {"tag_name":"v2.0.3","html_url":"https://github.com/AIviary/Budgie/releases/tag/v2.0.3",
               "draft":false,"prerelease":false,"body":"versionCode 50"},
              {"tag_name":"v2.0.4-beta.1","html_url":"https://github.com/AIviary/Budgie/releases/tag/v2.0.4-beta.1",
               "draft":true,"prerelease":true,"body":""},
              {"tag_name":"v2.0.3-beta.1","html_url":"https://github.com/AIviary/Budgie/releases/tag/v2.0.3-beta.1",
               "draft":false,"prerelease":true,"body":"This is a beta."}
            ]
        """.trimIndent()
        val parsed = UpdateCheck.parseReleases(json)!!
        assertEquals(listOf("2.0.3", "2.0.3-beta.1"), parsed.map { it.versionName })
        assertEquals(50, parsed[0].versionCode)
        assertNull(parsed[1].versionCode)
        assertTrue(parsed[1].prerelease)
    }

    @Test fun `a list stored by an older version is still read`() {
        val prefs = FakePrefs()
        val url = "https://github.com/AIviary/Budgie/releases/tag/v2.0.3"
        prefs.edit().putString(Prefs.UPDATE_CHECK_CACHE.key, """[{"tag":"v2.0.3","name":"2.0.3","pre":false,"url":"$url"}]""").apply()
        assertEquals(UpdateCheck.Release("2.0.3", null, false, url), UpdateCheck.currentOffer(prefs, installed))
    }
}
