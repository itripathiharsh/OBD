package com.autopilot.obd.ui.components

import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.addPathNodes
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp

/**
 * A small set of 24dp outline icons drawn as strokes, so the app has a consistent, crisp icon style
 * without pulling in the large extended icon library.
 */
object AppIcons {
    private fun icon(name: String, vararg paths: String): ImageVector {
        val builder = ImageVector.Builder(
            name = name,
            defaultWidth = 24.dp,
            defaultHeight = 24.dp,
            viewportWidth = 24f,
            viewportHeight = 24f,
        )
        paths.forEach { d ->
            builder.addPath(
                pathData = addPathNodes(d),
                stroke = SolidColor(Color.Black),
                strokeLineWidth = 1.8f,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round,
            )
        }
        return builder.build()
    }

    val Home = icon("home", "M4 11 L12 4 L20 11 V19 A1 1 0 0 1 19 20 H5 A1 1 0 0 1 4 19 Z", "M10 20 V14 H14 V20")
    val Pulse = icon("pulse", "M3 12 H7 L9.5 5 L14.5 19 L17 12 H21")
    val Shield = icon(
        "shield",
        "M12 3 L19.5 6 V11.5 C19.5 16 16.3 19.5 12 21 C7.7 19.5 4.5 16 4.5 11.5 V6 Z",
        "M12 8.5 V12.5",
        "M12 15.8 V15.9",
    )
    val Clock = icon("clock", "M12 3 A9 9 0 1 1 11.99 3 Z", "M12 7.5 V12 L15 14")
    val Sliders = icon(
        "sliders",
        "M4 7 H12", "M16 7 H20", "M4 17 H8", "M12 17 H20",
        "M14 7 m-2 0 a2 2 0 1 0 4 0 a2 2 0 1 0 -4 0",
        "M10 17 m-2 0 a2 2 0 1 0 4 0 a2 2 0 1 0 -4 0",
    )
    val Back = icon("back", "M15 5 L8 12 L15 19")
    val Chevron = icon("chevron", "M9 5 L16 12 L9 19")
    val Bolt = icon("bolt", "M13 3 L5 13.5 H11 L10 21 L19 10 H13 Z")
    val Search = icon("search", "M11 4 a7 7 0 1 0 0.01 0 Z", "M16.2 16.2 L20.5 20.5")
    val Share = icon("share", "M12 15 V4", "M8 8 L12 4 L16 8", "M5 13 V19 A1 1 0 0 0 6 20 H18 A1 1 0 0 0 19 19 V13")
    val Check = icon("check", "M5 12.5 L10 17.5 L19 7")
    val Alert = icon("alert", "M12 4 L21 19.5 H3 Z", "M12 10 V14", "M12 16.8 V16.9")
    val Plug = icon("plug", "M9 3 V8", "M15 3 V8", "M6 8 H18 V12 A6 6 0 0 1 6 12 Z", "M12 18 V21")
    val Engine = icon(
        "engine",
        "M4 10 H6 V8 H10 V6 H14 V8 H17 V11 H20 V16 H17 V18 H8 L6 16 H4 Z",
    )
    val Fuel = icon("fuel", "M5 20 V5 A1 1 0 0 1 6 4 H13 A1 1 0 0 1 14 5 V20 Z", "M5 20 H14", "M14 9 H17 A1 1 0 0 1 18 10 V16 A1.5 1.5 0 0 0 21 16 V8 L18 5")
    val Battery = icon("battery", "M3 8 H19 V16 H3 Z", "M21 11 V13", "M7 11 V13")
    val Leaf = icon("leaf", "M5 19 C5 10 10 5 19 5 C19 14 14 19 5 19 Z", "M5 19 L12 12")
    val Car = icon("car", "M4 15 V11 L6 7 H18 L20 11 V15 Z", "M4 15 V18 H7 V15", "M17 15 V18 H20 V15", "M4 11 H20")
    val Doc = icon("doc", "M7 3 H14 L19 8 V20 A1 1 0 0 1 18 21 H7 A1 1 0 0 1 6 20 V4 A1 1 0 0 1 7 3 Z", "M14 3 V8 H19", "M9 13 H16", "M9 17 H14")
    val Trash = icon("trash", "M5 7 H19", "M9 7 V4 H15 V7", "M7 7 L8 20 H16 L17 7")
    val Refresh = icon("refresh", "M19 12 A7 7 0 1 1 16.5 6.7", "M19 4 V8 H15")
    val Wifi = icon("wifi", "M4 9.5 C8.5 5.5 15.5 5.5 20 9.5", "M7 13 C10 10.5 14 10.5 17 13", "M12 17 V17.1")
    val Bluetooth = icon("bluetooth", "M7 7.5 L17 16.5 L12 21 V3 L17 7.5 L7 16.5")
    val Usb = icon("usb", "M12 3 V17", "M9 6 L12 3 L15 6", "M12 13 L7 10 V8", "M12 15 L17 12 V10", "M12 19 m-2 0 a2 2 0 1 0 4 0 a2 2 0 1 0 -4 0")
    val Play = icon("play", "M7 4.5 L19 12 L7 19.5 Z")
    val Stop = icon("stop", "M6 6 H18 V18 H6 Z")
    val Info = icon("info", "M12 3 A9 9 0 1 1 11.99 3 Z", "M12 11 V16.5", "M12 7.8 V7.9")
    val Chart = icon("chart", "M4 20 H20", "M7 16 V12", "M12 16 V6", "M17 16 V9")
    val Grid = icon("grid", "M4 4 H10 V10 H4 Z", "M14 4 H20 V10 H14 Z", "M4 14 H10 V20 H4 Z", "M14 14 H20 V20 H14 Z")
    val Record = icon("record", "M12 3 A9 9 0 1 1 11.99 3 Z", "M12 8.5 A3.5 3.5 0 1 1 11.99 8.5 Z")
    val Gauge = icon("gauge", "M4 17 A8 8 0 1 1 20 17", "M12 13 L16 8.5", "M12 13 V13.1")
    val Cpu = icon("cpu", "M7 7 H17 V17 H7 Z", "M10 10 H14 V14 H10 Z", "M10 3 V7", "M14 3 V7", "M10 17 V21", "M14 17 V21", "M3 10 H7", "M3 14 H7", "M17 10 H21", "M17 14 H21")
    val Thermo = icon("thermo", "M10 14 V5 A2 2 0 0 1 14 5 V14 A4 4 0 1 1 10 14 Z", "M12 9 V16")
    val Pin = icon("pin", "M9 4 H15 L14 10 L17 13 H7 L10 10 Z", "M12 13 V20")
}
