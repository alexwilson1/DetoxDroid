package com.flx_apps.digitaldetox.ui.screens.usage_stats

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.flx_apps.digitaldetox.R
import com.flx_apps.digitaldetox.bypass.ColorReason
import com.flx_apps.digitaldetox.data.ColorTime

private const val TOP_APPS = 5

/** Less than this is an app on its way in or out, not worth a line. */
private const val MIN_REASON_MS = 1_000L

/** Why the apps that a group turns gray were gray or in color, altogether and app by app. */
@Composable
fun ColorTimeCard(times: List<ColorTime>, asks: Int, appLabels: Map<String, String>) {
    StatsCard {
        Text(stringResource(R.string.colorTime_title), style = MaterialTheme.typography.titleSmall)
        val total = times.sumOf { it.timeMs }
        if (total < MIN_REASON_MS) {
            Secondary(stringResource(R.string.colorTime_empty))
            return@StatsCard
        }
        val inColor = times.filter { it.reason != ColorReason.GRAY.name }.sumOf { it.timeMs }
        Text(
            text = stringResource(R.string.colorTime_inColor, duration(inColor)),
            style = MaterialTheme.typography.headlineSmall.copy(fontWeight = FontWeight.Bold)
        )
        Secondary(stringResource(R.string.colorTime_total, duration(total)))
        if (asks > 0) Secondary(pluralStringResource(R.plurals.colorTime_asks, asks, asks))

        HorizontalDivider(modifier = Modifier.padding(vertical = 4.dp))
        byReason(times).forEach { (reason, ms) ->
            ValueRow(stringResource(reason.labelRes), duration(ms))
        }

        HorizontalDivider(modifier = Modifier.padding(vertical = 4.dp))
        Secondary(stringResource(R.string.colorTime_apps))
        times.groupBy { it.packageName }.toList()
            .sortedByDescending { (_, ofApp) -> ofApp.sumOf { it.timeMs } }
            .take(TOP_APPS)
            .forEach { (app, ofApp) ->
                ValueRow(appLabels[app] ?: app, duration(ofApp.sumOf { it.timeMs }))
                Secondary(
                    byReason(ofApp).map { (reason, ms) ->
                        "${stringResource(reason.shortLabelRes)} ${duration(ms)}"
                    }.joinToString(" · ")
                )
            }
    }
}

private fun byReason(times: List<ColorTime>): List<Pair<ColorReason, Long>> = times
    .groupBy { time -> ColorReason.entries.firstOrNull { it.name == time.reason } }
    .mapNotNull { (reason, ofReason) -> reason?.let { it to ofReason.sumOf { t -> t.timeMs } } }
    .filter { it.second >= MIN_REASON_MS }
    .sortedByDescending { it.second }

@get:StringRes
private val ColorReason.labelRes: Int
    get() = when (this) {
        ColorReason.GRAY -> R.string.colorTime_gray
        ColorReason.ASKED -> R.string.colorTime_asked
        ColorReason.PAUSED -> R.string.colorTime_paused
        ColorReason.ALLOWANCE -> R.string.colorTime_allowance
        ColorReason.OUT_OF_SCHEDULE -> R.string.colorTime_outOfSchedule
        ColorReason.GROUP_OFF -> R.string.colorTime_groupOff
        ColorReason.FILTER_OFF -> R.string.colorTime_filterOff
        ColorReason.NOT_FULL_SCREEN -> R.string.colorTime_notFullScreen
        ColorReason.STOPPED -> R.string.colorTime_stopped
        ColorReason.UNEXPLAINED -> R.string.colorTime_unexplained
    }

@get:StringRes
private val ColorReason.shortLabelRes: Int
    get() = when (this) {
        ColorReason.GRAY -> R.string.colorTime_gray_short
        ColorReason.ASKED -> R.string.colorTime_asked_short
        ColorReason.PAUSED -> R.string.colorTime_paused_short
        ColorReason.ALLOWANCE -> R.string.colorTime_allowance_short
        ColorReason.OUT_OF_SCHEDULE -> R.string.colorTime_outOfSchedule_short
        ColorReason.GROUP_OFF -> R.string.colorTime_groupOff_short
        ColorReason.FILTER_OFF -> R.string.colorTime_filterOff_short
        ColorReason.NOT_FULL_SCREEN -> R.string.colorTime_notFullScreen_short
        ColorReason.STOPPED -> R.string.colorTime_stopped_short
        ColorReason.UNEXPLAINED -> R.string.colorTime_unexplained_short
    }
