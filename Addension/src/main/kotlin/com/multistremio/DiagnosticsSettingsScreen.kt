package com.multistremio

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.res.ColorStateList
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import kotlin.concurrent.thread
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Semaphore

internal object DiagnosticsSettingsScreen {
    private data class TitleAddonResult(
        val addonName: String,
        val elapsedMs: Long,
        val streamCount: Int?,
        val playableCount: Int?,
        val error: String? = null,
    )

    fun show(ctx: Context) {
        // Diagnostics uses a custom report view, not settingMenu's searchable list.
        SettingsDialogHost.consumeNextMenuSearch()
        streamDiagnosticsMenu(ctx)
    }

    private fun streamDiagnosticsMenu(ctx: Context) {
        val snapshot = StreamDiagnostics.latest()
        if (snapshot == null) {
            settingMenu(
                ctx = ctx,
                title = "Streaming diagnostics",
                items = listOf(
                    SettingItem(
                        title = "No completed stream lookup recorded yet",
                        summary = "Open a movie or episode and load its links first",
                        type = SettingItemType.Value,
                        valueLabel = "Idle",
                        badgeTone = StatusTone.Neutral,
                        icon = "diagnostics",
                        section = "Latest lookup",
                    ),
                    SettingItem(
                        title = "Test a title",
                        summary = "Query enabled stream addons directly with an IMDb ID",
                        type = SettingItemType.Value,
                        valueLabel = "Run",
                        badgeTone = StatusTone.Accent,
                        icon = "play",
                        section = "Live check",
                        onClick = { testTitle(ctx) },
                    ),
                ),
                back = { MainMenuSettingsScreen.show(ctx) },
                description = "Reports are kept in memory and cleared when CloudStream restarts.",
                eyebrow = "ADDENSION  /  DIAGNOSTICS",
                headerBadge = "Idle",
            )
            return
        }

        val colors = palette(ctx)
        val time = java.text.SimpleDateFormat("yyyy-MM-dd HH:mm:ss", java.util.Locale.getDefault())
            .format(java.util.Date(snapshot.startedAt))
        val root = shell(
            ctx = ctx,
            title = "Streaming diagnostics",
            description = "Latest lookup · $time · No stream URLs or access keys are stored.",
            backAction = { MainMenuSettingsScreen.show(ctx) },
            eyebrow = "ADDENSION  /  DIAGNOSTICS",
            headerBadge = "${snapshot.durationMs} ms",
        )

        fun metricTile(label: String, value: String, detail: String, tone: StatusTone = StatusTone.Accent): LinearLayout {
            val (bg, fg) = toneColors(colors, tone)
            return vertical(ctx, dp(ctx, 11)).apply {
                background = cardDrawable(ctx, colors.surface, colors.cardStroke, 14)
                addView(text(ctx, label.uppercase(), 9.5f, fg, true).apply {
                    letterSpacing = 0.08f
                })
                addView(text(ctx, value, 17f, colors.primary, true).apply {
                    setPadding(0, dp(ctx, 3), 0, dp(ctx, 2))
                })
                addView(text(ctx, detail, 11f, colors.secondary).apply {
                    maxLines = 2
                })
                // Subtle accent bar at top of tile for scannability
                addView(View(ctx).apply {
                    setBackgroundColor(withAlpha(fg, 160))
                }, 0, LinearLayout.LayoutParams(dp(ctx, 24), dp(ctx, 2)).apply {
                    bottomMargin = dp(ctx, 6)
                })
                // Keep unused bg silent or apply soft tint when accent
                if (tone == StatusTone.Warning || tone == StatusTone.Danger) {
                    background = cardDrawable(ctx, bg, withAlpha(fg, 80), 14)
                }
            }
        }

        fun metricRow(left: LinearLayout, right: LinearLayout): LinearLayout = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            addView(left, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = dp(ctx, 6) })
            addView(right, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        }

