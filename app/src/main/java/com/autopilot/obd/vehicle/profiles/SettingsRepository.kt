package com.autopilot.obd.vehicle.profiles

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

private val Context.settingsStore: DataStore<Preferences> by preferencesDataStore(name = "autopilot.preferences_pb")

enum class ThemeMode { SYSTEM, DARK, LIGHT, BLACK }

/**
 * User preferences. Everything is local; nothing leaves the device.
 */
data class AppSettings(
    val themeMode: ThemeMode = ThemeMode.LIGHT,
    val unitSystem: String = "METRIC",
    val verboseLogging: Boolean = false,
    val keepScreenOn: Boolean = true,
    val telemetryRetentionDays: Int = 30,
    val lastAdapterId: String? = null,
    val lastTransport: String? = null,
    val wifiHost: String = "192.168.0.10",
    val wifiPort: Int = 35000,
    val hapticsEnabled: Boolean = true,
    val lastVehicleId: Long = 0L,
    val onboardingComplete: Boolean = false,
    /** Look up the VIN in the free NHTSA database when the car is first identified. Opt-in: it sends the VIN off the phone. */
    val onlineSpecLookup: Boolean = false,
    val voiceCoaching: Boolean = false,
    val autoTrips: Boolean = true,
    /** Save the full sensor data of every automatic trip. */
    val recordTrips: Boolean = true,
    /** How many trip recordings to keep; older ones lose their sensor data, not their figures. */
    val tripRecordingsKept: Int = 30,
)

class SettingsRepository(private val context: Context) {

    val settings: Flow<AppSettings> = context.settingsStore.data.map { prefs ->
        AppSettings(
            themeMode = prefs[KEY_THEME]?.let { runCatching { ThemeMode.valueOf(it) }.getOrNull() } ?: ThemeMode.LIGHT,
            unitSystem = prefs[KEY_UNITS] ?: "METRIC",
            verboseLogging = prefs[KEY_VERBOSE] ?: false,
            keepScreenOn = prefs[KEY_KEEP_SCREEN_ON] ?: true,
            telemetryRetentionDays = prefs[KEY_RETENTION] ?: 30,
            lastAdapterId = prefs[KEY_LAST_ADAPTER],
            lastTransport = prefs[KEY_LAST_TRANSPORT],
            wifiHost = prefs[KEY_WIFI_HOST] ?: "192.168.0.10",
            wifiPort = prefs[KEY_WIFI_PORT] ?: 35000,
            hapticsEnabled = prefs[KEY_HAPTICS] ?: true,
            lastVehicleId = prefs[KEY_LAST_VEHICLE] ?: 0L,
            onboardingComplete = prefs[KEY_ONBOARDED] ?: false,
            onlineSpecLookup = prefs[KEY_ONLINE_SPECS] ?: false,
            voiceCoaching = prefs[KEY_VOICE] ?: false,
            autoTrips = prefs[KEY_AUTO_TRIPS] ?: true,
            recordTrips = prefs[KEY_RECORD_TRIPS] ?: true,
            tripRecordingsKept = prefs[KEY_TRIPS_KEPT] ?: 30,
        )
    }

    suspend fun setTheme(mode: ThemeMode) = edit { it[KEY_THEME] = mode.name }
    suspend fun setUnits(system: String) = edit { it[KEY_UNITS] = system }
    suspend fun setVerboseLogging(enabled: Boolean) = edit { it[KEY_VERBOSE] = enabled }
    suspend fun setKeepScreenOn(enabled: Boolean) = edit { it[KEY_KEEP_SCREEN_ON] = enabled }
    suspend fun setRetention(days: Int) = edit { it[KEY_RETENTION] = days.coerceIn(1, 365) }
    suspend fun setLastAdapter(id: String?, transport: String?) = edit {
        if (id == null) it.remove(KEY_LAST_ADAPTER) else it[KEY_LAST_ADAPTER] = id
        if (transport == null) it.remove(KEY_LAST_TRANSPORT) else it[KEY_LAST_TRANSPORT] = transport
    }
    suspend fun setWifi(host: String, port: Int) = edit {
        it[KEY_WIFI_HOST] = host
        it[KEY_WIFI_PORT] = port
    }
    suspend fun setHaptics(enabled: Boolean) = edit { it[KEY_HAPTICS] = enabled }
    suspend fun setLastVehicle(id: Long) = edit { it[KEY_LAST_VEHICLE] = id }
    suspend fun setOnboardingComplete(complete: Boolean) = edit { it[KEY_ONBOARDED] = complete }
    suspend fun setOnlineSpecLookup(enabled: Boolean) = edit { it[KEY_ONLINE_SPECS] = enabled }
    suspend fun setVoiceCoaching(enabled: Boolean) = edit { it[KEY_VOICE] = enabled }
    suspend fun setAutoTrips(enabled: Boolean) = edit { it[KEY_AUTO_TRIPS] = enabled }
    suspend fun setRecordTrips(enabled: Boolean) = edit { it[KEY_RECORD_TRIPS] = enabled }
    suspend fun setTripRecordingsKept(count: Int) = edit { it[KEY_TRIPS_KEPT] = count.coerceIn(5, 500) }

    private suspend fun edit(block: (androidx.datastore.preferences.core.MutablePreferences) -> Unit) {
        context.settingsStore.edit { block(it) }
    }

    private companion object {
        val KEY_THEME = stringPreferencesKey("theme")
        val KEY_UNITS = stringPreferencesKey("units")
        val KEY_VERBOSE = booleanPreferencesKey("verbose_logging")
        val KEY_KEEP_SCREEN_ON = booleanPreferencesKey("keep_screen_on")
        val KEY_RETENTION = intPreferencesKey("retention_days")
        val KEY_LAST_ADAPTER = stringPreferencesKey("last_adapter")
        val KEY_LAST_TRANSPORT = stringPreferencesKey("last_transport")
        val KEY_WIFI_HOST = stringPreferencesKey("wifi_host")
        val KEY_WIFI_PORT = intPreferencesKey("wifi_port")
        val KEY_HAPTICS = booleanPreferencesKey("haptics")
        val KEY_LAST_VEHICLE = longPreferencesKey("last_vehicle")
        val KEY_ONBOARDED = booleanPreferencesKey("onboarded")
        val KEY_ONLINE_SPECS = booleanPreferencesKey("online_spec_lookup")
        val KEY_VOICE = booleanPreferencesKey("voice_coaching")
        val KEY_AUTO_TRIPS = booleanPreferencesKey("auto_trips")
        val KEY_RECORD_TRIPS = booleanPreferencesKey("record_trips")
        val KEY_TRIPS_KEPT = intPreferencesKey("trip_recordings_kept")
    }
}
