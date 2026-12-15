package com.autopilot.obd.core

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.autopilot.obd.core.logging.CrashReports
import com.autopilot.obd.core.logging.DiagnosticLog
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
@org.robolectric.annotation.Config(manifest = org.robolectric.annotation.Config.NONE, sdk = [33])
class CrashReportsTest {
    private val context: Context = ApplicationProvider.getApplicationContext()

    @Test fun crashIsWrittenOfferedOnceAndLeavesOutAdapterTraffic() {
        CrashReports.dir(context).deleteRecursively()
        DiagnosticLog.i("Session", "Connected")
        DiagnosticLog.verboseRawTraffic = true
        DiagnosticLog.raw('<', "49 02 01 4D 41 54 33")
        val f = CrashReports.write(context, "Crash", "java.lang.IllegalStateException: boom")
        val text = f.readText()
        assertTrue(text.contains("boom"))
        assertTrue(text.contains("Connected"))
        assertFalse(text.contains("49 02 01"))
        assertEquals(f, CrashReports.pending(context))
        CrashReports.markHandled(context, f)
        assertNull(CrashReports.pending(context))
        assertTrue("the shared file stays readable", f.exists())
        DiagnosticLog.verboseRawTraffic = false
    }

    @Test fun onlyTheNewestFiveAreKept() {
        CrashReports.dir(context).deleteRecursively()
        repeat(7) { CrashReports.write(context, "Crash", "n$it", atMs = 1_700_000_000_000L + it * 1000L).setLastModified(1_700_000_000_000L + it * 1000L) }
        assertEquals(5, CrashReports.dir(context).listFiles()!!.size)
    }
}
