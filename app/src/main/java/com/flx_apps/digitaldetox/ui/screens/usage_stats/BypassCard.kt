package com.flx_apps.digitaldetox.ui.screens.usage_stats

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.flx_apps.digitaldetox.bypass.Loosening
import com.flx_apps.digitaldetox.R
import com.flx_apps.digitaldetox.bypass.BypassEnd
import com.flx_apps.digitaldetox.bypass.BypassSummary
import com.flx_apps.digitaldetox.bypass.BypassType
import com.flx_apps.digitaldetox.data.BypassEvent
import com.flx_apps.digitaldetox.rules.RuleGroups
import com.flx_apps.digitaldetox.util.toShortDurationString
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import kotlin.time.Duration.Companion.milliseconds

private const val TOP_APPS = 3
private const val HISTORY_LIMIT = 50

/** How often, how long and when the user got past their own rules in the period. */
@Composable
fun BypassCard(summary: BypassSummary, appLabels: Map<String, String>) {
    val context = LocalContext.current
    var historyShown by rememberSaveable { mutableStateOf(false) }
    StatsCard {
        Text(stringResource(R.string.bypass_title), style = MaterialTheme.typography.titleSmall)
        if (summary.events.isEmpty()) {
            Secondary(stringResource(R.string.bypass_empty))
            return@StatsCard
        }
        Text(
            text = pluralStringResource(R.plurals.bypass_count, summary.count, summary.count),
            style = MaterialTheme.typography.headlineSmall.copy(fontWeight = FontWeight.Bold)
        )
        Secondary(
            stringResource(
                R.string.bypass_total, duration(summary.totalMs), duration(summary.averageMs)
            )
        )
        if (summary.averagePlannedPauseMs != null && summary.averageActualPauseMs != null) {
            Secondary(
                stringResource(
                    R.string.bypass_planned,
                    duration(summary.averagePlannedPauseMs),
                    duration(summary.averageActualPauseMs)
                )
            )
        }

        HorizontalDivider(modifier = Modifier.padding(vertical = 4.dp))
        summary.byType.forEach {
            ValueRow(
                stringResource(it.type.labelRes),
                if (it.type == BypassType.GROUP_LOOSENED || it.type == BypassType.GROUP_DELETED) {
                    stringResource(R.string.bypass_byType_countOnly, it.count)
                } else {
                    stringResource(R.string.bypass_byType_count, it.count, duration(it.durationMs))
                }
            )
        }
        if (summary.byType.any { it.type.isGroupChange }) {
            Secondary(stringResource(R.string.bypass_groupOff_note))
        }

        if (summary.appTimes.isNotEmpty()) {
            HorizontalDivider(modifier = Modifier.padding(vertical = 4.dp))
            Secondary(stringResource(R.string.bypass_apps))
            summary.appTimes.take(TOP_APPS).forEach { (app, ms) ->
                ValueRow(appLabels[app] ?: app, duration(ms))
            }
        }

        if (summary.count > 0) {
            HorizontalDivider(modifier = Modifier.padding(vertical = 4.dp))
            Secondary(stringResource(R.string.bypass_hours))
            HourBucketsChart(
                buckets = summary.hourBuckets,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(110.dp),
                tooltipTextFor = { hour, count ->
                    context.getString(R.string.bypass_tooltip, hour, count)
                }
            )
        }

        TextButton(
            onClick = { historyShown = !historyShown }, modifier = Modifier.fillMaxWidth()
        ) {
            Text(
                stringResource(
                    if (historyShown) R.string.bypass_history_hide else R.string.bypass_history_show
                )
            )
        }
        if (historyShown) {
            summary.events.take(HISTORY_LIMIT).forEach { HistoryRow(it, appLabels) }
        }
    }
}

