package com.mrfeng.kivotoschat

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import org.json.JSONObject

internal enum class AppThemeMode(val storageValue: String, val title: String) {
    FOLLOW_SYSTEM("follow-system", "跟随系统"),
    LIGHT("light", "浅色"),
    DARK("dark", "深色")
}

internal data class AppPreferenceBackup(
    val theme: AppThemeMode,
    val onlineProactive: Boolean,
    val onlineGroup: Boolean,
    val backgroundOnlineProactive: Boolean = false
) {
    fun json() = JSONObject().put("theme", theme.storageValue).put("onlineProactive", onlineProactive)
        .put("onlineGroup", onlineGroup).put("backgroundOnlineProactive", backgroundOnlineProactive)
}

internal fun readAppPreferenceBackup(value: JSONObject): AppPreferenceBackup? {
    val theme = AppThemeMode.values().firstOrNull { it.storageValue == value.optString("theme") } ?: return null
    return AppPreferenceBackup(theme, value.opt("onlineProactive") as? Boolean ?: return null,
        value.opt("onlineGroup") as? Boolean ?: return null,
        value.opt("backgroundOnlineProactive") as? Boolean ?: false)
}

/** Observable device-local preferences shared by settings and schedulers. */
internal class AppPreferences private constructor(context: Context) {
    private val store = context.applicationContext.getSharedPreferences("app-preferences-v1", Context.MODE_PRIVATE)

    var intensity by mutableStateOf(store.getString("usage_intensity","pro") ?: "pro")
        private set
    val allowsProactive get()=intensity!="base"
    fun setUsageIntensity(value:String,hosted:Collection<String>){
        require(value in setOf("base","plus","pro"))
        store.edit().putString("usage_intensity",value)
            .putStringSet("intensity_receipts",pendingIntensityHosts()+hosted).apply()
        intensity=value
    }
    fun pendingIntensityHosts():Set<String> = store.getStringSet("intensity_receipts",emptySet()).orEmpty().toSet()
    fun acknowledgeIntensity(id:String){store.edit().putStringSet("intensity_receipts",pendingIntensityHosts()-id).apply()}

    var themeMode by mutableStateOf(
        AppThemeMode.values().firstOrNull { it.storageValue == store.getString("theme_mode", null) }
            ?: AppThemeMode.FOLLOW_SYSTEM
    )
        private set
    var onlineProactiveEnabled by mutableStateOf(store.getBoolean("online_proactive_enabled", true))
        private set
    var backgroundOnlineProactiveEnabled by mutableStateOf(store.getBoolean("background_online_proactive", false))
        private set
    var onlineGroupLowIntensityEnabled by mutableStateOf(store.getBoolean("online_group_low_intensity_enabled", true))
        private set

    var stageReading by mutableStateOf(StageReading(
        store.getInt("stage_length",1).coerceIn(0,2),store.getInt("stage_speed",1).coerceIn(0,2),store.getInt("stage_size",1).coerceIn(0,2),store.getInt("stage_prefetch",10).coerceIn(0,30),
        store.getInt("stage_min",stageLengths[store.getInt("stage_length",1).coerceIn(0,2)].first).coerceIn(3,60),
        store.getInt("stage_max",stageLengths[store.getInt("stage_length",1).coerceIn(0,2)].last).coerceIn(3,60),
        store.getBoolean("stage_flash",false),store.getInt("stage_reveal",1).coerceIn(0,3),narrativePreset(store.getString("stage_narrative","natural").orEmpty()).id))
        private set
    fun updateStageReading(value:StageReading){
        require(narrativePreset(value.narrative).id==value.narrative)
        require(value.reveal in 0..3 && value.length in 0..2 && value.speed in 0..2 && value.size in 0..2 && value.prefetch in 0..30 && value.minLines in 3..value.maxLines && value.maxLines<=60)
        store.edit().putInt("stage_length",value.length).putInt("stage_speed",value.speed).putInt("stage_size",value.size).putInt("stage_prefetch",value.prefetch).putInt("stage_min",value.minLines).putInt("stage_max",value.maxLines).putBoolean("stage_flash",value.flash).putInt("stage_reveal",value.reveal).putString("stage_narrative",value.narrative).apply()
        stageReading=value
    }

    fun updateThemeMode(mode: AppThemeMode) {
        store.edit().putString("theme_mode", mode.storageValue).apply()
        themeMode = mode
    }

    fun updateOnlineProactiveEnabled(enabled: Boolean) {
        store.edit().putBoolean("online_proactive_enabled", enabled).apply()
        onlineProactiveEnabled = enabled
    }

    fun updateBackgroundOnlineProactive(enabled: Boolean) {
        store.edit().putBoolean("background_online_proactive", enabled).apply()
        backgroundOnlineProactiveEnabled = enabled
    }

    fun updateOnlineGroupLowIntensityEnabled(enabled: Boolean) {
        store.edit().putBoolean("online_group_low_intensity_enabled", enabled).apply()
        onlineGroupLowIntensityEnabled = enabled
    }

    fun backup() = AppPreferenceBackup(themeMode, onlineProactiveEnabled, onlineGroupLowIntensityEnabled,
        backgroundOnlineProactiveEnabled)

    fun restoreBackup(value: AppPreferenceBackup) {
        store.edit().putString("theme_mode", value.theme.storageValue)
            .putBoolean("online_proactive_enabled", value.onlineProactive)
            .putBoolean("online_group_low_intensity_enabled", value.onlineGroup)
            .putBoolean("background_online_proactive", value.backgroundOnlineProactive).apply()
        themeMode = value.theme
        onlineProactiveEnabled = value.onlineProactive
        onlineGroupLowIntensityEnabled = value.onlineGroup
        backgroundOnlineProactiveEnabled = value.backgroundOnlineProactive
    }

    companion object {
        @Volatile private var instance: AppPreferences? = null

        /** Shared observable state for the Activity, settings pages, and foreground checks. */
        fun get(context: Context): AppPreferences = instance ?: synchronized(this) {
            instance ?: AppPreferences(context).also { instance = it }
        }
    }
}
