package app.neatscan.data

import android.content.Context
import app.neatscan.core.ExportProfile
import app.neatscan.core.FillMode
import app.neatscan.core.Filter
import app.neatscan.core.PageSize
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

data class AppSettings(
    val defaultFilter: Filter = Filter.AUTO,
    val fill: FillMode = FillMode.SMART,
    val fillColor: Int = 0xFFFFFFFF.toInt(),
    /** Off by default: the user turns it on for the pages that need it. */
    val flatten: Boolean = false,
    val autoOrient: Boolean = true,
    val autoDeskew: Boolean = true,
    val autoCapture: Boolean = false,
    val pageSize: PageSize = PageSize.A4,
    val profile: ExportProfile = ExportProfile.SHARE,
    /** Long side of stored photos. Lower = faster and lighter on low-RAM phones. */
    val photoSize: Int = 3000,
    val shutterSound: Boolean = true,
    val idCardBorder: Boolean = true,
    /** 0 = off, 1 = on, 2 = auto (turns on in the dark) */
    val torchMode: Int = 2,
)

class Settings(context: Context) {
    private val prefs = context.getSharedPreferences("settings", Context.MODE_PRIVATE)
    private val _state = MutableStateFlow(load())
    val state: StateFlow<AppSettings> = _state
    val value get() = _state.value

    private fun load() = AppSettings(
        defaultFilter = Json.enumOr(prefs.getString("filter", null), Filter.AUTO),
        fill = Json.enumOr(prefs.getString("fill", null), FillMode.SMART),
        fillColor = prefs.getInt("fillColor", 0xFFFFFFFF.toInt()),
        flatten = prefs.getBoolean("flattenV2", false),
        autoOrient = prefs.getBoolean("autoOrient", true),
        autoDeskew = prefs.getBoolean("autoDeskew", true),
        autoCapture = prefs.getBoolean("autoCapture", false),
        pageSize = Json.enumOr(prefs.getString("pageSize", null), PageSize.A4),
        profile = Json.enumOr(prefs.getString("profile", null), ExportProfile.SHARE),
        photoSize = prefs.getInt("photoSize", 3000),
        shutterSound = prefs.getBoolean("shutterSound", true),
        idCardBorder = prefs.getBoolean("idCardBorder", true),
        torchMode = prefs.getInt("torchMode", 2),
    )

    fun update(f: (AppSettings) -> AppSettings) {
        val s = f(_state.value)
        prefs.edit()
            .putString("filter", s.defaultFilter.name)
            .putString("fill", s.fill.name)
            .putInt("fillColor", s.fillColor)
            .putBoolean("flattenV2", s.flatten)
            .putBoolean("autoOrient", s.autoOrient)
            .putBoolean("autoDeskew", s.autoDeskew)
            .putBoolean("autoCapture", s.autoCapture)
            .putString("pageSize", s.pageSize.name)
            .putString("profile", s.profile.name)
            .putInt("photoSize", s.photoSize)
            .putBoolean("shutterSound", s.shutterSound)
            .putBoolean("idCardBorder", s.idCardBorder)
            .putInt("torchMode", s.torchMode)
            .apply()
        _state.value = s
    }
}