@Composable
private fun HistoryRow(event: BypassEvent, appLabels: Map<String, String>) {
    val type = BypassSummary.typeOf(event) ?: return
    val startedAt = Instant.ofEpochMilli(event.startedAt).atZone(ZoneId.systemDefault())
        .format(DateTimeFormatter.ofLocalizedDateTime(FormatStyle.SHORT))
    val subject = when {
        type == BypassType.GROUP_DELETED -> event.detail
        type.isGroupChange -> event.subject?.let { RuleGroups.get(it)?.name }
            ?: stringResource(R.string.bypass_deletedGroup)

        type.isForOneApp -> event.subject?.let { appLabels[it] ?: it }
            ?: stringResource(R.string.bypass_website)

        else -> null
    }
    val isInstant = type == BypassType.GROUP_LOOSENED || type == BypassType.GROUP_DELETED
    val loosened = event.detail?.takeIf { type == BypassType.GROUP_LOOSENED }?.split(',')
        ?.mapNotNull { runCatching { Loosening.valueOf(it) }.getOrNull() }
        ?.map { stringResource(it.labelRes) }?.joinToString()
    val planned = event.plannedEndAt?.let {
        stringResource(R.string.bypass_plannedFor, duration(it - event.startedAt))
    }
    val end = event.endReason
        ?.let { runCatching { BypassEnd.valueOf(it) }.getOrNull() }
        ?.let { stringResource(it.labelRes) }
        ?: stringResource(R.string.bypass_ongoing)
    val topApp = event.appTimes.filterKeys { it in appLabels }.maxByOrNull { it.value }
        ?.takeUnless { type.isForOneApp }
        ?.let { (app, ms) -> "${appLabels[app]} ${duration(ms)}" }
    Column(modifier = Modifier.padding(vertical = 4.dp)) {
        ValueRow(
            listOfNotNull(stringResource(type.labelRes), subject).joinToString(": "),
            if (isInstant) "" else duration(BypassSummary.durationMs(event, System.currentTimeMillis()))
        )
        Secondary(
            listOfNotNull(startedAt, loosened, planned, end.takeUnless { isInstant }, topApp)
                .joinToString(" · ")
        )
    }
}

@Composable
internal fun ValueRow(label: String, value: String) {
    Row(modifier = Modifier.fillMaxWidth()) {
        Text(
            label, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f)
        )
        Text(
            value,
            style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.SemiBold),
            modifier = Modifier.padding(start = 8.dp)
        )
    }
}

@Composable
internal fun Secondary(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant
    )
}

@Composable
internal fun duration(ms: Long): String =
    ms.milliseconds.toShortDurationString(LocalContext.current)

@get:StringRes
private val BypassType.labelRes: Int
    get() = when (this) {
        BypassType.PAUSE_HOME -> R.string.bypass_type_pauseHome
        BypassType.PAUSE_QUICK -> R.string.bypass_type_pauseQuick
        BypassType.WAIT_OPENED -> R.string.bypass_type_waitOpened
        BypassType.SCROLL_GRACE -> R.string.bypass_type_scrollGrace
        BypassType.COLOR_ASKED -> R.string.colorTime_asked
        BypassType.STOP -> R.string.bypass_type_stop
        BypassType.FORCE_STOP -> R.string.bypass_type_forceStop
        BypassType.GROUP_OFF -> R.string.bypass_type_groupOff
        BypassType.GROUP_LOOSENED -> R.string.bypass_type_groupLoosened
        BypassType.GROUP_DELETED -> R.string.bypass_type_groupDeleted
    }

@get:StringRes
private val BypassEnd.labelRes: Int
    get() = when (this) {
        BypassEnd.EXPIRED -> R.string.bypass_end_expired
        BypassEnd.RESUMED -> R.string.bypass_end_resumed
        BypassEnd.BRAKE -> R.string.bypass_end_brake
        BypassEnd.SCREEN_OFF -> R.string.bypass_end_screenOff
        BypassEnd.LEFT -> R.string.bypass_end_left
        BypassEnd.SWITCHED_ON -> R.string.bypass_end_switchedOn
        BypassEnd.SUPERSEDED -> R.string.bypass_end_superseded
        BypassEnd.INTERRUPTED -> R.string.bypass_end_interrupted
    }

@get:StringRes
private val Loosening.labelRes: Int
    get() = when (this) {
        Loosening.BUDGET -> R.string.bypass_loosened_budget
        Loosening.WAIT -> R.string.bypass_loosened_wait
        Loosening.GRAY -> R.string.bypass_loosened_gray
        Loosening.SCROLL_BREAK -> R.string.bypass_loosened_scrollBreak
        Loosening.LOCK -> R.string.bypass_loosened_lock
        Loosening.APPS -> R.string.bypass_loosened_apps
        Loosening.WEBSITES -> R.string.bypass_loosened_websites
        Loosening.SCHEDULE -> R.string.bypass_loosened_schedule
    }
