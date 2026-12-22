package com.pcconnect.android.data

import android.content.Context
import android.content.SharedPreferences
import com.pcconnect.android.model.CustomShortcut
import com.pcconnect.android.model.PcHost
import com.pcconnect.android.model.ProtocolDefaults
import com.pcconnect.android.model.TransportKind
import com.pcconnect.android.model.WindowsKeyCatalog
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

enum class ThemeMode(val label: String) {
    SYSTEM("Follow System"),
    LIGHT("Light"),
    DARK("Dark"),
}

enum class ThemeStyle(val label: String, val tagline: String) {
    NEON_TECH("Neon Tech", "Cyan & Electric"),
    EMERALD_PULSE("Emerald", "Mint & Forest"),
    SUNSET_CORAL("Sunset", "Coral & Amber"),
    ROYAL_VIOLET("Violet", "Amethyst & Indigo"),
    AMBER_GOLD("Amber", "Gold & Slate"),
    CRIMSON_ROSE("Crimson", "Ruby & Rose"),
    MONOCHROME_PRO("Graphite", "Minimal Slate"),
}

enum class StreamQualityPreset(
    val label: String,
    val maxWidth: Int,
    val jpegQuality: Int,
    val targetFps: Int,
) {
    BATTERY_SAVER("Battery", 800, 45, 6),
    SAVER("Saver", 960, 48, 12),
    BALANCED("Balanced", 1440, 65, 16),
    SHARP("Sharp", 1920, 80, 22),
}

interface PcHostRepository {
    fun loadHosts(): List<PcHost>
    fun saveHosts(hosts: List<PcHost>)
    fun loadOrCreateDeviceId(): String
}

interface ThemePreferenceRepository {
    fun loadThemeMode(): ThemeMode
    fun saveThemeMode(mode: ThemeMode)
    fun loadThemeStyle(): ThemeStyle = ThemeStyle.NEON_TECH
    fun saveThemeStyle(style: ThemeStyle) = Unit
    fun loadNotificationsEnabled(): Boolean = true
    fun saveNotificationsEnabled(enabled: Boolean) = Unit
    fun loadCompactLayout(): Boolean = false
    fun saveCompactLayout(enabled: Boolean) = Unit
    fun loadAutoOpenSession(): Boolean = true
    fun saveAutoOpenSession(enabled: Boolean) = Unit
    fun loadCustomShortcuts(): List<CustomShortcut> = WindowsKeyCatalog.defaultCustomShortcuts
    fun saveCustomShortcuts(shortcuts: List<CustomShortcut>) = Unit
    fun loadStreamQuality(): StreamQualityPreset = StreamQualityPreset.BALANCED
    fun saveStreamQuality(preset: StreamQualityPreset) = Unit
    fun loadHasSeenWalkthrough(): Boolean = true
    fun saveHasSeenWalkthrough(seen: Boolean) = Unit
    fun loadExperimentalLandscape(): Boolean = true
    fun saveExperimentalLandscape(enabled: Boolean) = Unit
    fun loadExperimentalDirectTouchZoom(): Boolean = true
    fun saveExperimentalDirectTouchZoom(enabled: Boolean) = Unit
    fun loadKeepScreenAwake(): Boolean = true
    fun saveKeepScreenAwake(enabled: Boolean) = Unit
    fun loadConfirmOnLeave(): Boolean = true
    fun saveConfirmOnLeave(enabled: Boolean) = Unit
    fun loadUpdateRepo(): String = DEFAULT_UPDATE_REPO
    fun saveUpdateRepo(repo: String) = Unit

    companion object {
        const val DEFAULT_UPDATE_REPO = "1149CipherX/PC-Connect"
    }
}

