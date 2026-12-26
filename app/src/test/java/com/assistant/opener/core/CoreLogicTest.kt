package com.assistant.opener.core

import android.content.Intent
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CoreLogicTest {

    @Test
    fun entryRankerPrioritizesPinnedThenAvailableThenPriorityThenRomMatch() {
        val missingEntry = dummyProbed("missing", EntryStatus.NOT_FOUND, priority = 5)
        val protectedEntry = dummyProbed("protected", EntryStatus.PERMISSION_PROTECTED, priority = 5)
        val miuiDefaultApps = dummyProbed(
            id = "miui_default_apps",
            status = EntryStatus.AVAILABLE,
            priority = 35,
            preferredRoms = setOf(RomFamily.XIAOMI_HYPEROS)
        )
        val directVoiceInput = dummyProbed(
            id = "direct_voice_input",
            status = EntryStatus.AVAILABLE,
            priority = 5
        )
        val genericTier10 = dummyProbed("generic_10", EntryStatus.AVAILABLE, priority = 10)
        val colorOsTier10 = dummyProbed(
            id = "coloros_10",
            status = EntryStatus.AVAILABLE,
            priority = 10,
            preferredRoms = setOf(RomFamily.OPPO_COLOROS)
        )
        val pinnedWorking = dummyProbed(
            id = "pinned",
            status = EntryStatus.AVAILABLE,
            priority = 30,
            isPinnedWorking = true
        )

        val ranked = EntryRanker.rank(
            listOf(missingEntry, protectedEntry, miuiDefaultApps, genericTier10, colorOsTier10, directVoiceInput, pinnedWorking),
            RomFamily.OPPO_COLOROS
        )

        assertEquals(
            listOf("pinned", "direct_voice_input", "coloros_10", "generic_10", "miui_default_apps", "protected", "missing"),
            ranked.map { it.entry.id }
        )
    }

    @Test
    fun adbCommandBuilderQuotesDollarSignsAndSpecialChars() {
        val cmd = AdbCommandBuilder.startComponent(
            "com.android.settings",
            "com.android.settings.Settings\$ManageAssistActivity"
        )
        assertEquals(
            "adb shell am start -n 'com.android.settings/com.android.settings.Settings\$ManageAssistActivity'",
            cmd
        )
    }

    @Test
    fun adbForceSetAssistantGeneratesRoleAndSecureSettingsCommands() {
        val cmd = AdbCommandBuilder.forceSetAssistant(
            packageName = "com.google.android.googlequicksearchbox",
            voiceInteractionComponent = "com.google.android.googlequicksearchbox/com.google.android.voiceinteraction.GsaVoiceInteractionService",
            assistActivityComponent = "com.google.android.googlequicksearchbox/.SearchActivity"
        )
        val lines = cmd.lines()
        assertEquals(3, lines.size)
        assertTrue(lines[0].contains("android.app.role.ASSISTANT com.google.android.googlequicksearchbox"))
        assertTrue(lines[1].contains("settings put secure assistant"))
        assertTrue(lines[2].contains("settings put secure voice_interaction_service"))
    }

    @Test
    fun hiddenActivityScannerMatchesChineseAndEnglishAssistantKeywords() {
        assertTrue(HiddenActivityScanner.matchesKeyword("com.android.settings.Settings\$ManageAssistActivity", ""))
        assertTrue(HiddenActivityScanner.matchesKeyword("com.oplus.settings.OplusSubSettings", "默认数字助理"))
        assertTrue(HiddenActivityScanner.matchesKeyword("com.vivo.settings.applications.DefaultAppsActivity", "默认应用"))
        assertFalse(HiddenActivityScanner.matchesKeyword("com.android.settings.DisplaySettings", "显示与亮度"))
    }

    @Test
    fun entryProviderCoversMajorChineseOemsAndAosp() {
        val entries = AssistantEntryProvider.buildAllEntries()
        assertTrue(entries.size >= 12)
        val ids = entries.map { it.id }.toSet()
        assertTrue("aosp_voice_input_settings" in ids)
        assertTrue("aosp_manage_assist_activity" in ids)
        assertTrue("oplus_subsettings_manage_assist" in ids)
        assertTrue("miui_default_app_settings" in ids)
        assertTrue("vivo_default_apps" in ids)
        assertTrue("huawei_manage_assist" in ids)
        assertTrue("honor_manage_assist" in ids)
    }

    @Test
    fun legacyAutoLaunchPrefMigrationClearsLockoutFlagWhilePreservingOtherSettings() {
        val backing = linkedMapOf<String, Any?>(
            AppPreferences.LEGACY_KEY_AUTO_LAUNCH to true,
            "selected_wake_method_id" to "activity_show_assist",
            "show_assist_invoke_delay_ms" to 250
        )
        val fakePrefs = InMemorySharedPreferences(backing)

        val clearedFirstRun = AppPreferences.migrateLegacyPreferences(fakePrefs)
        assertTrue(clearedFirstRun)
        assertFalse(fakePrefs.contains(AppPreferences.LEGACY_KEY_AUTO_LAUNCH))
        assertEquals("activity_show_assist", fakePrefs.getString("selected_wake_method_id", null))
        assertEquals(250, fakePrefs.getInt("show_assist_invoke_delay_ms", 0))

        // Second run is idempotent and reports no legacy lockout flag
        assertFalse(AppPreferences.migrateLegacyPreferences(fakePrefs))
    }

    @Test
    fun wakeMethodDefaultMigrationUpgradesAutoSmartAndPreservesUserChoice() {
        // Case 1: Fresh install (empty prefs) -> Scheme 13 default
        val freshPrefs = InMemorySharedPreferences(linkedMapOf())
        AppPreferences.migrateLegacyPreferences(freshPrefs)
        assertEquals(
            AppPreferences.DEFAULT_WAKE_METHOD_ID,
            freshPrefs.getString(AppPreferences.KEY_WAKE_METHOD_ID, null)
        )

        // Case 2: Upgrade from v2.0–v2.2.1 legacy default "auto_smart" -> migrated to Scheme 13
        val legacyDefaultPrefs = InMemorySharedPreferences(
            linkedMapOf(
                AppPreferences.KEY_MIGRATION_VERSION to 2,
                AppPreferences.KEY_WAKE_METHOD_ID to AppPreferences.LEGACY_DEFAULT_WAKE_METHOD_ID
            )
        )
        AppPreferences.migrateLegacyPreferences(legacyDefaultPrefs)
        assertEquals(
            AppPreferences.DEFAULT_WAKE_METHOD_ID,
            legacyDefaultPrefs.getString(AppPreferences.KEY_WAKE_METHOD_ID, null)
        )

        // Case 3: Upgrade where user explicitly pinned another method -> preserved intact
        val customChoicePrefs = InMemorySharedPreferences(
            linkedMapOf(
                AppPreferences.KEY_MIGRATION_VERSION to 2,
                AppPreferences.KEY_WAKE_METHOD_ID to "action_voice_command_default_pkg"
            )
        )
        AppPreferences.migrateLegacyPreferences(customChoicePrefs)
        assertEquals(
            "action_voice_command_default_pkg",
            customChoicePrefs.getString(AppPreferences.KEY_WAKE_METHOD_ID, null)
        )
        // Debug tips default to false on upgrade to v2.5.0
        assertFalse(customChoicePrefs.getBoolean(AppPreferences.KEY_SHOW_DEBUG_TIPS, true))
    }

    @Test
    fun troubleshootResetTipIncludesRememberedAssistantNameOrFallback() {
        val dynamicTip = com.assistant.opener.TroubleshootActivity.buildResetHighlightTip("Google")
        assertTrue(dynamicTip.contains("Google"))
        assertTrue(dynamicTip.contains("「无」"))

        val fallbackTip = com.assistant.opener.TroubleshootActivity.buildResetHighlightTip(null)
        assertTrue(fallbackTip.contains("原来的数字助理"))
        assertTrue(fallbackTip.contains("「无」"))
    }

    @Test
    fun tileAddHelperProvidesConservativeGuidanceForMajorOems() {
        for (rom in RomFamily.values()) {
            val hint = TileAddHelper.oemControlCenterHint(rom)
            assertTrue("Hint should be non-empty for $rom", hint.isNotBlank())
        }
    }

    @Test
    fun sliderDelayDefaultsAndSnappingAlwaysLandOnExactMaterialTicks() {
        // Material BaseSlider throws IllegalStateException if (value - valueFrom) % stepSize != 0
        assertEquals(
            0,
            (AppPreferences.DEFAULT_SHOW_ASSIST_INVOKE_DELAY_MS - AppPreferences.MIN_SHOW_ASSIST_INVOKE_DELAY_MS) %
                AppPreferences.STEP_SHOW_ASSIST_INVOKE_DELAY_MS
        )
        assertEquals(
            0,
            (AppPreferences.DEFAULT_SHOW_ASSIST_EXIT_DELAY_MS - AppPreferences.MIN_SHOW_ASSIST_EXIT_DELAY_MS) %
                AppPreferences.STEP_SHOW_ASSIST_EXIT_DELAY_MS
        )

        // Legacy 1800ms must snap cleanly to 1750ms (valid 250ms tick from 500ms)
        val snappedLegacy = AppPreferences.snapToStep(
            1800,
            AppPreferences.MIN_SHOW_ASSIST_EXIT_DELAY_MS,
            AppPreferences.MAX_SHOW_ASSIST_EXIT_DELAY_MS,
            AppPreferences.STEP_SHOW_ASSIST_EXIT_DELAY_MS
        )
        assertEquals(1750, snappedLegacy)
        assertEquals(0, (snappedLegacy - AppPreferences.MIN_SHOW_ASSIST_EXIT_DELAY_MS) % AppPreferences.STEP_SHOW_ASSIST_EXIT_DELAY_MS)

        // Boundary and arbitrary values always clamp & land on exact ticks
        for (raw in listOf(-100, 0, 123, 500, 1800, 3999, 5000)) {
            val exitTick = AppPreferences.snapToStep(
                raw,
                AppPreferences.MIN_SHOW_ASSIST_EXIT_DELAY_MS,
                AppPreferences.MAX_SHOW_ASSIST_EXIT_DELAY_MS,
                AppPreferences.STEP_SHOW_ASSIST_EXIT_DELAY_MS
            )
            assertTrue(exitTick in AppPreferences.MIN_SHOW_ASSIST_EXIT_DELAY_MS..AppPreferences.MAX_SHOW_ASSIST_EXIT_DELAY_MS)
            assertEquals(0, (exitTick - AppPreferences.MIN_SHOW_ASSIST_EXIT_DELAY_MS) % AppPreferences.STEP_SHOW_ASSIST_EXIT_DELAY_MS)
        }
    }

    private class InMemorySharedPreferences(
        private val map: MutableMap<String, Any?>
    ) : android.content.SharedPreferences {
        override fun getAll(): MutableMap<String, *> = map
        override fun getString(key: String?, defValue: String?): String? = (map[key] as? String) ?: defValue
        @Suppress("UNCHECKED_CAST")
        override fun getStringSet(key: String?, defValues: MutableSet<String>?): MutableSet<String>? =
            (map[key] as? MutableSet<String>) ?: defValues
        override fun getInt(key: String?, defValue: Int): Int = (map[key] as? Int) ?: defValue
        override fun getLong(key: String?, defValue: Long): Long = (map[key] as? Long) ?: defValue
        override fun getFloat(key: String?, defValue: Float): Float = (map[key] as? Float) ?: defValue
        override fun getBoolean(key: String?, defValue: Boolean): Boolean = (map[key] as? Boolean) ?: defValue
        override fun contains(key: String?): Boolean = map.containsKey(key)
        override fun registerOnSharedPreferenceChangeListener(listener: android.content.SharedPreferences.OnSharedPreferenceChangeListener?) = Unit
        override fun unregisterOnSharedPreferenceChangeListener(listener: android.content.SharedPreferences.OnSharedPreferenceChangeListener?) = Unit
        override fun edit(): android.content.SharedPreferences.Editor = object : android.content.SharedPreferences.Editor {
            private val pending = linkedMapOf<String, Any?>()
            private val removals = linkedSetOf<String>()
            private var clearAll = false
            override fun putString(key: String?, value: String?) = apply { if (key != null) pending[key] = value }
            override fun putStringSet(key: String?, values: MutableSet<String>?) = apply { if (key != null) pending[key] = values }
            override fun putInt(key: String?, value: Int) = apply { if (key != null) pending[key] = value }
            override fun putLong(key: String?, value: Long) = apply { if (key != null) pending[key] = value }
            override fun putFloat(key: String?, value: Float) = apply { if (key != null) pending[key] = value }
            override fun putBoolean(key: String?, value: Boolean) = apply { if (key != null) pending[key] = value }
            override fun remove(key: String?) = apply { if (key != null) removals.add(key) }
            override fun clear() = apply { clearAll = true }
            override fun commit(): Boolean { apply(); return true }
            override fun apply() {
                if (clearAll) map.clear()
                removals.forEach { map.remove(it) }
                map.putAll(pending)
            }
        }
    }

    private fun dummyProbed(
        id: String,
        status: EntryStatus,
        priority: Int = 20,
        preferredRoms: Set<RomFamily> = emptySet(),
        isPinnedWorking: Boolean = false
    ): ProbedEntry = ProbedEntry(
        entry = LaunchEntry(
            id = id,
            title = id,
            subtitle = id,
            category = "test",
            priority = priority,
            preferredRoms = preferredRoms,
            adbCommand = "adb shell",
            intentFactory = { Intent() }
        ),
        status = status,
        resolvedComponent = null,
        requiredPermission = null,
        isPinnedWorking = isPinnedWorking
    )
}
