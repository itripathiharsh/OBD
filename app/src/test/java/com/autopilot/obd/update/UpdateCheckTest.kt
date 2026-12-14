package com.autopilot.obd.update

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE, sdk = [33])
class UpdateCheckTest {
    @Test fun anOfflineCheckDoesNotDelayTheNextOne() = runBlocking { // B78
        val context: Context = ApplicationProvider.getApplicationContext()
        val real = AppUpdater.fetch
        try {
            AppUpdater.fetch = { error("offline") }
            AppUpdater.checkAutomatically(context)
            AppUpdater.fetch = { UpdateInfo("99.0.0", "v99.0.0", "", "https://x/a.apk", 1, "") }
            AppUpdater.checkAutomatically(context)
            assertTrue(AppUpdater.state.value is UpdateState.Available)
            AppUpdater.dismiss()
            AppUpdater.fetch = { null }
            AppUpdater.check(context, manual = false)
            AppUpdater.fetch = { error("a recent successful check must not ask GitHub again") }
            AppUpdater.checkAutomatically(context)
            assertEquals(UpdateState.Idle, AppUpdater.state.value)
            // A last check of over an hour ago, or a clock that was set back, asks again.
            val prefs = context.getSharedPreferences("app_update", Context.MODE_PRIVATE)
            for (at in listOf(System.currentTimeMillis() - 61 * 60_000L, System.currentTimeMillis() + 86_400_000L)) {
                prefs.edit().putLong("lastCheck", at).apply()
                AppUpdater.forgetPostponed()
                AppUpdater.fetch = { UpdateInfo("99.0.0", "v99.0.0", "", "https://x/a.apk", 1, "") }
                AppUpdater.checkAutomatically(context)
                assertTrue(AppUpdater.state.value is UpdateState.Available)
                AppUpdater.dismiss()
            }
            AppUpdater.checkAutomatically(context)
            assertEquals("\"Later\" is respected while the app stays open", UpdateState.Idle, AppUpdater.state.value)
            AppUpdater.check(context, manual = true)
            assertTrue("a check by hand still shows it", AppUpdater.state.value is UpdateState.Available)
            AppUpdater.dismiss()
            AppUpdater.forgetPostponed()
            AppUpdater.checkAutomatically(context)
            assertTrue("offered again after a new start", AppUpdater.state.value is UpdateState.Available)
        } finally {
            AppUpdater.fetch = real
            AppUpdater.dismiss()
        }
    }
}
