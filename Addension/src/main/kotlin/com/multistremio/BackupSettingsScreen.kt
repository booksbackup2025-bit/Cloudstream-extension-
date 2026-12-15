package com.multistremio

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent

internal object BackupSettingsScreen {
    fun show(ctx: Context) = backupMenu(ctx, fullBackupMode = false)

    private fun backupMenu(ctx: Context, fullBackupMode: Boolean = false) {
        val again = { backupMenu(ctx, fullBackupMode) }

        fun copyBackup(includeAddonUrls: Boolean) {
            val payload = createBackup(ctx, includeAddonUrls) ?: return
            runCatching {
                val manager = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                manager.setPrimaryClip(ClipData.newPlainText("Addension backup", payload))
            }.onSuccess {
                toast(
                    ctx,
                    if (includeAddonUrls) {
                        "Full backup copied. The clipboard contains private addon URLs and may contain access keys."
                    } else {
                        "Preferences-only backup copied. Addon sources and imported extension rows were excluded."
                    },
                )
                settingsMainHandler.post { backupMenu(ctx, fullBackupMode) }
            }.onFailure {
                toast(ctx, "Could not copy the backup to the clipboard")
            }
        }

        fun exportBackupFile(includeAddonUrls: Boolean) {
            val payload = createBackup(ctx, includeAddonUrls) ?: return
            BackupFileTransfer.exportText(ctx, payload) {
                settingsMainHandler.post { backupMenu(ctx, fullBackupMode) }
            }
        }

        fun shareBackup(includeAddonUrls: Boolean) {
            val payload = createBackup(ctx, includeAddonUrls) ?: return
            val send = Intent(Intent.ACTION_SEND).apply {
                type = "text/plain"
                putExtra(Intent.EXTRA_SUBJECT, "Addension backup")
                putExtra(Intent.EXTRA_TEXT, payload)
            }
            runCatching { ctx.startActivity(Intent.createChooser(send, "Share Addension backup")) }
                .onFailure { toast(ctx, "Could not open the share sheet") }
        }

        val snapshotCount = AutomaticBackupStore(ctx).list().size
        settingsPage(
            ctx,
            key = "backup",
            title = "Backup and restore",
            description = "Export a backup, restore a file or clipboard copy, or recover an earlier snapshot.",
            back = { MainMenuSettingsScreen.show(ctx) },
            eyebrow = "ADDENSION  /  DATA",
            headerBadge = "$snapshotCount snapshots",
        ) { body, colors ->
            val privacyNote = if (fullBackupMode) {
                "Everything includes addon URLs and cached manifests, which may contain private access keys. Share carefully."
            } else {
                "Preferences only excludes addon URLs, cached manifests, and imported homepage row references. Sources must be added again after restore."
            }
            val modeCard = settingsCard(ctx, colors)
            addCardRow(ctx, colors, modeCard, controlBlock(
                ctx, colors, "Backup contents", if (fullBackupMode) "Everything" else "Preferences only",
                "Choose whether private addon URLs are included in exports.",
                segmentedControl(ctx, colors, listOf("Preferences only", "Everything"), if (fullBackupMode) 1 else 0) { index ->
                    backupMenu(ctx, index == 1)
                },
            ))
            body.addView(modeCard, android.widget.LinearLayout.LayoutParams(
                android.view.ViewGroup.LayoutParams.MATCH_PARENT,
                android.view.ViewGroup.LayoutParams.WRAP_CONTENT,
            ).apply { bottomMargin = dp(ctx, 8) })

            val noticeBanner = android.widget.LinearLayout(ctx).apply {
                orientation = android.widget.LinearLayout.HORIZONTAL
                gravity = android.view.Gravity.CENTER_VERTICAL
                setPadding(dp(ctx, 12), dp(ctx, 10), dp(ctx, 12), dp(ctx, 10))
                val toneBg = if (fullBackupMode) colors.warningContainer else colors.surfaceTinted
                val toneFg = if (fullBackupMode) colors.warning else colors.accent
                background = cardDrawable(ctx, toneBg, withAlpha(toneFg, 85), 14)
                val iconName = if (fullBackupMode) "alert" else "shield"
                SettingsIcons.ALL[iconName]?.let { path ->
                    addView(android.widget.ImageView(ctx).apply {
                        setImageDrawable(IconDrawable(path, toneFg))
                        importantForAccessibility = android.view.View.IMPORTANT_FOR_ACCESSIBILITY_NO
                    }, android.widget.LinearLayout.LayoutParams(dp(ctx, 18), dp(ctx, 18)).apply {
                        marginEnd = dp(ctx, 10)
                    })
                }
                addView(text(ctx, privacyNote, 11.5f, if (fullBackupMode) colors.primary else colors.secondary),
                    android.widget.LinearLayout.LayoutParams(0, android.view.ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            }
            body.addView(noticeBanner, android.widget.LinearLayout.LayoutParams(
                android.view.ViewGroup.LayoutParams.MATCH_PARENT,
                android.view.ViewGroup.LayoutParams.WRAP_CONTENT,
            ).apply { bottomMargin = dp(ctx, 4) })

            body.addView(sectionLabel(ctx, colors, "Export"))
            val actions = settingsCard(ctx, colors)
            fun addAction(title: String, summary: String, value: String, action: () -> Unit) {
                addCardRow(ctx, colors, actions, valueRow(
                    ctx, colors, title, summary, value,
                    tone = if (fullBackupMode) StatusTone.Warning else StatusTone.Accent,
                    onClick = action,
                ))
            }
            val fullWarning = "This backup contains addon URLs or access keys. Save it somewhere private."
            addAction("Save to file", "Export a TXT backup through the system file picker", "Export") {
                if (fullBackupMode) confirm(ctx, "Export full backup?", fullWarning, onCancel = again) {
                    exportBackupFile(includeAddonUrls = true)
                } else exportBackupFile(includeAddonUrls = false)
            }
            addAction("Share backup", "Open the system share sheet", "Share") {
                if (fullBackupMode) confirm(ctx, "Share full backup?", fullWarning, onCancel = again) {
                    shareBackup(includeAddonUrls = true)
                } else shareBackup(includeAddonUrls = false)
            }
            addAction("Copy backup", "Copy the selected backup contents to the clipboard", "Copy") {
                if (fullBackupMode) confirm(ctx, "Copy full backup?", fullWarning, onCancel = again) {
                    copyBackup(includeAddonUrls = true)
                } else copyBackup(includeAddonUrls = false)
            }
            body.addView(actions, android.widget.LinearLayout.LayoutParams(
                android.view.ViewGroup.LayoutParams.MATCH_PARENT,
                android.view.ViewGroup.LayoutParams.WRAP_CONTENT,
            ).apply { bottomMargin = dp(ctx, 4) })

            body.addView(sectionLabel(ctx, colors, "Restore"))
            val restore = settingsCard(ctx, colors)
            addCardRow(ctx, colors, restore, valueRow(
                ctx, colors, "Restore from file", "Choose a backup TXT or older settings JSON", "Open",
            ) { BackupFileTransfer.importText(ctx) { contents -> restoreBackupText(ctx, contents, again) } })
            addCardRow(ctx, colors, restore, valueRow(
                ctx, colors, "Paste backup", "Restore a copied backup or older settings JSON", "Paste",
            ) {
                prompt(ctx, "Restore backup from clipboard", "Paste an Addension backup or settings JSON. This replaces current settings.", "", false,
                    onCancel = again, showPasteButton = true) { pasted -> restoreBackupText(ctx, pasted, again) }
            })
            addCardRow(ctx, colors, restore, valueRow(
                ctx, colors, "Restore a previous version", "$snapshotCount automatic snapshot(s) on this device", "History",
            ) { restoreAutomaticSnapshot(ctx, again) })
            body.addView(restore, android.widget.LinearLayout.LayoutParams(
                android.view.ViewGroup.LayoutParams.MATCH_PARENT,
                android.view.ViewGroup.LayoutParams.WRAP_CONTENT,
            ).apply { bottomMargin = dp(ctx, 6) })
        }
    }

    private fun createBackup(ctx: Context, includeAddonUrls: Boolean): String? =
        runCatching {
            SettingsBackupManager.export(Config.snapshot(), includeAddonUrls)
        }.getOrElse {
            toast(ctx, "Could not create the backup")
            null
        }

    private fun restoreAutomaticSnapshot(ctx: Context, onCancel: () -> Unit) {
        val snapshots = AutomaticBackupStore(ctx).list().sortedByDescending { it.createdAt }
        if (snapshots.isEmpty()) {
            toast(ctx, "No automatic snapshots have been saved yet.")
            onCancel()
            return
        }
        val timeFormat = java.text.SimpleDateFormat("MMM d, HH:mm", java.util.Locale.getDefault())
        choose(ctx, "Restore previous version", snapshots.map {
            "${timeFormat.format(java.util.Date(it.createdAt))} · ${it.reason}"
        }, 0, onCancel = onCancel) { index ->
            val selected = snapshots[index]
            val backup = SettingsBackupManager.parse(selected.payload)
            val restored = backup?.settings
            if (restored == null) {
                toast(ctx, "That automatic snapshot could not be read.")
                onCancel()
            } else {
                confirm(ctx, "Restore this snapshot?", "This replaces current settings. An automatic backup of the current state will be saved first.", onCancel = onCancel) {
                    if (AutomaticBackupStore(ctx).create("Before automatic snapshot restore", Config.snapshot()) == null) {
                        toast(ctx, "Restore cancelled because a backup of the current settings could not be saved.")
                        onCancel()
                        return@confirm
                    }
                    restored.seeded = true
                    Config.replace(restored)
                    HomeRefreshNotice.mark()
                    toast(ctx, "Previous version restored.")
                    MainMenuSettingsScreen.show(ctx)
                }
            }
        }
    }

    private fun restoreBackupText(ctx: Context, rawText: String, onCancel: () -> Unit) {
        val backup = SettingsBackupManager.parse(rawText)
        val restored = backup?.settings
        if (backup == null || restored == null) {
            toast(ctx, "That is not a supported Addension backup")
            onCancel()
            return
        }

        val warning = if (backup.includesAddonUrls) {
            "This backup contains addon source URLs and/or imported-extension references. They may expose access keys " +
                "or private repository addresses. It will replace all current settings."
        } else {
            "This preferences-only backup contains no addon sources or imported-extension references. " +
                "Restoring it will remove your current addons and imported homepage rows."
        }
        confirm(ctx, "Restore this backup?", warning, onCancel = onCancel) {
            if (AutomaticBackupStore(ctx).create("Before backup restore", Config.snapshot()) == null) {
                toast(ctx, "Restore cancelled because a backup of the current settings could not be saved.")
                onCancel()
                return@confirm
            }
            restored.seeded = true
            Config.replace(restored)
            HomeRefreshNotice.mark()
            toast(ctx, "Backup restored.")
            MainMenuSettingsScreen.show(ctx)
        }
    }
}
