package com.guitarcraft.app

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class UpdateNoticeTest {
    private fun release(tag: String, draft: Boolean = false, file: String = "GuitarCraft-$tag.apk") =
        """{"tag_name":"$tag","draft":$draft,"prerelease":${'-' in tag},"assets":[{"name":"$file"}]}"""

    private val list = listOf(
        release("v2.4.0-alpha.9"),
        release("v2.4.0-alpha.10"),
        release("v2.4.0-alpha.11", draft = true),
        release("v2.4.0-alpha.12", file = "guitarcraft.msi"),
        release("v2.3.0"),
        release("../../other"),
    ).joinToString(",", "[", "]")

    @Test
    fun preReleaseIsOfferedTheNewestPublishedOneWithAnApk() {
        assertEquals("2.4.0-alpha.10", newerAndroidRelease(list, "2.4.0-alpha.9"))
        assertNull(newerAndroidRelease(list, "2.4.0-alpha.10"))
        assertNull(newerAndroidRelease(list, "2.4.0-beta.1"))
        assertEquals("2.4.0", newerAndroidRelease("[${release("v2.4.0")}]", "2.4.0-beta.1"))
    }

    @Test
    fun stableIsOfferedStableOnlyAndLocalBuildsNothing() {
        assertEquals("2.3.0", newerAndroidRelease(list, "2.2.0"))
        assertNull(newerAndroidRelease(list, "2.3.0"))
        assertNull(newerAndroidRelease(list, "2.0.0-dev"))
    }
}
