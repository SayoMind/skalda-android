package com.skalda.feature.workspace

import com.skalda.core.model.AppSettings
import kotlinx.serialization.json.Json
import java.io.File

/**
 * Persists `AppSettings` (`themeMode`, `languageTag`, `activeTheme`, `disableTransparency`,
 * `paperTextureEnabled`, `useDynamicColor`) atomically to `settings.json`.
 */
class SettingsStore(private val file: File) {
    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
        prettyPrint = true
    }

    fun load(): AppSettings {
        if (!file.exists()) return AppSettings()
        return runCatching {
            json.decodeFromString<AppSettings>(file.readText())
        }.getOrDefault(AppSettings())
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