/** Local-only persistence for saved endpoints, pinned host identities, and UI/stream preferences. */
class SharedPreferencesPcHostRepository(context: Context) :
    PcHostRepository,
    ThemePreferenceRepository {

    private val preferences: SharedPreferences = context.getSharedPreferences(
        PREFERENCES_NAME,
        Context.MODE_PRIVATE,
    )

    override fun loadHosts(): List<PcHost> {
        val serialized = preferences.getString(KEY_HOSTS, null) ?: return emptyList()
        return try {
            val items = JSONArray(serialized)
            val seenIds = HashSet<String>()
            buildList {
                for (index in 0 until items.length()) {
                    val item = items.optJSONObject(index) ?: continue
                    val id = item.optString("id").trim().takeIf(String::isNotBlank) ?: continue
                    if (!seenIds.add(id)) continue
                    val name = item.optString("name").trim().takeIf(String::isNotBlank) ?: continue
                    val address = item.optString("address").trim().takeIf(String::isNotBlank) ?: continue
                    val port = if (item.isNull("port")) {
                        null
                    } else {
                        item.optInt("port", -1).takeIf { it in 1..65535 } ?: continue
                    }
                    val hostId = item.optString("hostId").trim().takeIf(String::isNotBlank)
                    val mediaPort = item.optInt("mediaPort", ProtocolDefaults.MEDIA_PORT)
                        .takeIf { it in 1..65535 } ?: ProtocolDefaults.MEDIA_PORT
                    val certSha256 = item.optString("certSha256").trim().takeIf(String::isNotBlank)
                    val authToken = item.optString("authToken").trim().takeIf(String::isNotBlank)
                    val transportRaw = item.optString("transport", "WIFI")
                    val transport = TransportKind.entries.firstOrNull { it.name == transportRaw } ?: TransportKind.WIFI
                    val btAddr = item.optString("bluetoothAddress").trim().takeIf(String::isNotBlank)

                    add(
                        PcHost(
                            id = id,
                            name = name,
                            address = address,
                            port = port,
                            hostId = hostId,
                            mediaPort = mediaPort,
                            certSha256 = certSha256,
                            authToken = authToken,
                            transport = transport,
                            bluetoothAddress = btAddr,
                        ),
                    )
                }
            }
        } catch (_: Exception) {
            emptyList()
        }
    }

    override fun saveHosts(hosts: List<PcHost>) {
        val array = JSONArray()
        hosts.forEach { host ->
            array.put(
                JSONObject()
                    .put("id", host.id)
                    .put("name", host.name)
                    .put("address", host.address)
                    .put("port", host.port ?: JSONObject.NULL)
                    .put("hostId", host.hostId ?: JSONObject.NULL)
                    .put("mediaPort", host.mediaPort)
                    .put("certSha256", host.certSha256 ?: JSONObject.NULL)
                    .put("authToken", host.authToken ?: JSONObject.NULL)
                    .put("transport", host.transport.name)
                    .put("bluetoothAddress", host.bluetoothAddress ?: JSONObject.NULL),
            )
        }
        preferences.edit().putString(KEY_HOSTS, array.toString()).apply()
    }

    override fun loadOrCreateDeviceId(): String {
        val existing = preferences.getString(KEY_DEVICE_ID, null)?.trim()
        if (!existing.isNullOrBlank()) {
            return existing
        }
        val created = UUID.randomUUID().toString()
        preferences.edit().putString(KEY_DEVICE_ID, created).apply()
        return created
    }

    override fun loadThemeMode(): ThemeMode {
        val raw = preferences.getString(KEY_THEME_MODE, null) ?: return ThemeMode.SYSTEM
        return ThemeMode.entries.firstOrNull { it.name == raw } ?: ThemeMode.SYSTEM
    }

    override fun saveThemeMode(mode: ThemeMode) {
        preferences.edit().putString(KEY_THEME_MODE, mode.name).apply()
    }

    override fun loadThemeStyle(): ThemeStyle {
        val raw = preferences.getString(KEY_THEME_STYLE, null) ?: return ThemeStyle.NEON_TECH
        return ThemeStyle.entries.firstOrNull { it.name == raw } ?: ThemeStyle.NEON_TECH
    }

    override fun saveThemeStyle(style: ThemeStyle) {
        preferences.edit().putString(KEY_THEME_STYLE, style.name).apply()
    }

    override fun loadNotificationsEnabled(): Boolean =
        preferences.getBoolean(KEY_NOTIFICATIONS_ENABLED, true)

    override fun saveNotificationsEnabled(enabled: Boolean) {
        preferences.edit().putBoolean(KEY_NOTIFICATIONS_ENABLED, enabled).apply()
    }

    override fun loadCompactLayout(): Boolean =
        preferences.getBoolean(KEY_COMPACT_LAYOUT, false)

    override fun saveCompactLayout(enabled: Boolean) {
        preferences.edit().putBoolean(KEY_COMPACT_LAYOUT, enabled).apply()
    }

    override fun loadAutoOpenSession(): Boolean =
        preferences.getBoolean(KEY_AUTO_OPEN_SESSION, true)

    override fun saveAutoOpenSession(enabled: Boolean) {
        preferences.edit().putBoolean(KEY_AUTO_OPEN_SESSION, enabled).apply()
    }

    override fun loadCustomShortcuts(): List<CustomShortcut> {
        val raw = preferences.getString(KEY_CUSTOM_SHORTCUTS, null)
            ?: return WindowsKeyCatalog.defaultCustomShortcuts
        return try {
            val array = JSONArray(raw)
            buildList {
                for (i in 0 until array.length()) {
                    val item = array.optJSONObject(i) ?: continue
                    val id = item.optString("id").trim().takeIf(String::isNotBlank) ?: continue
                    val label = item.optString("label").trim().takeIf(String::isNotBlank) ?: continue
                    val keyCode = item.optInt("keyCode", -1).takeIf { it in 1..254 } ?: continue
                    val keyName = item.optString("keyName").trim().ifBlank { "Key" }
                    add(
                        CustomShortcut(
                            id = id,
                            label = label,
                            keyCode = keyCode,
                            keyName = keyName,
                            ctrl = item.optBoolean("ctrl", false),
                            alt = item.optBoolean("alt", false),
                            shift = item.optBoolean("shift", false),
                            meta = item.optBoolean("meta", false),
                        ),
                    )
                }
            }
        } catch (_: Exception) {
            WindowsKeyCatalog.defaultCustomShortcuts
        }
    }

    override fun saveCustomShortcuts(shortcuts: List<CustomShortcut>) {
        val array = JSONArray()
        shortcuts.forEach { s ->
            array.put(
                JSONObject()
                    .put("id", s.id)
                    .put("label", s.label)
                    .put("keyCode", s.keyCode)
                    .put("keyName", s.keyName)
                    .put("ctrl", s.ctrl)
                    .put("alt", s.alt)
                    .put("shift", s.shift)
                    .put("meta", s.meta),
            )
        }
        preferences.edit().putString(KEY_CUSTOM_SHORTCUTS, array.toString()).apply()
    }

    override fun loadStreamQuality(): StreamQualityPreset {
        val raw = preferences.getString(KEY_STREAM_QUALITY, null) ?: return StreamQualityPreset.BALANCED
        return StreamQualityPreset.entries.firstOrNull { it.name == raw } ?: StreamQualityPreset.BALANCED
    }

    override fun saveStreamQuality(preset: StreamQualityPreset) {
        preferences.edit().putString(KEY_STREAM_QUALITY, preset.name).apply()
    }

    override fun loadHasSeenWalkthrough(): Boolean =
        preferences.getBoolean(KEY_HAS_SEEN_WALKTHROUGH, false)

    override fun saveHasSeenWalkthrough(seen: Boolean) {
        preferences.edit().putBoolean(KEY_HAS_SEEN_WALKTHROUGH, seen).apply()
    }

    override fun loadExperimentalLandscape(): Boolean =
        preferences.getBoolean(KEY_EXP_LANDSCAPE, true)

    override fun saveExperimentalLandscape(enabled: Boolean) {
        preferences.edit().putBoolean(KEY_EXP_LANDSCAPE, enabled).apply()
    }

    override fun loadExperimentalDirectTouchZoom(): Boolean =
        preferences.getBoolean(KEY_EXP_DIRECT_TOUCH_ZOOM, true)

    override fun saveExperimentalDirectTouchZoom(enabled: Boolean) {
        preferences.edit().putBoolean(KEY_EXP_DIRECT_TOUCH_ZOOM, enabled).apply()
    }

    override fun loadKeepScreenAwake(): Boolean =
        preferences.getBoolean(KEY_KEEP_SCREEN_AWAKE, true)

    override fun saveKeepScreenAwake(enabled: Boolean) {
        preferences.edit().putBoolean(KEY_KEEP_SCREEN_AWAKE, enabled).apply()
    }

    override fun loadConfirmOnLeave(): Boolean =
        preferences.getBoolean(KEY_CONFIRM_ON_LEAVE, true)

    override fun saveConfirmOnLeave(enabled: Boolean) {
        preferences.edit().putBoolean(KEY_CONFIRM_ON_LEAVE, enabled).apply()
    }

    override fun loadUpdateRepo(): String =
        preferences.getString(KEY_UPDATE_REPO, null)?.takeIf { it.isNotBlank() }
            ?: ThemePreferenceRepository.DEFAULT_UPDATE_REPO

    override fun saveUpdateRepo(repo: String) {
        val cleaned = repo.trim().ifBlank { ThemePreferenceRepository.DEFAULT_UPDATE_REPO }
        preferences.edit().putString(KEY_UPDATE_REPO, cleaned).apply()
    }

    private companion object {
        const val PREFERENCES_NAME = "pc_connect_hosts"
        const val KEY_HOSTS = "saved_hosts"
        const val KEY_DEVICE_ID = "device_id"
        const val KEY_THEME_MODE = "theme_mode"
        const val KEY_THEME_STYLE = "theme_style"
        const val KEY_NOTIFICATIONS_ENABLED = "notifications_enabled"
        const val KEY_COMPACT_LAYOUT = "compact_layout"
        const val KEY_AUTO_OPEN_SESSION = "auto_open_session"
        const val KEY_CUSTOM_SHORTCUTS = "custom_shortcuts"
        const val KEY_STREAM_QUALITY = "stream_quality"
        const val KEY_HAS_SEEN_WALKTHROUGH = "has_seen_walkthrough"
        const val KEY_EXP_LANDSCAPE = "exp_landscape"
        const val KEY_EXP_DIRECT_TOUCH_ZOOM = "exp_direct_touch_zoom"
        const val KEY_KEEP_SCREEN_AWAKE = "keep_screen_awake"
        const val KEY_CONFIRM_ON_LEAVE = "confirm_on_leave"
        const val KEY_UPDATE_REPO = "update_repo"
    }
}
