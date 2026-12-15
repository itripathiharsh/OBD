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
    /** Display name of the adapter used last (real adapters only). */
    val lastAdapterName: String? = null,
    /** Try the last adapter once when the app opens. */
    val connectOnOpen: Boolean = true,
    /** Record the GPS route of each trip. Off until the user turns it on: a route is personal data. */
    val recordRoute: Boolean = false,
    /** Gauges on the live dashboard, in order, as PID numbers. Empty means the built-in set. */
    val dashboardPids: List<Int> = emptyList(),
    /** App language: "" follows the phone, otherwise a language tag such as "hi". */
    val language: String = "",
    /** Use the phone's gyroscope and air-pressure sensor during trips (cornering, hills). */
    val phoneSensors: Boolean = true,
    /** Kinds of tip the voice stays quiet about ([com.autopilot.obd.coaching.CoachCategory] names). */
    val voiceMuted: Set<String> = emptySet(),
    /** Connect in the background when the phone joins the car's own Bluetooth. Off until the user picks the car. */
    val autoStart: Boolean = false,
    val autoStartDevice: String? = null,
    val autoStartDeviceName: String? = null,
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
            lastAdapterName = prefs[KEY_LAST_ADAPTER_NAME],
            connectOnOpen = prefs[KEY_CONNECT_ON_OPEN] ?: true,
            recordRoute = prefs[KEY_RECORD_ROUTE] ?: false,
            dashboardPids = prefs[KEY_DASHBOARD]?.split(',')?.mapNotNull { it.trim().toIntOrNull() }.orEmpty(),
            language = prefs[KEY_LANGUAGE] ?: "",
            phoneSensors = prefs[KEY_PHONE_SENSORS] ?: true,
            voiceMuted = prefs[KEY_VOICE_MUTED]?.split(',')?.filter { it.isNotBlank() }?.toSet().orEmpty(),
            autoStart = prefs[KEY_AUTO_START] ?: false,
            autoStartDevice = prefs[KEY_AUTO_START_DEVICE],
            autoStartDeviceName = prefs[KEY_AUTO_START_NAME],
        )
    }

    suspend fun setTheme(mode: ThemeMode) = edit { it[KEY_THEME] = mode.name }
    suspend fun setUnits(system: String) = edit { it[KEY_UNITS] = system }
    suspend fun setVerboseLogging(enabled: Boolean) = edit { it[KEY_VERBOSE] = enabled }
    suspend fun setKeepScreenOn(enabled: Boolean) = edit { it[KEY_KEEP_SCREEN_ON] = enabled }
    suspend fun setRetention(days: Int) = edit { it[KEY_RETENTION] = days.coerceIn(1, 365) }
    suspend fun setLastAdapter(id: String?, transport: String?, name: String? = null) = edit {
        if (id == null) it.remove(KEY_LAST_ADAPTER) else it[KEY_LAST_ADAPTER] = id
        if (transport == null) it.remove(KEY_LAST_TRANSPORT) else it[KEY_LAST_TRANSPORT] = transport
        if (name == null) it.remove(KEY_LAST_ADAPTER_NAME) else it[KEY_LAST_ADAPTER_NAME] = name
    }
    suspend fun setConnectOnOpen(on: Boolean) = edit { it[KEY_CONNECT_ON_OPEN] = on }
    suspend fun setRecordRoute(on: Boolean) = edit { it[KEY_RECORD_ROUTE] = on }
    suspend fun setDashboard(pids: List<Int>) = edit { it[KEY_DASHBOARD] = pids.joinToString(",") }
    suspend fun setLanguage(tag: String) = edit { it[KEY_LANGUAGE] = tag }
    suspend fun setPhoneSensors(on: Boolean) = edit { it[KEY_PHONE_SENSORS] = on }
    suspend fun setVoiceMuted(kinds: Set<String>) = edit { it[KEY_VOICE_MUTED] = kinds.sorted().joinToString(",") }
    /** [address] null keeps the chosen car; turning on without a car is refused by the caller. */
    suspend fun setAutoStart(on: Boolean, address: String? = null, name: String? = null) = edit {
        it[KEY_AUTO_START] = on
        if (address != null) {
            it[KEY_AUTO_START_DEVICE] = address
            if (name != null) it[KEY_AUTO_START_NAME] = name else it.remove(KEY_AUTO_START_NAME)
        }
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
        val KEY_LAST_ADAPTER_NAME = stringPreferencesKey("last_adapter_name")
        val KEY_CONNECT_ON_OPEN = booleanPreferencesKey("connect_on_open")
        val KEY_RECORD_ROUTE = booleanPreferencesKey("record_route")
        val KEY_DASHBOARD = stringPreferencesKey("dashboard_pids")
        val KEY_LANGUAGE = stringPreferencesKey("language")
        val KEY_PHONE_SENSORS = booleanPreferencesKey("phone_sensors")
        val KEY_VOICE_MUTED = stringPreferencesKey("voice_muted")
        val KEY_AUTO_START = booleanPreferencesKey("auto_start")
        val KEY_AUTO_START_DEVICE = stringPreferencesKey("auto_start_device")
        val KEY_AUTO_START_NAME = stringPreferencesKey("auto_start_device_name")
    }
}
