package com.skalda.android

import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager

/**
 * Abstraction over [PackageManager] component enable/disable calls so icon switching order
 * and fallback logic can be verified deterministically in JVM unit tests.
 */
interface ComponentStateController {
    fun getState(className: String): Int
    fun setState(className: String, newState: Int, flags: Int)
}

/**
 * Safely switches Skalda's K2B launcher icon across the 6 `<activity-alias>` entries declared
 * in `AndroidManifest.xml`.
 *
 * Invariant: the target alias is ALWAYS enabled (`COMPONENT_ENABLED_STATE_ENABLED`, `DONT_KILL_APP`)
 * BEFORE any other alias is disabled (`COMPONENT_ENABLED_STATE_DISABLED`, `DONT_KILL_APP`),
 * ensuring zero milliseconds with 0 active launcher entry points.
 */
object AppIconManager {
    const val DEFAULT_KEY: String = "paper"

    const val STATE_DEFAULT: Int = PackageManager.COMPONENT_ENABLED_STATE_DEFAULT
    const val STATE_ENABLED: Int = PackageManager.COMPONENT_ENABLED_STATE_ENABLED
    const val STATE_DISABLED: Int = PackageManager.COMPONENT_ENABLED_STATE_DISABLED
    const val FLAG_DONT_KILL_APP: Int = PackageManager.DONT_KILL_APP

    const val ALIAS_PAPER: String = "com.skalda.android.SkaldaLauncherPaper"
    const val ALIAS_WALNUT: String = "com.skalda.android.SkaldaLauncherWalnut"
    const val ALIAS_CRANBERRY: String = "com.skalda.android.SkaldaLauncherCranberry"
    const val ALIAS_OCHRE: String = "com.skalda.android.SkaldaLauncherOchre"
    const val ALIAS_MOSS: String = "com.skalda.android.SkaldaLauncherMoss"
    const val ALIAS_SLATE: String = "com.skalda.android.SkaldaLauncherSlate"

    val ALIAS_BY_KEY: Map<String, String> = linkedMapOf(
        "paper" to ALIAS_PAPER,
        "walnut" to ALIAS_WALNUT,
        "cranberry" to ALIAS_CRANBERRY,
        "ochre" to ALIAS_OCHRE,
        "moss" to ALIAS_MOSS,
        "slate" to ALIAS_SLATE
    )

    fun normalizeKey(rawKey: String?): String {
        val clean = rawKey?.trim()?.lowercase().orEmpty()
        return if (ALIAS_BY_KEY.containsKey(clean)) clean else DEFAULT_KEY
    }

    fun aliasForKey(rawKey: String?): String =
        ALIAS_BY_KEY.getValue(normalizeKey(rawKey))

    /**
     * Switches the active launcher `<activity-alias>` to [requestedKey] using [context].
     * Returns the normalized key applied.
     */
    fun applyIcon(context: Context, requestedKey: String?): String {
        val appContext = context.applicationContext
        val pm = appContext.packageManager
        val pkg = appContext.packageName
        val controller = object : ComponentStateController {
            override fun getState(className: String): Int =
                pm.getComponentEnabledSetting(ComponentName(pkg, className))

            override fun setState(className: String, newState: Int, flags: Int) {
                pm.setComponentEnabledSetting(ComponentName(pkg, className), newState, flags)
            }
        }
        return applyIcon(controller, requestedKey)
    }

    /**
     * Testable core switching routine:
     * 1. Resolves [requestedKey] (unknown/blank keys fall back to `"paper"`).
     * 2. Enables the target alias FIRST (`STATE_ENABLED`, `FLAG_DONT_KILL_APP`) if not already enabled.
     * 3. Disables every other alias (`STATE_DISABLED`, `FLAG_DONT_KILL_APP`) that is not already disabled.
     */
    fun applyIcon(controller: ComponentStateController, requestedKey: String?): String {
        val normalized = normalizeKey(requestedKey)
        val targetAlias = ALIAS_BY_KEY.getValue(normalized)

        // Step 1: ALWAYS enable target FIRST so the launcher never observes 0 active entry points.
        if (controller.getState(targetAlias) != STATE_ENABLED) {
            controller.setState(targetAlias, STATE_ENABLED, FLAG_DONT_KILL_APP)
        }

        // Step 2: Disable all remaining aliases.
        for ((_, alias) in ALIAS_BY_KEY) {
            if (alias == targetAlias) continue
            if (controller.getState(alias) != STATE_DISABLED) {
                controller.setState(alias, STATE_DISABLED, FLAG_DONT_KILL_APP)
            }
        }

        return normalized
    }

    /**
     * Returns the currently active icon key according to [controller], falling back to [DEFAULT_KEY].
     */
    fun resolveActiveKey(controller: ComponentStateController): String {
        for ((key, alias) in ALIAS_BY_KEY) {
            if (controller.getState(alias) == STATE_ENABLED) return key
        }
        // Fresh install: paper has android:enabled="true" in manifest (STATE_DEFAULT).
        if (controller.getState(ALIAS_PAPER) == STATE_DEFAULT) return DEFAULT_KEY
        return DEFAULT_KEY
    }
}
