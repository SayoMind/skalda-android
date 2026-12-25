package com.skalda.android

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AppIconManagerTest {
    private data class Call(val className: String, val state: Int, val flags: Int)

    private class FakeComponentController(
        initialStates: Map<String, Int> = emptyMap()
    ) : ComponentStateController {
        val states = mutableMapOf<String, Int>().apply {
            for (alias in AppIconManager.ALIAS_BY_KEY.values) {
                put(alias, AppIconManager.STATE_DEFAULT)
            }
            putAll(initialStates)
        }
        val history = mutableListOf<Call>()

        override fun getState(className: String): Int =
            states[className] ?: AppIconManager.STATE_DEFAULT

        override fun setState(className: String, newState: Int, flags: Int) {
            history += Call(className, newState, flags)
            states[className] = newState
        }

        fun effectivelyEnabledCount(): Int = AppIconManager.ALIAS_BY_KEY.values.count { alias ->
            val st = getState(alias)
            st == AppIconManager.STATE_ENABLED ||
                (st == AppIconManager.STATE_DEFAULT && alias == AppIconManager.ALIAS_PAPER)
        }
    }

    @Test
    fun all6Keys_mapToDistinctAliasesAndUnknownFallsBackToPaper() {
        assertEquals(6, AppIconManager.ALIAS_BY_KEY.size)
        assertEquals(6, AppIconManager.ALIAS_BY_KEY.values.toSet().size)

        assertEquals(AppIconManager.ALIAS_PAPER, AppIconManager.aliasForKey("paper"))
        assertEquals(AppIconManager.ALIAS_WALNUT, AppIconManager.aliasForKey("WALNUT"))
        assertEquals(AppIconManager.ALIAS_CRANBERRY, AppIconManager.aliasForKey(" cranberry "))
        assertEquals(AppIconManager.ALIAS_OCHRE, AppIconManager.aliasForKey("ochre"))
        assertEquals(AppIconManager.ALIAS_MOSS, AppIconManager.aliasForKey("moss"))
        assertEquals(AppIconManager.ALIAS_SLATE, AppIconManager.aliasForKey("slate"))

        assertEquals("paper", AppIconManager.normalizeKey(null))
        assertEquals("paper", AppIconManager.normalizeKey(""))
        assertEquals("paper", AppIconManager.normalizeKey("nonexistent"))
        assertEquals(AppIconManager.ALIAS_PAPER, AppIconManager.aliasForKey("invalid_skin"))
    }

    @Test
    fun applyIcon_enablesTargetFirstBeforeDisablingOthers_andNeverLeavesZeroActive() {
        val controller = FakeComponentController()
        var minActiveDuringSwitch = Int.MAX_VALUE

        val wrapped = object : ComponentStateController {
            override fun getState(className: String): Int = controller.getState(className)
            override fun setState(className: String, newState: Int, flags: Int) {
                controller.setState(className, newState, flags)
                minActiveDuringSwitch = minOf(minActiveDuringSwitch, controller.effectivelyEnabledCount())
            }
        }

        val applied = AppIconManager.applyIcon(wrapped, "walnut")

        assertEquals("walnut", applied)
        assertTrue("Expected at least 2 calls (enable target + disable others)", controller.history.size >= 2)
        // First operation MUST be enabling the new target alias with DONT_KILL_APP
        val firstCall = controller.history.first()
        assertEquals(AppIconManager.ALIAS_WALNUT, firstCall.className)
        assertEquals(AppIconManager.STATE_ENABLED, firstCall.state)
        assertEquals(AppIconManager.FLAG_DONT_KILL_APP, firstCall.flags)

        // Every subsequent operation MUST disable a non-target alias with DONT_KILL_APP
        controller.history.drop(1).forEach { call ->
            assertTrue("Non-target disable should not touch walnut", call.className != AppIconManager.ALIAS_WALNUT)
            assertEquals(AppIconManager.STATE_DISABLED, call.state)
            assertEquals(AppIconManager.FLAG_DONT_KILL_APP, call.flags)
        }

        // At NO point during the switch may 0 aliases be active, and at the end exactly 1 must be active
        assertTrue("Active alias count dipped to $minActiveDuringSwitch", minActiveDuringSwitch >= 1)
        assertEquals(1, controller.effectivelyEnabledCount())
        assertEquals("walnut", AppIconManager.resolveActiveKey(controller))
    }

    @Test
    fun switchBackToPaper_enablesPaperBeforeDisablingWalnut_andSkipsAlreadyDisabledAliases() {
        val controller = FakeComponentController(
            mapOf(
                AppIconManager.ALIAS_PAPER to AppIconManager.STATE_DISABLED,
                AppIconManager.ALIAS_WALNUT to AppIconManager.STATE_ENABLED,
                AppIconManager.ALIAS_CRANBERRY to AppIconManager.STATE_DISABLED,
                AppIconManager.ALIAS_OCHRE to AppIconManager.STATE_DISABLED,
                AppIconManager.ALIAS_MOSS to AppIconManager.STATE_DISABLED,
                AppIconManager.ALIAS_SLATE to AppIconManager.STATE_DISABLED
            )
        )

        val applied = AppIconManager.applyIcon(controller, "paper")
        assertEquals("paper", applied)
        assertEquals(2, controller.history.size)
        assertEquals(
            Call(AppIconManager.ALIAS_PAPER, AppIconManager.STATE_ENABLED, AppIconManager.FLAG_DONT_KILL_APP),
            controller.history[0]
        )
        assertEquals(
            Call(AppIconManager.ALIAS_WALNUT, AppIconManager.STATE_DISABLED, AppIconManager.FLAG_DONT_KILL_APP),
            controller.history[1]
        )
        assertEquals(1, controller.effectivelyEnabledCount())
        assertEquals("paper", AppIconManager.resolveActiveKey(controller))
    }

    @Test
    fun unknownKey_fallsBackToPaperSafely() {
        val controller = FakeComponentController(
            mapOf(
                AppIconManager.ALIAS_PAPER to AppIconManager.STATE_DISABLED,
                AppIconManager.ALIAS_MOSS to AppIconManager.STATE_ENABLED,
                AppIconManager.ALIAS_WALNUT to AppIconManager.STATE_DISABLED,
                AppIconManager.ALIAS_CRANBERRY to AppIconManager.STATE_DISABLED,
                AppIconManager.ALIAS_OCHRE to AppIconManager.STATE_DISABLED,
                AppIconManager.ALIAS_SLATE to AppIconManager.STATE_DISABLED
            )
        )

        val applied = AppIconManager.applyIcon(controller, "unknown-key")
        assertEquals("paper", applied)
        assertEquals(AppIconManager.ALIAS_PAPER, controller.history.first().className)
        assertEquals(AppIconManager.STATE_ENABLED, controller.history.first().state)
        assertEquals(1, controller.effectivelyEnabledCount())
    }
}
