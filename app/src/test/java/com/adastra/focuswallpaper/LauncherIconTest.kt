package com.adastra.focuswallpaper

import android.graphics.drawable.AdaptiveIconDrawable
import android.graphics.drawable.VectorDrawable
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class LauncherIconTest {
    @Test fun androidWithoutThemedIconsLoadsBothAdaptiveLayers() {
        val app = RuntimeEnvironment.getApplication()
        assertEquals(R.mipmap.ic_launcher, app.applicationInfo.icon)
        val icon = app.getDrawable(app.applicationInfo.icon) as AdaptiveIconDrawable
        assertTrue(icon.background is VectorDrawable)
        assertTrue(icon.foreground is VectorDrawable)
    }
}
