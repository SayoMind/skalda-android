package com.skalda.feature.workspace

import com.skalda.core.model.AppSettings
import com.skalda.core.model.SkaldaDiagnosticsLog
import kotlinx.serialization.json.Json
import java.io.File

/**
 * Persists `AppSettings` (`themeMode`, `languageTag`, `activeTheme`, `disableTransparency`,
 * `paperTextureEnabled`, `useDynamicColor`, `appIcon`, `stylus`) atomically to `settings.json`,
 * with automatic corrupt-file backup and silent fallback to defaults on startup.
 */
class SettingsStore(private val file: File) {
    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
        prettyPrint = true
    }

    fun load(): AppSettings {
        if (!file.exists()) return AppSettings()
        return try {
            json.decodeFromString<AppSettings>(file.readText())
        } catch (ex: Exception) {
            backupCorruptFile(ex)
            AppSettings()
        }
    }

    private fun backupCorruptFile(cause: Exception) {
        val backupName = "${file.name}.corrupt.${System.currentTimeMillis()}.bak"
        val backupFile = File(file.parentFile ?: file.absoluteFile.parentFile, backupName)
        val backedUp = runCatching {
            file.copyTo(backupFile, overwrite = true)
            true
        }.getOrDefault(false)
        SkaldaDiagnosticsLog.w(
            "SkaldaPrefs",
            "Recovered from corrupt settings.json (backedUp=$backedUp, fallback=defaults)",
            cause
        )
    }

    fun save(settings: AppSettings) {
        file.parentFile?.mkdirs()
        val tmp = File(file.parentFile, "${file.name}.tmp")
        tmp.writeText(json.encodeToString(AppSettings.serializer(), settings))
        if (!tmp.renameTo(file)) {
            file.writeText(tmp.readText())
            tmp.delete()
        }
    }
}
