package io.github.freew_w.fischdroid.update

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class VersionNameTest {
    @Test
    fun tagsCompareOnNumericComponents() {
        assertTrue(VersionName.isNewer("v1.5.0", "1.4"))
        assertTrue(VersionName.isNewer("v1.10.0", "1.9.0"))
        assertFalse(VersionName.isNewer("v1.4.0", "1.4"))
        assertFalse(VersionName.isNewer("v1.3.9", "1.4"))
    }

    @Test
    fun missingTrailingComponentsAreZero() {
        assertFalse(VersionName.isNewer("v1.4", "1.4.0"))
        assertTrue(VersionName.isNewer("1.4.1", "1.4"))
        assertTrue(VersionName.isNewer("v2", "1.9.9"))
    }

    @Test
    fun suffixesAndUnparseableNamesNeverLookNewer() {
        assertFalse(VersionName.isNewer("v1.5.0-beta", "1.4"))
        assertFalse(VersionName.isNewer("nightly", "1.4"))
        assertFalse(VersionName.isNewer("v1.5.0", ""))
    }
}
