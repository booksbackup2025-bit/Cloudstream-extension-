package com.multistremio

import android.content.Context
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.LinearLayout

internal object DangerZoneSettingsScreen {
    fun show(ctx: Context) {
        val colors = palette(ctx)
        val safetyBanner = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(ctx, 13), dp(ctx, 11), dp(ctx, 13), dp(ctx, 11))
            background = cardDrawable(ctx, colors.dangerContainer, withAlpha(colors.danger, 90), 14)
            SettingsIcons.ALL["shield"]?.let { path ->
                addView(ImageView(ctx).apply {
                    setImageDrawable(IconDrawable(path, colors.danger))
                    importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
                }, LinearLayout.LayoutParams(dp(ctx, 20), dp(ctx, 20)).apply { marginEnd = dp(ctx, 10) })
            }
            addView(vertical(ctx).apply {
                addView(text(ctx, "Protected by automatic snapshots", 12.5f, colors.danger, true))
                addView(text(ctx, "Addension creates an automatic backup before any reset completes. Recover it anytime in Backup and restore.", 11.5f, colors.secondary).apply {
                    setPadding(0, dp(ctx, 2), 0, 0)
                })
            }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        }

        val items = listOf(
            SettingItem(
                title = "Reset filters and sorting",
                summary = "Restore default filter and sort settings. Addons and homepage rows stay saved.",
                type = SettingItemType.Navigate,
                danger = true,
                icon = "refresh",
                section = "Narrow resets",
                onClick = {
                    confirm(ctx, "Reset filters and sorting?", "Your addons, profiles and homepage rows are kept.", onCancel = { show(ctx) }) {
                        if (AutomaticBackupStore(ctx).create("Before filters and sorting reset", Config.snapshot()) == null) {
                            toast(ctx, "Reset cancelled because the automatic backup could not be saved.")
                            show(ctx)
                            return@confirm
                        }
                        Config.update {
                            filter = FilterSettings()
                            sort = SortSettings()
                            filterPreset = "BALANCED"
                        }
                        toast(ctx, "Filters and sorting reset.")
                        show(ctx)
                    }
                },
            ),
            SettingItem(
                title = "Reset homepage row order",
                summary = "Return rows to their default order. Visibility and names are kept.",
                type = SettingItemType.Navigate,
                danger = true,
                icon = "rows",
                section = "Narrow resets",
                onClick = {
                    confirm(ctx, "Reset homepage row order?", "Row visibility and custom names remain saved.", onCancel = { show(ctx) }) {
                        if (AutomaticBackupStore(ctx).create("Before homepage row order reset", Config.snapshot()) == null) {
                            toast(ctx, "Reset cancelled because the automatic backup could not be saved.")
                            show(ctx)
                            return@confirm
                        }
                        Config.update { catalogOrder.clear() }
                        HomeRefreshNotice.mark()
                        toast(ctx, "Homepage row order reset.")
                        show(ctx)
                    }
                },
            ),
            SettingItem(
                title = "Remove ALL addons and settings",
                summary = "Clear every addon, homepage row, filter, profile, preference and custom link design.",
                type = SettingItemType.Value,
                valueLabel = "Delete",
                section = "Danger zone",
                danger = true,
                icon = "trash",
                searchKeywords = listOf("remove", "delete", "clear", "all", "factory reset", "danger"),
                onClick = {
                    prompt(
                        ctx,
                        "Confirm full reset",
                        "An automatic backup must be saved first. Type RESET to remove everything from this device.",
                        "",
                        false,
                        onCancel = { show(ctx) },
                    ) { confirmation ->
                        if (confirmation.trim() != "RESET") {
                            toast(ctx, "Reset cancelled. Type RESET exactly to continue.")
                            show(ctx)
                        } else {
                            val backup = AutomaticBackupStore(ctx).create("Before full reset", Config.snapshot())
                            if (backup == null) {
                                toast(ctx, "Reset cancelled because the automatic backup could not be saved.")
                                show(ctx)
                                return@prompt
                            }
                            Config.replace(Settings(seeded = true))
                            HomeRefreshNotice.mark()
                            toast(ctx, "Addension was reset. Use Backup and restore to recover settings if needed.")
                            MainMenuSettingsScreen.show(ctx)
                        }
                    }
                },
            ),
        )
        settingMenu(
            ctx = ctx,
            title = "Danger zone",
            items = items,
            back = { MainMenuSettingsScreen.show(ctx) },
            description = "Destructive actions are kept separate from backup and restore.",
            eyebrow = "ADDENSION  /  DATA",
            headerBadge = "Caution",
            heroView = safetyBanner,
        )
    }
}
