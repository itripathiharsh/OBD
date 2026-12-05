package com.autopilot.obd.core.permissions

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.content.ContextCompat
import com.autopilot.obd.core.common.ConnectionMode

/**
 * Central description of every runtime permission the app may need.
 *
 * We request the minimum: Bluetooth scanning/connecting for adapters, plus legacy location only on
 * Android 11 and below (where the platform requires it to discover BT devices). Wi-Fi is requested
 * only for the TCP transport, and USB access is granted per-device by the OS.
 */
enum class AppPermission(
    val manifestName: String,
    val title: String,
    val rationale: String,
    val minSdk: Int = 26,
    val maxSdk: Int = Int.MAX_VALUE,
) {
    BLUETOOTH_CONNECT(
        Manifest.permission.BLUETOOTH_CONNECT,
        "Bluetooth connection",
        "Required to talk to your ELM327 Bluetooth adapter.",
        minSdk = Build.VERSION_CODES.S,
    ),
    BLUETOOTH_SCAN(
        Manifest.permission.BLUETOOTH_SCAN,
        "Bluetooth scanning",
        "Required to find nearby OBD-II adapters. We never use Bluetooth to infer location.",
        minSdk = Build.VERSION_CODES.S,
    ),
    FINE_LOCATION(
        Manifest.permission.ACCESS_FINE_LOCATION,
        "Location (legacy Bluetooth)",
        "On Android 11 and older, Android requires location to discover Bluetooth devices. Your location is never stored or uploaded.",
        maxSdk = Build.VERSION_CODES.R,
    ),
    NEARBY_WIFI_DEVICES(
        Manifest.permission.NEARBY_WIFI_DEVICES,
        "Nearby Wi-Fi",
        "Required on Android 13+ to join a Wi-Fi OBD-II adapter's access point.",
        minSdk = Build.VERSION_CODES.TIRAMISU,
    ),
    ACCESS_WIFI_STATE(
        Manifest.permission.ACCESS_WIFI_STATE,
        "Wi-Fi state",
        "Used to detect whether you are already joined to your Wi-Fi adapter's network.",
    ),
}

object PermissionHelper {

    fun requiredFor(mode: ConnectionMode): List<AppPermission> = when (mode) {
        ConnectionMode.BLUETOOTH_CLASSIC, ConnectionMode.BLE -> buildList {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                add(AppPermission.BLUETOOTH_SCAN)
                add(AppPermission.BLUETOOTH_CONNECT)
            } else {
                add(AppPermission.FINE_LOCATION)
            }
        }
        ConnectionMode.WIFI -> buildList {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) add(AppPermission.NEARBY_WIFI_DEVICES)
            add(AppPermission.ACCESS_WIFI_STATE)
        }
        ConnectionMode.USB, ConnectionMode.DEMO -> emptyList()
    }

    fun isApplicable(permission: AppPermission): Boolean =
        Build.VERSION.SDK_INT in permission.minSdk..permission.maxSdk

    fun isGranted(context: Context, permission: AppPermission): Boolean =
        !isApplicable(permission) ||
            ContextCompat.checkSelfPermission(context, permission.manifestName) == PackageManager.PERMISSION_GRANTED

    fun missingFor(context: Context, mode: ConnectionMode): List<AppPermission> =
        requiredFor(mode).filterNot { isGranted(context, it) }
}
