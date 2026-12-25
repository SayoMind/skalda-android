package com.skalda.feature.workspace

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.skalda.core.model.InkEraserMode
import com.skalda.core.model.InkPaperTemplate
import com.skalda.core.model.StylusButtonAction
import com.skalda.core.model.StylusSettings
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

private val Context.stylusPrefsDataStore: DataStore<Preferences> by preferencesDataStore(
    name = "skalda_stylus_prefs"
)

/**
 * Jetpack DataStore Preferences persistence for Stylus & Handwriting settings,
 * ensuring Stylus-Only mode and all pen preferences survive process death atomically.
 */
class StylusPreferencesStore(private val context: Context) {
    private object Keys {
        val STYLUS_ONLY = booleanPreferencesKey("stylus_only_mode")
        val PRIMARY_BUTTON = stringPreferencesKey("primary_button_action")
        val ERASER_MODE = stringPreferencesKey("eraser_mode")
        val HOLD_TO_SNAP = booleanPreferencesKey("hold_to_snap")
        val SCRATCH_OUT = booleanPreferencesKey("scratch_out")
        val HOVER_CURSOR = booleanPreferencesKey("hover_cursor")
        val LIVE_INK_TO_TEXT = booleanPreferencesKey("live_ink_to_text")
        val DEFAULT_TEMPLATE = stringPreferencesKey("default_paper_template")
        val RECOGNITION_LANG = stringPreferencesKey("recognition_language_tag")
        val SECONDARY_LANG = stringPreferencesKey("secondary_language_tag")
    }

    val stylusSettingsFlow: Flow<StylusSettings> = context.stylusPrefsDataStore.data.map { prefs ->
        decode(prefs)
    }

    suspend fun loadOrFallback(fallback: StylusSettings): StylusSettings {
        val prefs = context.stylusPrefsDataStore.data.first()
        return if (prefs.asMap().isEmpty()) fallback else decode(prefs)
    }

    suspend fun save(settings: StylusSettings) {
        context.stylusPrefsDataStore.edit { prefs ->
            prefs[Keys.STYLUS_ONLY] = settings.stylusOnlyMode
            prefs[Keys.PRIMARY_BUTTON] = settings.primaryButtonAction.wireName
            prefs[Keys.ERASER_MODE] = settings.eraserMode.wireName
            prefs[Keys.HOLD_TO_SNAP] = settings.holdToSnapEnabled
            prefs[Keys.SCRATCH_OUT] = settings.scratchOutEnabled
            prefs[Keys.HOVER_CURSOR] = settings.hoverCursorEnabled
            prefs[Keys.LIVE_INK_TO_TEXT] = settings.liveInkToTextEnabled
            prefs[Keys.DEFAULT_TEMPLATE] = settings.defaultPaperTemplate.wireName
            prefs[Keys.RECOGNITION_LANG] = settings.recognitionLanguageTag
            prefs[Keys.SECONDARY_LANG] = settings.secondaryLanguageTag
        }
    }

    private fun decode(prefs: Preferences): StylusSettings = StylusSettings(
        stylusOnlyMode = prefs[Keys.STYLUS_ONLY] ?: true,
        primaryButtonAction = StylusButtonAction.fromWire(prefs[Keys.PRIMARY_BUTTON]),
        eraserMode = InkEraserMode.fromWire(prefs[Keys.ERASER_MODE]),
        holdToSnapEnabled = prefs[Keys.HOLD_TO_SNAP] ?: true,
        scratchOutEnabled = prefs[Keys.SCRATCH_OUT] ?: false,
        hoverCursorEnabled = prefs[Keys.HOVER_CURSOR] ?: true,
        liveInkToTextEnabled = prefs[Keys.LIVE_INK_TO_TEXT] ?: false,
        defaultPaperTemplate = InkPaperTemplate.fromWire(prefs[Keys.DEFAULT_TEMPLATE] ?: InkPaperTemplate.RULED.wireName),
        recognitionLanguageTag = prefs[Keys.RECOGNITION_LANG] ?: "auto",
        secondaryLanguageTag = prefs[Keys.SECONDARY_LANG] ?: "en"
    )
}
