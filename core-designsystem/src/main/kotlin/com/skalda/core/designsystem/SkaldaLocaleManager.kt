package com.skalda.core.designsystem

import android.app.LocaleManager
import android.content.Context
import android.content.ContextWrapper
import android.content.res.AssetManager
import android.content.res.Resources
import android.content.res.Configuration
import android.os.Build
import android.os.LocaleList
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.LayoutDirection
import android.view.View
import androidx.core.text.TextUtilsCompat
import java.util.Locale

data class SupportedLocaleInfo(
    val tag: String,
    val nativeName: String
)

/**
 * Manages the 12 supported Skalda locales + `"system"` default:
 * - Resolves system language automatically on first launch (`"system"` -> Russian UI on Russian phones)
 * - Syncs with Android 13–16 per-app `LocaleManager` when available
 * - Wraps `Context` + Compose `LocalContext`, `LocalConfiguration`, and `LocalLayoutDirection` (RTL for Arabic)
 *   so switching languages in Settings updates 100% of screens immediately with zero restart.
 */
object SkaldaLocaleManager {
    val SUPPORTED_LOCALES: List<SupportedLocaleInfo> = listOf(
        SupportedLocaleInfo("en-US", "English"),
        SupportedLocaleInfo("ru-RU", "Русский"),
        SupportedLocaleInfo("ar-SA", "العربية"),
        SupportedLocaleInfo("de-DE", "Deutsch"),
        SupportedLocaleInfo("es-ES", "Español"),
        SupportedLocaleInfo("fr-FR", "Français"),
        SupportedLocaleInfo("it-IT", "Italiano"),
        SupportedLocaleInfo("ja-JP", "日本語"),
        SupportedLocaleInfo("ko-KR", "한국어"),
        SupportedLocaleInfo("pt-BR", "Português (Brasil)"),
        SupportedLocaleInfo("tr-TR", "Türkçe"),
        SupportedLocaleInfo("zh-CN", "简体中文")
    )

    fun resolveLocale(languageTag: String): Locale {
        if (languageTag.isBlank() || languageTag.equals("system", ignoreCase = true)) {
            val sysList = LocaleList.getDefault()
            return if (!sysList.isEmpty) sysList[0] else Locale.getDefault()
        }
        val normalized = when (languageTag.lowercase()) {
            "pt-rbr", "pt_br" -> "pt-BR"
            "zh-rcn", "zh_cn", "zh-hans" -> "zh-CN"
            else -> languageTag
        }
        return Locale.forLanguageTag(normalized).takeIf { it.language.isNotBlank() } ?: Locale.getDefault()
    }

    fun applySystemAppLocale(context: Context, languageTag: String) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            runCatching {
                val lm = context.getSystemService(LocaleManager::class.java)
                if (languageTag.isBlank() || languageTag.equals("system", ignoreCase = true)) {
                    lm?.applicationLocales = LocaleList.getEmptyLocaleList()
                } else {
                    val locale = resolveLocale(languageTag)
                    lm?.applicationLocales = LocaleList(locale)
                }
            }
        }
    }

    fun wrapContext(base: Context, languageTag: String): Context {
        val locale = resolveLocale(languageTag)
        val config = Configuration(base.resources.configuration)
        config.setLocales(LocaleList(locale))
        config.setLayoutDirection(locale)
        return base.createConfigurationContext(config)
    }

    /**
     * Resolves a stored or incoming page title for UI display, translating blank titles and legacy
     * untouched default titles into the active locale's `untitled` / `untitled_database` label.
     */
    fun resolveDisplayTitle(
        rawTitle: String?,
        untitledLabel: String,
        isDatabase: Boolean = false,
        untitledDatabaseLabel: String = untitledLabel
    ): String {
        val trimmed = rawTitle?.trim().orEmpty()
        val fallback = if (isDatabase) untitledDatabaseLabel else untitledLabel
        if (trimmed.isEmpty()) return fallback
        if (trimmed.equals("Untitled", ignoreCase = true)) return untitledLabel
        if (trimmed.equals("Untitled Database", ignoreCase = true)) return untitledDatabaseLabel
        return rawTitle!!
    }

    fun layoutDirectionFor(locale: Locale): LayoutDirection {
        val dir = TextUtilsCompat.getLayoutDirectionFromLocale(locale)
        return if (dir == View.LAYOUT_DIRECTION_RTL) LayoutDirection.Rtl else LayoutDirection.Ltr
    }
}

/**
 * Context that keeps the original host (`Activity`) in its `ContextWrapper` chain while serving
 * localized `Resources`. `createConfigurationContext` alone returns a detached `ContextImpl`, which
 * breaks every Compose owner lookup that walks `LocalContext` (`ActivityResultRegistryOwner`,
 * `OnBackPressedDispatcherOwner`, window access) and crashed cold start in 0.2.4.
 */
class SkaldaLocalizedContextWrapper(
    host: Context,
    private val localized: Context
) : ContextWrapper(host) {
    override fun getResources(): Resources = localized.resources
    override fun getAssets(): AssetManager = localized.assets
}

@Composable
fun SkaldaLocalizedContent(
    languageTag: String,
    content: @Composable () -> Unit
) {
    val baseContext = LocalContext.current
    val baseConfig = LocalConfiguration.current
    val localizedContext = remember(baseContext, baseConfig, languageTag) {
        SkaldaLocalizedContextWrapper(baseContext, SkaldaLocaleManager.wrapContext(baseContext, languageTag))
    }
    val effectiveLocale = remember(baseConfig, languageTag) {
        SkaldaLocaleManager.resolveLocale(languageTag)
    }
    val layoutDirection = remember(effectiveLocale) {
        SkaldaLocaleManager.layoutDirectionFor(effectiveLocale)
    }
    CompositionLocalProvider(
        LocalContext provides localizedContext,
        LocalConfiguration provides localizedContext.resources.configuration,
        LocalLayoutDirection provides layoutDirection,
        content = content
    )
}
