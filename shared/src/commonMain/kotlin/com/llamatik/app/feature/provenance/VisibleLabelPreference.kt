package com.llamatik.app.feature.provenance

import com.russhwolf.settings.Settings

/**
 * User preference: burn a visible "AI GENERATED" badge into saved images and videos. Off by
 * default; the invisible XMP metadata is always written regardless of this setting.
 */
object VisibleLabelPreference {
    const val KEY = "visible_ai_label_key"

    fun isEnabled(settings: Settings): Boolean = settings.getBoolean(KEY, false)

    fun setEnabled(settings: Settings, enabled: Boolean) = settings.putBoolean(KEY, enabled)
}
