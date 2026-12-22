package io.github.oorgalorg.budgie

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

// docs/specs/09-service-and-final-check.md, "Service companion": isListed.
class ServiceCompanionTest {
    private val pkg = "io.github.oorgalorg.budgie"
    private val cls = "io.github.oorgalorg.budgie.WhisperAccessibilityService"

    private fun listed(setting: String?, packageName: String = pkg, className: String = cls) =
        isListed(setting, packageName, className)

    @Test fun `the full form`() {
        assertTrue(listed("io.github.oorgalorg.budgie/io.github.oorgalorg.budgie.WhisperAccessibilityService"))
    }

    @Test fun `the short form with a leading dot`() {
        assertTrue(listed("io.github.oorgalorg.budgie/.WhisperAccessibilityService"))
    }

    @Test fun `another package is not this service`() {
        assertFalse(listed("com.example.other/io.github.oorgalorg.budgie.WhisperAccessibilityService"))
        assertFalse(listed("com.example.other/.WhisperAccessibilityService"))
        assertFalse(listed("io.github.oorgalorg.budgie.test/.WhisperAccessibilityService"))
    }

    @Test fun `another class is not this service`() {
        assertFalse(listed("io.github.oorgalorg.budgie/io.github.oorgalorg.budgie.OtherService"))
        assertFalse(listed("io.github.oorgalorg.budgie/.OtherService"))
    }

    @Test fun `a similar class name is not this service`() {
        assertFalse(listed("io.github.oorgalorg.budgie/io.github.oorgalorg.budgie.WhisperAccessibilityServiceX"))
        assertFalse(listed("io.github.oorgalorg.budgie/.WhisperAccessibilityServiceX"))
        assertFalse(listed("io.github.oorgalorg.budgie/.WhisperAccessibility"))
        assertFalse(listed("io.github.oorgalorg.budgie/WhisperAccessibilityService"))
    }

    @Test fun `names are compared as they are`() {
        assertFalse(listed("IO.GITHUB.OORGALORG.BUDGIE/.WhisperAccessibilityService"))
        assertFalse(listed("io.github.oorgalorg.budgie/.whisperaccessibilityservice"))
    }

    @Test fun `the test build's package with the main build's class name`() {
        val testPkg = "io.github.oorgalorg.budgie.test"
        assertTrue(listed("$testPkg/$cls", packageName = testPkg))
        // The short form would name a class in the test package, which doesn't exist.
        assertFalse(listed("$testPkg/.WhisperAccessibilityService", packageName = testPkg))
        assertFalse(listed("$pkg/$cls", packageName = testPkg))
    }

    @Test fun `one entry among several`() {
        val others = "com.google.android.marvin.talkback/com.google.android.marvin.talkback.TalkBackService"
        val password = "com.example.passwords/.AutofillService"
        assertTrue(listed("$others:$pkg/.WhisperAccessibilityService:$password"))
        assertTrue(listed("$others:$pkg/$cls"))
        assertTrue(listed("$pkg/$cls:$others"))
        assertFalse(listed("$others:$password"))
    }

    @Test fun `empty entries and broken entries are skipped`() {
        assertTrue(listed("::$pkg/.WhisperAccessibilityService::"))
        assertFalse(listed(":::"))
        assertFalse(listed("$pkg"))
        assertFalse(listed("$pkg/"))
        assertFalse(listed("/$cls"))
        assertFalse(listed("/"))
        assertFalse(listed("$cls"))
    }

    @Test fun `only the first slash splits an entry`() {
        assertFalse(listed("$pkg/$cls/extra"))
        assertFalse(listed("$pkg/.WhisperAccessibilityService/x"))
    }

    @Test fun `no setting lists nothing`() {
        assertFalse(listed(null))
        assertFalse(listed(""))
    }
}
