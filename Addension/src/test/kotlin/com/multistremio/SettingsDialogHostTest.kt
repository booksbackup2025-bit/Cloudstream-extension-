package com.multistremio

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Switch
import android.widget.TextView
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows
import org.robolectric.shadows.ShadowToast

@RunWith(RobolectricTestRunner::class)
@org.robolectric.annotation.Config(sdk = [34], manifest = org.robolectric.annotation.Config.NONE)
class SettingsDialogHostTest {
    private fun screen(ctx: android.content.Context, bodyText: String): Pair<LinearLayout, ScrollView> {
        val root = vertical(ctx)
        root.addView(text(ctx, "Stable header", 18f, 0xff111111.toInt()))
        val scroll = ScrollView(ctx).apply {
            tag = "test-scroll"
            addView(vertical(ctx).apply {
                addView(text(ctx, bodyText, 14f, 0xff111111.toInt()).apply {
                    contentDescription = bodyText
                    isFocusable = true
                })
            })
        }
        root.addView(scroll, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            dp(ctx, 180),
        ))
        root.addView(text(ctx, "Stable footer", 12f, 0xff111111.toInt()))
        return root to scroll
    }

    @Test
    fun sameScreenRefreshReusesRootAndScrollAndReplacesContent() {
        val ctx = RuntimeEnvironment.getApplication()
        val (oldRoot, oldScroll) = screen(ctx, "Old value")
        val (newRoot, _) = screen(ctx, "Updated value")
        try {
            SettingsDialogHost.show(ctx, "test:in-place", oldRoot)
            SettingsDialogHost.show(ctx, "test:in-place", newRoot)

            assertSame(oldRoot, SettingsDialogHost.currentScreenRoot())
            val refreshedScroll = oldRoot.findViewWithTag<ScrollView>("test-scroll")
            assertSame(oldScroll, refreshedScroll)
            assertTrue("The attached screen should now display the updated content", containsText(oldRoot, "Updated value"))
        } finally {
            SettingsDialogHost.dismiss()
        }
    }

    @Test
    fun filterSwitchUpdatesConfigAndKeepsItsViewAttached() {
        val ctx = RuntimeEnvironment.getApplication()
        val previous = Config.snapshot()
        val clean = Settings()
        val root = vertical(ctx)
        val scroll = ScrollView(ctx)
        val body = vertical(ctx)
        FiltersSettingsScreen.body(ctx, palette(ctx), clean, body)
        scroll.addView(body)
        root.addView(scroll)
        try {
            Config.replace(clean)
            SettingsDialogHost.show(ctx, "test:filter-switch", root)
            val originalSwitch = findSwitch(root, "Hide magnet links, off")
            assertTrue("Filter switch should be visible", originalSwitch != null)
            originalSwitch!!.performClick()

            assertTrue("Filter change should persist immediately", Config.snapshot().filter.hideMagnets)
            assertEquals("Saved", ShadowToast.getTextOfLatestToast())
            assertSame("A simple filter toggle must not rebuild its view", root, SettingsDialogHost.currentScreenRoot())
            assertSame("The changed switch should remain attached", originalSwitch, findSwitch(root, "Hide magnet links, on"))
        } finally {
            SettingsDialogHost.dismiss()
            Config.replace(previous)
        }
    }

    @Test
    fun filterSwitchRowTogglesWhenItsLabelAreaIsClicked() {
        val ctx = RuntimeEnvironment.getApplication()
        val previous = Config.snapshot()
        val clean = Settings()
        val root = vertical(ctx)
        val scroll = ScrollView(ctx)
        val body = vertical(ctx)
        FiltersSettingsScreen.body(ctx, palette(ctx), clean, body)
        scroll.addView(body)
        root.addView(scroll)
        try {
            Config.replace(clean)
            SettingsDialogHost.show(ctx, "test:filter-row", root)
            val row = findByDescription(root, "Hide magnet links, off")
            assertTrue("Switch row should be visible", row != null)
            row!!.performClick()

            assertTrue("Row click should toggle the setting", Config.snapshot().filter.hideMagnets)
            assertTrue("Row description should announce the updated state", row.contentDescription == "Hide magnet links, on")
        } finally {
            SettingsDialogHost.dismiss()
            Config.replace(previous)
        }
    }

    @Test
    fun behaviorSwitchUpdatesConfigWithoutRebuildingItsControl() {
        val ctx = RuntimeEnvironment.getApplication()
        val previous = Config.snapshot()
        val clean = Settings()
        val body = vertical(ctx)
        behaviorBody(ctx, palette(ctx), clean, body) {}
        val root = screenWithBody(ctx, body)
        try {
            Config.replace(clean)
            SettingsDialogHost.show(ctx, "test:behavior-switch", root)
            val toggle = findSwitch(root, "Retry a failed addon once, off")
            assertTrue("Behavior switch should be visible", toggle != null)
            toggle!!.performClick()

            assertTrue("Behavior change should persist immediately", Config.snapshot().retryFailedAddonOnce)
            assertSame(root, SettingsDialogHost.currentScreenRoot())
            assertSame(toggle, findSwitch(root, "Retry a failed addon once, on"))
        } finally {
            SettingsDialogHost.dismiss()
            Config.replace(previous)
        }
    }

    @Test
    fun customLinkLabelSwitchUpdatesPreviewWithoutRebuildingItsControl() {
        val ctx = RuntimeEnvironment.getApplication()
        val previous = Config.snapshot()
        val custom = previous.copy(
            streamFormat = previous.streamFormat.copy(enabled = true, designPreset = "CUSTOM", showLabels = false),
            detailedLabels = true,
        )
        val body = vertical(ctx)
        FormatterSettingsScreen.body(ctx, palette(ctx), custom, body)
        val root = screenWithBody(ctx, body)
        try {
            Config.replace(custom)
            SettingsDialogHost.show(ctx, "test:custom-label-switch", root)
            val toggle = findSwitch(root, "Show field names, off")
            assertTrue("Custom label switch should be visible", toggle != null)
            toggle!!.performClick()

            assertTrue("Custom label preference should persist immediately", Config.snapshot().streamFormat.showLabels)
            assertSame(root, SettingsDialogHost.currentScreenRoot())
            assertSame(toggle, findSwitch(root, "Show field names, on"))
        } finally {
            SettingsDialogHost.dismiss()
            Config.replace(previous)
        }
    }

    @Test
    fun addonCapabilitySwitchUpdatesWithoutRebuildingTheDetailScreen() {
        val ctx = RuntimeEnvironment.getApplication()
        val previous = Config.snapshot()
        val addon = AddonConfig(id = "test-addon", url = "https://example.test", name = "Test addon")
        try {
            Config.replace(Settings(addons = mutableListOf(addon)))
            AddonsSettingsScreen.showAddon(ctx, addon)
            val root = SettingsDialogHost.currentScreenRoot()
            val toggle = root?.let { findSwitch(it, "Catalogs and search, on") }
            assertTrue("Addon capability switch should be visible", toggle != null)
            toggle!!.performClick()

            assertTrue("Capability change should persist immediately", !Config.snapshot().addons.single().useCatalogs)
            assertSame(root, SettingsDialogHost.currentScreenRoot())
            assertTrue("The updated switch should remain visible", root?.let { findSwitch(it, "Catalogs and search, off") } != null)
            assertTrue("Catalog visibility should disappear when catalogs are disabled", !containsText(root!!, "Home catalogs to show"))
        } finally {
            SettingsDialogHost.dismiss()
            Config.replace(previous)
            HomeRefreshNotice.clear()
        }
    }

    @Test
    fun addonTimeoutOptionsAreInlineAndSaveImmediately() {
        val ctx = RuntimeEnvironment.getApplication()
        val previous = Config.snapshot()
        val addon = AddonConfig(id = "timeout-addon", url = "https://example.test", name = "Timeout addon")
        try {
            Config.replace(Settings(addons = mutableListOf(addon)))
            AddonsSettingsScreen.showAddon(ctx, addon)
            val root = SettingsDialogHost.currentScreenRoot()!!
            val tenSeconds = findText(root, "10s")
            assertTrue("The per-addon timeout option should be inline", tenSeconds != null)
            tenSeconds!!.performClick()

            assertEquals(10, Config.snapshot().addons.single().timeoutSec ?: -1)
            assertSame("Selecting an inline timeout should keep the same settings screen", root, SettingsDialogHost.currentScreenRoot())
            assertTrue("The selected option should be announced", findByDescription(root, "10s, selected") != null)
        } finally {
            SettingsDialogHost.dismiss()
            Config.replace(previous)
        }
    }

    @Test
    fun hubSearchForAnAddonOpensItsDetailScreenDirectly() {
        val ctx = RuntimeEnvironment.getApplication()
        val previous = Config.snapshot()
        val addon = AddonConfig(id = "deep-link-addon", url = "https://example.test", name = "Direct target")
        try {
            Config.replace(Settings(addons = mutableListOf(addon)))
            val result = SettingsSearchIndex.items(ctx).first { it.title == addon.name }
            result.onClick!!.invoke()

            val root = SettingsDialogHost.currentScreenRoot()!!
            assertTrue("Search result should open addon controls directly", containsText(root, "Request timeout"))
            assertTrue(containsText(root, "Manifest URL"))
        } finally {
            SettingsDialogHost.dismiss()
            Config.replace(previous)
        }
    }

    @Test
    fun settingsHubUsesTheSpecifiedTopLevelGroups() {
        val ctx = RuntimeEnvironment.getApplication()
        val previous = Config.snapshot()
        try {
            Config.replace(Settings())
            MainMenuSettingsScreen.show(ctx)
            val root = SettingsDialogHost.currentScreenRoot()!!

            assertTrue(containsText(root, "SOURCES"))
            assertTrue(containsText(root, "STREAMS"))
            assertTrue(containsText(root, "BEHAVIOR"))
            assertTrue(containsText(root, "DATA"))
            assertTrue("The reset entry belongs in Data", containsText(root, "Danger zone"))
            assertTrue("The old App group should not remain", !containsText(root, "APP"))
        } finally {
            SettingsDialogHost.dismiss()
            Config.replace(previous)
        }
    }

    @Test
    fun homeRefreshNoticeOnlyDescribesTheRefreshAction() {
        val ctx = RuntimeEnvironment.getApplication()
        HomeRefreshNotice.mark()
        try {
            settingsPage(ctx, "test:refresh-notice", "Refresh-dependent settings", null, null, showRefreshNotice = true) { _, _ -> }
            val root = SettingsDialogHost.currentScreenRoot()!!
            assertTrue(containsText(root, "Refresh the home page to apply changes."))
            assertTrue(!containsText(root, "Changes saved"))
        } finally {
            SettingsDialogHost.dismiss()
            HomeRefreshNotice.clear()
        }
    }

    @Test
    fun addonPromptSuggestsClipboardManifestAndShowsInlineUrlValidation() {
        val ctx = RuntimeEnvironment.getApplication()
        val clipboard = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        clipboard.setPrimaryClip(ClipData.newPlainText("manifest", "stremio://example.test/addon/manifest.json?token=secret"))
        var saved: String? = null
        try {
            prompt(
                ctx,
                "Add addon",
                "Paste a manifest URL.",
                "",
                false,
                showPasteButton = true,
                validate = { value -> if (Urls.isValidAddonUrl(value)) null else "Enter a valid addon link." },
            ) { value -> saved = value }

            val root = SettingsDialogHost.currentScreenRoot()!!
            val suggestion = findText(root, "Manifest link found in clipboard · Use")
            assertTrue("A manifest-looking clipboard link should be offered without displaying it", suggestion != null)
            suggestion!!.performClick()
            val input = findTag<EditText>(root, "settings.input")!!
            assertEquals("stremio://example.test/addon/manifest.json?token=secret", input.text.toString())

            input.setText("ftp://example.test/addon")
            findText(root, "SAVE")!!.performClick()
            val validation = findTag<TextView>(root, "settings.validation-error")!!
            assertEquals(View.VISIBLE, validation.visibility)
            assertEquals("Enter a valid addon link.", validation.text.toString())

            input.setText("https://example.test/addon/manifest.json?token=secret")
            findText(root, "SAVE")!!.performClick()
            assertEquals(View.GONE, validation.visibility)
            assertEquals("https://example.test/addon/manifest.json?token=secret", saved)
        } finally {
            SettingsDialogHost.dismiss()
            clipboard.setPrimaryClip(ClipData.newPlainText("", ""))
        }
    }

    @Test
    fun behaviorSubtitleLanguagesAndCustomTimeoutReturnToBehaviorOnSave() {
        val ctx = RuntimeEnvironment.getApplication()
        val previous = Config.snapshot()
        val clean = Settings()
        var againCalls = 0
        val body = vertical(ctx)
        behaviorBody(ctx, palette(ctx), clean, body) { againCalls++ }
        val root = screenWithBody(ctx, body)
        try {
            Config.replace(clean)
            SettingsDialogHost.show(ctx, "page:behavior", root)

            findByDescription(root, "Languages, All")!!.performClick()
            val pickerRoot = SettingsDialogHost.currentScreenRoot()!!
            assertTrue(SettingsDialogHost.isCurrent("string-picker:Subtitle languages"))
            findText(pickerRoot, "SAVE")!!.performClick()
            assertEquals("Saving subtitle languages should navigate back", 1, againCalls)

            findText(root, "Custom")!!.performClick()
            val customRoot = SettingsDialogHost.currentScreenRoot()!!
            assertTrue(SettingsDialogHost.isCurrent("bounded-number:Custom request timeout"))
            findFirstEditText(customRoot)!!.setText("45")
            findText(customRoot, "SAVE")!!.performClick()
            assertEquals("Saving custom timeout should navigate back", 2, againCalls)
            assertEquals(45, Config.snapshot().timeoutSec)
        } finally {
            SettingsDialogHost.dismiss()
            Config.replace(previous)
        }
    }

    @Test
    fun customLinkInformationPickerReturnsToLinkDesignOnSave() {
        val ctx = RuntimeEnvironment.getApplication()
        val previous = Config.snapshot()
        val custom = previous.copy(
            streamFormat = previous.streamFormat.copy(enabled = true, designPreset = "CUSTOM"),
            detailedLabels = true,
        )
        try {
            Config.replace(custom)
            FormatterSettingsScreen.show(ctx)
            val root = SettingsDialogHost.currentScreenRoot()!!
            findByDescription(root, "Information to show, ${StreamFormatFields.defaultOrder.size} fields")!!.performClick()

            val multiRoot = SettingsDialogHost.currentScreenRoot()!!
            assertTrue(SettingsDialogHost.isCurrent("multi:Information to display"))
            findText(multiRoot, "SAVE")!!.performClick()
            assertTrue("Saving link fields should return to link design page", SettingsDialogHost.isCurrent("page:link-design"))
        } finally {
            SettingsDialogHost.dismiss()
            Config.replace(previous)
        }
    }

    @Test
    fun stringListPickerCustomValueSelectsExistingOptionCaseInsensitively() {
        val ctx = RuntimeEnvironment.getApplication()
        var saved: List<String> = emptyList()
        try {
            stringListPicker(
                ctx,
                "Languages",
                "Pick languages",
                listOf(StringListOption("en", "English (en)")),
                emptyList(),
            ) { values -> saved = values }

            val pickerRoot = SettingsDialogHost.currentScreenRoot()!!
            findText(pickerRoot, "+ Custom")!!.performClick()
            val promptRoot = SettingsDialogHost.currentScreenRoot()!!
            findTag<EditText>(promptRoot, "settings.input")!!.setText("EN")
            findText(promptRoot, "SAVE")!!.performClick()

            val updatedPicker = SettingsDialogHost.currentScreenRoot()!!
            findText(updatedPicker, "SAVE")!!.performClick()
            assertEquals(listOf("en"), saved)
        } finally {
            SettingsDialogHost.dismiss()
        }
    }

    @Test
    fun filtersSettingsPreventsUncheckingLastSelectedResolution() {
        val ctx = RuntimeEnvironment.getApplication()
        val previous = Config.snapshot()
        val singleRes = Settings(filter = FilterSettings(allowedResolutions = mutableListOf(1080)))
        try {
            Config.replace(singleRes)
            FiltersSettingsScreen.show(ctx)
            val root = SettingsDialogHost.currentScreenRoot()!!
            findText(root, "1080p")!!.performClick()
            Shadows.shadowOf(Looper.getMainLooper()).idle()

            assertEquals(listOf(1080), Config.snapshot().filter.allowedResolutions)
            assertEquals("Keep at least one resolution selected.", ShadowToast.getTextOfLatestToast())
        } finally {
            SettingsDialogHost.dismiss()
            Config.replace(previous)
        }
    }

    @Test
    fun catalogRowsBySourceMaterializesRowsBeyondFirstPageAndHidesDragHandles() {
        val ctx = RuntimeEnvironment.getApplication()
        val previous = Config.snapshot()
        val addon1Catalogs = (1..30).joinToString(",") { """{"type":"movie","id":"c1_$it","name":"Row1 $it"}""" }
        val addon2Catalogs = (1..30).joinToString(",") { """{"type":"movie","id":"c2_$it","name":"Row2 $it"}""" }
        val addon1 = AddonConfig(
            id = "a1", url = "https://a1.test", name = "SourceOne",
            manifest = """{"id":"a1","name":"SourceOne","version":"1.0","resources":["catalog"],"types":["movie"],"catalogs":[$addon1Catalogs]}""",
        )
        val addon2 = AddonConfig(
            id = "a2", url = "https://a2.test", name = "SourceTwo",
            manifest = """{"id":"a2","name":"SourceTwo","version":"1.0","resources":["catalog"],"types":["movie"],"catalogs":[$addon2Catalogs]}""",
        )
        try {
            ExternalHomeRowsCache.loadAsync()
            val deadline = System.currentTimeMillis() + 3_000L
            while (ExternalHomeRowsCache.snapshotIfFresh() == null && System.currentTimeMillis() < deadline) {
                Thread.sleep(10L)
            }
            assertTrue("ExternalHomeRowsCache should warm before opening homepage rows", ExternalHomeRowsCache.snapshotIfFresh() != null)
            Config.replace(Settings(addons = mutableListOf(addon1, addon2)))
            CatalogRowsSettingsScreen.show(ctx)
            val root = SettingsDialogHost.currentScreenRoot()!!
            findText(root, "By source")!!.performClick()

            assertTrue("Rows past initial page size should appear in By source", containsText(root, "Row2 30 - Movies"))
            val dragHandle = findByDescription(root, "Drag to change position of Row1 1 - Movies")
            assertEquals(View.GONE, dragHandle?.visibility)
        } finally {
            SettingsDialogHost.dismiss()
            Config.replace(previous)
        }
    }

    @Test
    fun addonsSettingsHidesDragHandlesWhileFiltering() {
        val ctx = RuntimeEnvironment.getApplication()
        val previous = Config.snapshot()
        val a1 = AddonConfig(id = "a1", url = "https://a1.test", name = "Alpha")
        val a2 = AddonConfig(id = "a2", url = "https://a2.test", name = "Beta", enabled = false)
        try {
            Config.replace(Settings(addons = mutableListOf(a1, a2)))
            AddonsSettingsScreen.show(ctx)
            val root = SettingsDialogHost.currentScreenRoot()!!
            val alphaHandle = findByDescription(root, "Drag to change priority for Alpha")!!
            assertEquals(View.VISIBLE, alphaHandle.visibility)

            findText(root, "Enabled")!!.performClick()
            assertEquals(View.GONE, alphaHandle.visibility)
            val betaRow = findTag<View>(root, a2.id)
            assertEquals(View.GONE, betaRow?.visibility)
        } finally {
            SettingsDialogHost.dismiss()
            Config.replace(previous)
        }
    }

    @Test
    fun multiPickerAllAndNoneOnlyAffectSearchFilteredItems() {
        val ctx = RuntimeEnvironment.getApplication()
        val labels = listOf("Alpha 1", "Alpha 2", "Beta 1", "Beta 2", "Beta 3", "Beta 4", "Beta 5", "Beta 6")
        val initial = listOf(true, false, false, true, false, false, false, false)
        var saved: List<Boolean> = emptyList()
        try {
            multi(ctx, "Pick items add", labels, initial) { chosen -> saved = chosen }
            val root = SettingsDialogHost.currentScreenRoot()!!
            findTag<EditText>(root, "settings.search")!!.setText("Beta")
            findText(root, "All")!!.performClick()
            findText(root, "SAVE")!!.performClick()

            assertEquals(
                listOf(true, false, true, true, true, true, true, true),
                saved,
            )

            multi(ctx, "Pick items clear", labels, listOf(true, false, true, true, false, false, false, false)) { chosen -> saved = chosen }
            val root2 = SettingsDialogHost.currentScreenRoot()!!
            findTag<EditText>(root2, "settings.search")!!.setText("Beta")
            findText(root2, "None")!!.performClick()
            findText(root2, "SAVE")!!.performClick()

            assertEquals(
                listOf(true, false, false, false, false, false, false, false),
                saved,
            )
        } finally {
            SettingsDialogHost.dismiss()
        }
    }

    @Test
    fun keywordListAndNumberValidateInlineWithoutReopeningPrompt() {
        val ctx = RuntimeEnvironment.getApplication()
        var savedKeywords: List<String>? = null
        var savedNumber: Int? = null
        try {
            keywordList(ctx, "Exclude", "Enter comma-separated keywords", "") { savedKeywords = it }
            val kwRoot = SettingsDialogHost.currentScreenRoot()!!
            findTag<EditText>(kwRoot, "settings.input")!!.setText("/[unclosed/")
            findText(kwRoot, "SAVE")!!.performClick()
            val kwError = findTag<TextView>(kwRoot, "settings.validation-error")!!
            assertEquals(View.VISIBLE, kwError.visibility)
            assertSame(kwRoot, SettingsDialogHost.currentScreenRoot())
            assertEquals(null, savedKeywords)

            findTag<EditText>(kwRoot, "settings.input")!!.setText("TS, CAM")
            findText(kwRoot, "SAVE")!!.performClick()
            assertEquals(listOf("TS", "CAM"), savedKeywords)

            number(ctx, "Max links", 5) { savedNumber = it }
            val numRoot = SettingsDialogHost.currentScreenRoot()!!
            val numInput = findTag<EditText>(numRoot, "settings.input")!!
            numInput.setText("")
            findText(numRoot, "SAVE")!!.performClick()
            val numError = findTag<TextView>(numRoot, "settings.validation-error")!!
            assertEquals(View.VISIBLE, numError.visibility)
            assertSame(numRoot, SettingsDialogHost.currentScreenRoot())
            assertEquals(null, savedNumber)

            numInput.setText("999999999999")
            findText(numRoot, "SAVE")!!.performClick()
            assertEquals(View.VISIBLE, numError.visibility)
            assertEquals("That number is invalid or too large.", numError.text.toString())
            assertEquals(null, savedNumber)

            numInput.setText("12")
            findText(numRoot, "SAVE")!!.performClick()
            assertEquals(12, savedNumber)
        } finally {
            SettingsDialogHost.dismiss()
        }
    }

    @Test
    fun filtersSettingsAnyResetButtonSelectsAllResolutions() {
        val ctx = RuntimeEnvironment.getApplication()
        val previous = Config.snapshot()
        val singleRes = Settings(filter = FilterSettings(allowedResolutions = mutableListOf(1080)))
        try {
            Config.replace(singleRes)
            FiltersSettingsScreen.show(ctx)
            val root = SettingsDialogHost.currentScreenRoot()!!
            findText(root, "Any (reset all)")!!.performClick()

            assertTrue(Config.snapshot().filter.allowedResolutions.isEmpty())
            assertTrue(containsText(root, "Any"))
            assertFalse(containsText(root, "1 selected"))
        } finally {
            SettingsDialogHost.dismiss()
            Config.replace(previous)
        }
    }

    @Test
    fun settingsDialogHostWrapsScreenInOuterFallbackScrollWhileKeepingRoot() {
        val ctx = RuntimeEnvironment.getApplication()
        val (root, _) = screen(ctx, "Inside body")
        try {
            SettingsDialogHost.show(ctx, "test:outer-scroll", root)
            assertSame(root, SettingsDialogHost.currentScreenRoot())
            val outerParent = root.parent as? View
            assertEquals("settings.outer-scroll", outerParent?.tag)
            assertTrue(outerParent is ScrollView)
        } finally {
            SettingsDialogHost.dismiss()
        }
    }

    @Test
    fun freshConfigInitHasNoBuiltInAddons() {
        val ctx = RuntimeEnvironment.getApplication()
        val previous = Config.snapshot()
        val prefs = ctx.applicationContext.getSharedPreferences("multistremio", Context.MODE_PRIVATE)
        val previousRaw = prefs.getString("settings_v1", null)
        try {
            Config.awaitPersistence()
            prefs.edit().remove("settings_v1").commit()
            Config.init(ctx)
            assertTrue("Extension must not pre-install any built-in addons", Config.snapshot().addons.isEmpty())
        } finally {
            if (previousRaw == null) {
                prefs.edit().remove("settings_v1").commit()
            } else {
                prefs.edit().putString("settings_v1", previousRaw).commit()
            }
            Config.replace(previous)
        }
    }

    private fun screenWithBody(ctx: android.content.Context, body: LinearLayout): LinearLayout {
        val root = vertical(ctx)
        val scroll = ScrollView(ctx)
        scroll.addView(body)
        root.addView(scroll)
        return root
    }

    private fun findFirstEditText(view: View): EditText? {
        if (view is EditText) return view
        if (view !is ViewGroup) return null
        for (index in 0 until view.childCount) findFirstEditText(view.getChildAt(index))?.let { return it }
        return null
    }

    private fun findSwitch(view: View, description: String): Switch? {
        if (view is Switch && view.contentDescription == description) return view
        if (view !is ViewGroup) return null
        for (index in 0 until view.childCount) findSwitch(view.getChildAt(index), description)?.let { return it }
        return null
    }

    private fun findByDescription(view: View, description: String): View? {
        if (view.contentDescription == description) return view
        if (view !is ViewGroup) return null
        for (index in 0 until view.childCount) findByDescription(view.getChildAt(index), description)?.let { return it }
        return null
    }

    private fun findText(view: View, value: String): TextView? {
        if (view is TextView && view.text.toString() == value) return view
        if (view !is ViewGroup) return null
        for (index in 0 until view.childCount) findText(view.getChildAt(index), value)?.let { return it }
        return null
    }

    @Suppress("UNCHECKED_CAST")
    private fun <T : View> findTag(view: View, value: String): T? {
        if (view.tag == value) return view as? T
        if (view !is ViewGroup) return null
        for (index in 0 until view.childCount) findTag<T>(view.getChildAt(index), value)?.let { return it }
        return null
    }

    private fun containsText(view: View, expected: String): Boolean {
        if (view is TextView && view.text.toString() == expected) return true
        if (view !is ViewGroup) return false
        return (0 until view.childCount).any { containsText(view.getChildAt(it), expected) }
    }
}
