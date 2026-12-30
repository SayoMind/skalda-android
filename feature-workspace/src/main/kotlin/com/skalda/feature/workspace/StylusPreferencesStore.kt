package com.skalda.feature.workspace

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.core.handlers.ReplaceFileCorruptionHandler
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.preferencesDataStoreFile
import com.skalda.core.model.InkEraserMode
import com.skalda.core.model.InkPaperTemplate
import com.skalda.core.model.SkaldaDiagnosticsLog
import com.skalda.core.model.StylusButtonAction
import com.skalda.core.model.StylusSettings
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import java.io.File

private const val STYLUS_DATASTORE_NAME = "skalda_stylus_prefs"

internal fun backupCorruptStylusDataStoreFile(filesDir: File, cause: Throwable): File? {
    val dsFile = File(File(filesDir, "datastore"), "$STYLUS_DATASTORE_NAME.preferences_pb")
    val backup = if (dsFile.exists() && dsFile.isFile) {
        val target = File(dsFile.parentFile, "$STYLUS_DATASTORE_NAME.preferences_pb.corrupt.${System.currentTimeMillis()}.bak")
        runCatching { dsFile.copyTo(target, overwrite = true); target }.getOrNull()
    } else null
    SkaldaDiagnosticsLog.w(
        "SkaldaPrefs",
        "Recovered from corrupt Stylus DataStore (backedUp=${backup != null}, fallback=defaults)",
        cause
    )
    return backup
}

private object StylusDataStore {
    private var instance: DataStore<Preferences>? = null

    @Synchronized
    fun get(context: Context): DataStore<Preferences> {
        val app = context.applicationContext
        return instance ?: PreferenceDataStoreFactory.create(
            corruptionHandler = ReplaceFileCorruptionHandler { ex ->
                backupCorruptStylusDataStoreFile(app.filesDir, ex)
                emptyPreferences()
            },
            produceFile = { app.preferencesDataStoreFile(STYLUS_DATASTORE_NAME) }
        ).also { instance = it }
    }
}

/**
 * Jetpack DataStore Preferences persistence for Stylus & Handwriting settings,
 * ensuring Stylus-Only mode, quick finger gestures, and all pen preferences survive process death
 * atomically while recovering silently from corrupted DataStore files (with automatic `.bak` backup).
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
        val FINGER_TAP_UNDO_REDO = booleanPreferencesKey("finger_tap_undo_redo")
        val DEFAULT_TEMPLATE = stringPreferencesKey("default_paper_template")
        val RECOGNITION_LANG = stringPreferencesKey("recognition_language_tag")
        val SECONDARY_LANG = stringPreferencesKey("secondary_language_tag")
    }

    val stylusSettingsFlow: Flow<StylusSettings> = StylusDataStore.get(context).data
        .catch { ex ->
            backupCorruptStylusDataStoreFile(context.filesDir, ex)
            emit(emptyPreferences())
        }
        .map { prefs -> decode(prefs) }

    suspend fun loadOrFallback(fallback: StylusSettings): StylusSettings {
        return try {
            val prefs = StylusDataStore.get(context).data
                .catch { ex ->
                    backupCorruptStylusDataStoreFile(context.filesDir, ex)
                    emit(emptyPreferences())
                }
                .first()
            if (prefs.asMap().isEmpty()) fallback else decode(prefs)
        } catch (ex: Throwable) {
            backupCorruptStylusDataStoreFile(context.filesDir, ex)
            fallback
        }
    }

    suspend fun save(settings: StylusSettings) {
        try {
            StylusDataStore.get(context).edit { prefs ->
                prefs[Keys.STYLUS_ONLY] = settings.stylusOnlyMode
                prefs[Keys.PRIMARY_BUTTON] = settings.primaryButtonAction.wireName
                prefs[Keys.ERASER_MODE] = settings.eraserMode.wireName
                prefs[Keys.HOLD_TO_SNAP] = settings.holdToSnapEnabled
                prefs[Keys.SCRATCH_OUT] = settings.scratchOutEnabled
                prefs[Keys.HOVER_CURSOR] = settings.hoverCursorEnabled
                prefs[Keys.LIVE_INK_TO_TEXT] = settings.liveInkToTextEnabled
                prefs[Keys.FINGER_TAP_UNDO_REDO] = settings.fingerTapUndoRedoEnabled
                prefs[Keys.DEFAULT_TEMPLATE] = settings.defaultPaperTemplate.wireName
                prefs[Keys.RECOGNITION_LANG] = settings.recognitionLanguageTag
                prefs[Keys.SECONDARY_LANG] = settings.secondaryLanguageTag
            }
        } catch (ex: Throwable) {
            backupCorruptStylusDataStoreFile(context.filesDir, ex)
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
        fingerTapUndoRedoEnabled = prefs[Keys.FINGER_TAP_UNDO_REDO] ?: true,
        defaultPaperTemplate = InkPaperTemplate.fromWire(prefs[Keys.DEFAULT_TEMPLATE] ?: InkPaperTemplate.RULED.wireName),
        recognitionLanguageTag = prefs[Keys.RECOGNITION_LANG] ?: "auto",
        secondaryLanguageTag = prefs[Keys.SECONDARY_LANG] ?: "en"
    )
}
