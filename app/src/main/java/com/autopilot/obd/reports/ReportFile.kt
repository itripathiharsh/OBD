package com.autopilot.obd.reports

import java.io.File

/** A generated report ready to be shared via FileProvider. */
data class ReportFile(
    val file: File,
    val mimeType: String,
    val displayName: String,
) {
    val sizeBytes: Long get() = file.length()
}
