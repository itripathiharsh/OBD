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
            AppUpdater.checkOnLaunch(context)
            AppUpdater.fetch = { UpdateInfo("99.0.0", "v99.0.0", "", "https://x/a.apk", 1, "") }
            AppUpdater.checkOnLaunch(context)
            assertTrue(AppUpdater.state.value is UpdateState.Available)
            AppUpdater.dismiss()
            AppUpdater.fetch = { null }
            AppUpdater.check(context, manual = false)
            AppUpdater.fetch = { error("a recent successful check must not ask GitHub again") }
            AppUpdater.checkOnLaunch(context)
            assertEquals(UpdateState.Idle, AppUpdater.state.value)
        } finally {
            AppUpdater.fetch = real
            AppUpdater.dismiss()
        }
    }
}