        val content = vertical(ctx)
        content.addView(metricRow(
            metricTile(
                "Emitted",
                "${snapshot.emittedLinks} / ${snapshot.playableCandidates}",
                "Kept ${snapshot.keptAfterFilters} · Hid ${snapshot.hiddenBeforeEmission}",
                if (snapshot.emittedLinks > 0) StatusTone.Success else StatusTone.Warning,
            ),
            metricTile(
                "First link",
                snapshot.timeToFirstPlayableLinkMs?.let { "$it ms" } ?: "—",
                "First batch: ${snapshot.firstBatchLinks} links",
                StatusTone.Accent,
            ),
        ), LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            bottomMargin = dp(ctx, 6)
        })
        content.addView(metricRow(
            metricTile(
                "Total duration",
                "${snapshot.durationMs} ms",
                "${snapshot.completedStreamAddons}/${snapshot.expectedStreamAddons} stream addons done",
                if (snapshot.durationMs > 4_000L) StatusTone.Warning else StatusTone.Neutral,
            ),
            metricTile(
                "Raw streams",
                "${snapshot.rawStreams}",
                "${snapshot.addonSubtitles} subtitle tracks",
                StatusTone.Neutral,
            ),
        ), LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            bottomMargin = dp(ctx, 10)
        })

        val testCard = settingsCard(ctx, colors)
        addCardRow(ctx, colors, testCard, valueRow(
            ctx, colors, "Test a title", "Query enabled stream addons directly with an IMDb ID", "Run",
        ) { testTitle(ctx) })
        content.addView(testCard, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT,
        ).apply { bottomMargin = dp(ctx, 4) })

        content.addView(sectionLabel(ctx, colors, "Pipeline timings"))
        val timingCard = settingsCard(ctx, colors)
        listOf(
            "First stream request completed" to (snapshot.timeToFirstStreamRequestCompletedMs?.let { "$it ms" } ?: "—"),
            "First playable result parsed" to (snapshot.timeToFirstPlayableResultMs?.let { "$it ms" } ?: "—"),
            "All stream addons completed" to (snapshot.timeToAllStreamAddonsCompletedMs?.let { "$it ms" } ?: "—"),
            "All playable links emitted" to (snapshot.timeToAllPlayableLinksEmittedMs?.let { "$it ms" } ?: "—"),
            "Parsing work (parallel totals)" to "${snapshot.parseWorkMs} ms",
            "Filtering, merging & sorting" to "${snapshot.pipelineMs} ms",
            "Callback emission work" to "${snapshot.emissionMs} ms",
            "External extractor resolution" to "${snapshot.extractorResolutionMs} ms",
            "Additional subtitle wait" to "${snapshot.subtitleWaitMs} ms",
            "Subtitle start / completion" to "${snapshot.timeToSubtitleRequestsStartedMs?.let { "${it}ms" } ?: "—"} / ${snapshot.timeToSubtitleCompletionMs?.let { "${it}ms" } ?: "—"}",
            "Addon requests recorded" to "${snapshot.requests.size}",
        ).forEach { (label, value) ->
            addCardRow(ctx, colors, timingCard, LinearLayout(ctx).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(ctx, 14), dp(ctx, 9), dp(ctx, 14), dp(ctx, 9))
                addView(text(ctx, label, 12.5f, colors.secondary), LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                    marginEnd = dp(ctx, 8)
                })
                addView(text(ctx, value, 12.5f, colors.primary, true))
            })
        }
        content.addView(timingCard, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT,
        ).apply { bottomMargin = dp(ctx, 4) })

        val currentConfig = Config.snapshot()
        val filterImpact = StreamDiagnostics.filterImpact(
            currentConfig.filter,
            currentConfig.addonFilterRules(),
            currentConfig.addonLimits(),
            currentConfig.addonFilterRulesById(),
            currentConfig.addonLimitsById(),
        )
        if (filterImpact != null) {
            val reasonRows = filterImpact.reasons.entries.sortedByDescending { it.value }
            content.addView(sectionLabel(ctx, colors, "Why links are hidden"))
            val reasonsCard = settingsCard(ctx, colors)
            if (reasonRows.isEmpty()) {
                addCardRow(ctx, colors, reasonsCard, LinearLayout(ctx).apply {
                    setPadding(dp(ctx, 14), dp(ctx, 12), dp(ctx, 14), dp(ctx, 12))
                    addView(text(ctx, "No playable candidates are hidden by the current filter rules.", 12.5f, colors.secondary))
                })
            } else {
                reasonRows.forEach { (reason, count) ->
                    addCardRow(ctx, colors, reasonsCard, LinearLayout(ctx).apply {
                        orientation = LinearLayout.HORIZONTAL
                        gravity = Gravity.CENTER_VERTICAL
                        setPadding(dp(ctx, 14), dp(ctx, 10), dp(ctx, 14), dp(ctx, 10))
                        addView(text(ctx, reason, 13f, colors.primary, true), LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                            marginEnd = dp(ctx, 8)
                        })
                        addView(statusBadge(ctx, colors, "$count${if (filterImpact.sampled) " est." else ""}", StatusTone.Warning))
                    })
                }
            }
            if (filterImpact.sampled) {
                addCardRow(ctx, colors, reasonsCard, LinearLayout(ctx).apply {
                    setPadding(dp(ctx, 14), dp(ctx, 8), dp(ctx, 14), dp(ctx, 10))
                    addView(text(ctx, "Estimated from ${filterImpact.sampledCandidates} of ${filterImpact.totalCandidates} candidates.", 11.5f, colors.secondary))
                })
            }
            content.addView(reasonsCard, LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ).apply { bottomMargin = dp(ctx, 4) })
        }

        content.addView(sectionLabel(ctx, colors, "Addon request timings"))
        val list = vertical(ctx)
        if (snapshot.requests.isEmpty()) {
            val emptyReq = settingsCard(ctx, colors).apply {
                setPadding(dp(ctx, 14), dp(ctx, 12), dp(ctx, 14), dp(ctx, 12))
                addView(text(ctx, "No addon request details were recorded.", 13f, colors.secondary))
            }
            list.addView(emptyReq)
        } else {
            val slowThresholdMs = 3_000L
            val maxElapsedMs = snapshot.requests.maxOfOrNull { it.elapsedMs }?.coerceAtLeast(1L) ?: 1L
            snapshot.requests.sortedWith(compareBy<StreamRequestDiagnostic> { it.status == "OK" }.thenByDescending { it.elapsedMs })
                .forEach { item ->
                    val status = item.displayStatus()
                    val tone = when {
                        item.status != "OK" -> StatusTone.Danger
                        item.elapsedMs >= slowThresholdMs -> StatusTone.Warning
                        else -> StatusTone.Success
                    }
                    val card = vertical(ctx, dp(ctx, 12)).apply {
                        background = cardDrawable(ctx, colors.surface, colors.cardStroke, 14)
                        val headerRow = LinearLayout(ctx).apply {
                            orientation = LinearLayout.HORIZONTAL
                            gravity = Gravity.CENTER_VERTICAL
                            addView(text(ctx, "${item.addonName} · ${item.resource}", 13.5f, colors.primary, true),
                                LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = dp(ctx, 8) })
                            addView(statusBadge(ctx, colors, status, tone))
                        }
                        addView(headerRow)
                        addView(text(ctx, "${item.elapsedMs} ms total · ${item.queueWaitMs} ms queued", 11.5f, colors.secondary).apply {
                            setPadding(0, dp(ctx, 4), 0, 0)
                        })
                        addView(ProgressBar(ctx, null, android.R.attr.progressBarStyleHorizontal).apply {
                            max = 1_000
                            progress = ((item.elapsedMs.coerceAtMost(maxElapsedMs) * 1_000L) / maxElapsedMs).toInt()
                            progressTintList = ColorStateList.valueOf(
                                when (tone) {
                                    StatusTone.Danger -> colors.danger
                                    StatusTone.Warning -> colors.warning
                                    else -> colors.accent
                                },
                            )
                            progressBackgroundTintList = ColorStateList.valueOf(withAlpha(colors.secondary, 45))
                            contentDescription = "Response time bar, ${item.elapsedMs} milliseconds"
                        }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(ctx, 6)).apply {
                            topMargin = dp(ctx, 8)
                        })
                    }
                    list.addView(card, LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT,
                    ).apply { bottomMargin = dp(ctx, 6) })
                }
        }
        content.addView(list)

        val scrollHeight = minOf(
            dp(ctx, 460),
            (ctx.resources.displayMetrics.heightPixels * 0.62f).toInt().coerceAtLeast(dp(ctx, 200)),
        )
        val scroll = ScrollView(ctx).apply {
            isFillViewport = false
            tag = "settings.scroll"
            addView(content, ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT,
            ))
        }
        root.addView(scroll, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            scrollHeight,
        ).apply { topMargin = dp(ctx, 2) })

        val report = buildString {
            appendLine("Addension streaming diagnostics")
            appendLine("Time: $time")
            appendLine("Duration: ${snapshot.durationMs} ms")
            appendLine("Found: ${snapshot.rawStreams} raw streams")
            appendLine("Addon subtitles: ${snapshot.addonSubtitles}")
            appendLine("Playable before filters: ${snapshot.playableCandidates}")
            appendLine("Kept after filters/deduplication: ${snapshot.keptAfterFilters}")
            appendLine("Hidden by filters or deduplication: ${snapshot.hiddenBeforeEmission}")
            appendLine("First stream request completed: ${snapshot.timeToFirstStreamRequestCompletedMs?.let { "$it ms" } ?: "not recorded"}")
            appendLine("First playable result parsed: ${snapshot.timeToFirstPlayableResultMs?.let { "$it ms" } ?: "not recorded"}")
            appendLine("First playable link handed to CloudStream: ${snapshot.timeToFirstPlayableLinkMs?.let { "$it ms" } ?: "not recorded"}")
            appendLine("First batch links: ${snapshot.firstBatchLinks}")
            appendLine("Stream addons completed: ${snapshot.completedStreamAddons}/${snapshot.expectedStreamAddons}")
            appendLine("All stream addons completed: ${snapshot.timeToAllStreamAddonsCompletedMs?.let { "$it ms" } ?: "not recorded"}")
            appendLine("All playable links emitted: ${snapshot.timeToAllPlayableLinksEmittedMs?.let { "$it ms" } ?: "not recorded"}")
            appendLine("Links handed to CloudStream: ${snapshot.emittedLinks}")
            appendLine("Parsing work (parallel totals): ${snapshot.parseWorkMs} ms")
            appendLine("Filter/dedup/sort work: ${snapshot.pipelineMs} ms")
            appendLine("Callback emission work: ${snapshot.emissionMs} ms")
            appendLine("External extractor resolution: ${snapshot.extractorResolutionMs} ms")
            appendLine("Additional subtitle wait: ${snapshot.subtitleWaitMs} ms")
            appendLine("Subtitle requests started after lookup start: ${snapshot.timeToSubtitleRequestsStartedMs?.let { "$it ms" } ?: "not recorded"}")
            appendLine("Subtitle completion after lookup start: ${snapshot.timeToSubtitleCompletionMs?.let { "$it ms" } ?: "not recorded"}")
            snapshot.requests.forEach { item ->
                appendLine("${item.addonName} | ${item.resource} | ${item.displayStatus()} | ${item.elapsedMs} ms | queue wait ${item.queueWaitMs} ms")
            }
        }
        addFooter(ctx, root, "Back", {
            MainMenuSettingsScreen.show(ctx)
        }, "Copy report", {
            val clipboard = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
            clipboard?.setPrimaryClip(ClipData.newPlainText("Addension streaming diagnostics", report))
            toast(ctx, "Diagnostics copied. The report contains no addon URLs.")
        })
        SettingsDialogHost.show(ctx, "diagnostics:report", root) { MainMenuSettingsScreen.show(ctx) }
    }

    private fun testTitle(ctx: Context) {
        val settings = Config.snapshot()
        val addons = settings.addons.filter { addon ->
            addon.enabled && addon.useStreams && Config.manifestOf(addon)?.supports("stream", "movie", "tt1234567") == true
        }
        if (addons.isEmpty()) {
            toast(ctx, "No enabled addon supports movie streams.")
            return
        }
        prompt(ctx, "Test a title", "Enter an IMDb ID for a movie, such as tt1234567.", "", false,
            onCancel = { streamDiagnosticsMenu(ctx) }) { raw ->
            val id = raw.trim()
            if (!id.matches(Regex("tt[0-9]{5,12}"))) {
                toast(ctx, "Enter a valid IMDb ID beginning with tt.")
                streamDiagnosticsMenu(ctx)
                return@prompt
            }
            var hidden = false
            val progressDialog = progress(ctx, "Testing title", "Requesting streams from ${addons.size} enabled addon(s).") {
                hidden = true
            }
            thread(start = true, name = "multistremio-diagnostics-title-test") {
                val results = runBlocking {
                    addons.boundedConcurrentMap(Semaphore(settings.maxParallelAddonRequests)) { addon ->
                        val started = System.nanoTime()
                        val outcome = runCatching {
                            StremioClient.streams(
                                addon, "movie", id,
                                timeoutSec = addon.timeoutSec ?: settings.timeoutSec,
                                retryOnce = settings.retryFailedAddonOnce,
                            )
                        }
                        val elapsed = ((System.nanoTime() - started) / 1_000_000L).coerceAtLeast(0L)
                        outcome.fold(
                            onSuccess = { streams -> TitleAddonResult(
                                StreamDiagnostics.safeAddonName(addon.name), elapsed, streams.size,
                                streams.count { !it.url.isNullOrBlank() || !it.infoHash.isNullOrBlank() },
                            ) },
                            onFailure = { error -> TitleAddonResult(
                                StreamDiagnostics.safeAddonName(addon.name), elapsed, null, null,
                                error.javaClass.simpleName.take(80),
                            ) },
                        )
                    }
                }
                settingsMainHandler.post {
                    progressDialog.dismiss()
                    if (hidden) {
                        toast(ctx, "Title test finished. Reopen Diagnostics to run it again.")
                    } else showTitleTestResults(ctx, id, results)
                }
            }
        }
    }

    private fun showTitleTestResults(ctx: Context, id: String, results: List<TitleAddonResult>) {
        val colors = palette(ctx)
        val okCount = results.count { it.error == null && it.playableCount.orZero() > 0 }
        val root = shell(
            ctx = ctx,
            title = "Title test",
            description = "$id · ${results.size} enabled addon(s) checked",
            backAction = { streamDiagnosticsMenu(ctx) },
            eyebrow = "ADDENSION  /  DIAGNOSTICS",
            headerBadge = "$okCount/${results.size} playable",
        )
        val list = vertical(ctx)
        results.forEach { result ->
            val successful = result.error == null
            val hasPlayable = successful && result.playableCount.orZero() > 0
            val tone = when {
                !successful -> StatusTone.Danger
                hasPlayable -> StatusTone.Success
                else -> StatusTone.Neutral
            }
            val card = vertical(ctx, dp(ctx, 12)).apply {
                background = cardDrawable(
                    ctx,
                    if (successful) colors.surface else colors.dangerContainer,
                    if (successful) colors.cardStroke else withAlpha(colors.danger, 90),
                    14,
                )
                val headerRow = LinearLayout(ctx).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    addView(text(ctx, result.addonName, 14f, colors.primary, true),
                        LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = dp(ctx, 8) })
                    addView(statusBadge(ctx, colors, "${result.elapsedMs} ms", tone))
                }
                addView(headerRow)
                addView(text(
                    ctx,
                    result.error?.let { "Request error: $it" }
                        ?: "${result.streamCount} stream response(s) · ${result.playableCount} playable",
                    12f,
                    colors.secondary,
                ).apply { setPadding(0, dp(ctx, 4), 0, 0) })
            }
            list.addView(card, LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT,
            ).apply { bottomMargin = dp(ctx, 6) })
        }
        val scroll = ScrollView(ctx).apply {
            tag = "settings.scroll"
            addView(list, ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        }
        root.addView(scroll, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, minOf(dp(ctx, 420), dp(ctx, maxOf(140, results.size * 78))),
        ))
        val report = buildString {
            appendLine("Addension title test · $id")
            results.forEach { result ->
                appendLine("${result.addonName} | ${result.error ?: "${result.streamCount} streams, ${result.playableCount} playable"} | ${result.elapsedMs} ms")
            }
        }
        addFooter(ctx, root, "Back", { streamDiagnosticsMenu(ctx) }, "Copy report", {
            val clipboard = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
            clipboard?.setPrimaryClip(ClipData.newPlainText("Addension title test", report))
            toast(ctx, "Title test report copied. It contains no addon URLs.")
        })
        SettingsDialogHost.show(ctx, "diagnostics:title-results", root) { streamDiagnosticsMenu(ctx) }
    }

    private fun Int?.orZero(): Int = this ?: 0
}
