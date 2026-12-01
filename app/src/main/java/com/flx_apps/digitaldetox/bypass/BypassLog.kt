package com.flx_apps.digitaldetox.bypass

import android.content.Context
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import com.flx_apps.digitaldetox.rules.RuleGroups
import com.flx_apps.digitaldetox.features.GrayscaleAppsFeature
import com.flx_apps.digitaldetox.rules.GroupId
import com.flx_apps.digitaldetox.data.ColorTime
import com.flx_apps.digitaldetox.data.BypassEvent
import com.flx_apps.digitaldetox.data.BypassEventDao
import com.flx_apps.digitaldetox.system_integration.UsageStatsProvider
import com.flx_apps.digitaldetox.util.UsageAccessUtil
import com.flx_apps.digitaldetox.websites.Websites
import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.android.EntryPointAccessors
import dagger.hilt.components.SingletonComponent
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch
import timber.log.Timber

@EntryPoint
@InstallIn(SingletonComponent::class)
interface BypassLogEntryPoint {
    fun bypassEventDao(): BypassEventDao
}

/**
 * Records when the user gets past their own rules, for how long, and with which apps in front.
 * Nothing of it leaves the phone. Which website was let through is not recorded.
 *
 * The calls only queue up what happened, and one coroutine works it off in order, so they are
 * cheap and can come from any thread.
 */
object BypassLog {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val queue = Channel<suspend (BypassRecorder) -> Unit>(Channel.UNLIMITED)

    @Volatile
    private var initialized = false

    /** For the queue's coroutine, once it runs. */
    private lateinit var dao: BypassEventDao

    /** The stored bypasses, for reading where nothing can be injected. */
    fun dao(context: Context): BypassEventDao = EntryPointAccessors.fromApplication(
        context.applicationContext, BypassLogEntryPoint::class.java
    ).bypassEventDao()

    /** To be called once per main process, before anything is recorded. Idempotent. */
    @Synchronized
    fun init(context: Context) {
        if (initialized) return
        initialized = true
        val appContext = context.applicationContext
        val now = System.currentTimeMillis()
        scope.launch {
            val dao = runCatching {
                dao(appContext)
            }.onFailure { Timber.w(it, "Could not open the bypass log") }.getOrNull() ?: return@launch
            this@BypassLog.dao = dao
            val recorder = BypassRecorder { event ->
                val isOff = BypassSummary.typeOf(event)?.isOff == true
                dao.upsert(
                    if (isOff && event.endedAt != null) {
                        withSystemAppTimes(appContext, dao, event, event.endedAt)
                    } else event
                )
            }
            runCatching { recorder.restore(dao.getOpen(), now) }
                .onFailure { Timber.w(it, "Could not restore the bypass log") }
            for (action in queue) {
                runCatching { action(recorder) }
                    .onFailure { Timber.w(it, "Could not record a bypass") }
            }
        }
    }

    /** While DetoxDroid is off only the system knows which apps were in front. */
    private suspend fun withSystemAppTimes(
        context: Context, dao: BypassEventDao, event: BypassEvent, endedAt: Long
    ): BypassEvent {
        if (!UsageAccessUtil.hasUsageAccess(context)) return event
        val times = runCatching {
            UsageStatsProvider.foregroundTimeByPackage(event.startedAt, endedAt)
        }.getOrDefault(emptyMap())
        // the groups as they are now: which ones there were meanwhile is not known
        val graying = RuleGroups.enabled().filter { it.grays }
        val day = Instant.ofEpochMilli(event.startedAt).atZone(ZoneId.systemDefault()).toLocalDate()
        times.filterKeys { app -> graying.any { it.appliesTo(app) } }.forEach { (app, ms) ->
            val reason = event.detail ?: ColorReason.STOPPED.name
            dao.addColorTime(ColorTime.of(day, app, reason, ms))
        }
        return event.copy(apps = BypassEvent.encodeApps(times))
    }

    private fun post(action: suspend (BypassRecorder, Long) -> Unit) {
        if (!initialized) return
        val now = System.currentTimeMillis()
        queue.trySend { action(it, now) }
    }

    fun onPauseStarted(type: BypassType, plannedEndAt: Long) = post { recorder, now ->
        recorder.start(type, now, plannedEndAt = plannedEndAt)
    }

    fun onPauseEnded(reason: BypassEnd) = post { recorder, now ->
        recorder.end(reason, now) { type, _ -> type.isPause }
    }

    fun onColorAsked(app: String, subject: String, plannedEndAt: Long) = post { recorder, now ->
        recorder.start(
            BypassType.COLOR_ASKED, now, key = app,
            subject = app.takeUnless { Websites.isWebsite(subject) }, plannedEndAt = plannedEndAt
        )
    }

    fun onColorEnded(app: String, reason: BypassEnd) = post { recorder, now ->
        recorder.end(reason, now) { type, key -> type == BypassType.COLOR_ASKED && key == app }
    }

    /** One app or website is let through, see [BypassType.isForOneApp]. */
    fun onLetThrough(type: BypassType, subject: String) = post { recorder, now ->
        recorder.start(
            type, now, key = subject, subject = subject.takeUnless { Websites.isWebsite(it) }
        )
    }

    /** [subject] is held back again, or everything of [type] is (null). */
    fun onLetThroughEnded(type: BypassType, reason: BypassEnd, subject: String? = null) =
        post { recorder, now ->
            recorder.end(reason, now) { t, key -> t == type && (subject == null || key == subject) }
        }

    /** What [GroupChanges] finds. */
    internal object GroupReport : GroupChanges.Report {
        override fun switched(groupId: GroupId, on: Boolean) = post { recorder, now ->
            if (on) {
                recorder.end(BypassEnd.SWITCHED_ON, now) { type, key ->
                    type == BypassType.GROUP_OFF && key == groupId
                }
            } else {
                recorder.start(BypassType.GROUP_OFF, now, key = groupId, subject = groupId)
            }
        }

        override fun deleted(group: GroupSnapshot, wasEnabled: Boolean) = post { recorder, now ->
            recorder.end(BypassEnd.SUPERSEDED, now) { type, key ->
                type == BypassType.GROUP_OFF && key == group.id
            }
            if (!wasEnabled) return@post
            dao.upsert(
                BypassEvent(
                    id = "${group.id}_deleted", type = BypassType.GROUP_DELETED.name,
                    startedAt = now, endedAt = now, subject = group.id, detail = group.name
                )
            )
        }

        override fun loosened(groupId: GroupId, editId: String, what: Set<Loosening>) =
            post { _, now ->
                if (what.isEmpty()) dao.delete(editId)
                else dao.upsert(
                    BypassEvent(
                        id = editId, type = BypassType.GROUP_LOOSENED.name, startedAt = now,
                        endedAt = now, subject = groupId, detail = what.joinToString(",") { it.name }
                    )
                )
            }
    }

    /** DetoxDroid was force-stopped at [since] and has only just been started again. */
    fun onForceStopped(since: Long) {
        // the system's filter outlives DetoxDroid, so the apps stayed as gray as it left them
        val detail = ColorReason.GRAY.name.takeIf { GrayscaleAppsFeature.isFilterLeftOn }
        post { recorder, _ -> recorder.start(BypassType.FORCE_STOP, since, detail = detail) }
    }

    /** [app] was in front for [timeMs] while [reason] held. */
    fun onColorTime(app: String, reason: ColorReason, timeMs: Long) = post { _, _ ->
        dao.addColorTime(ColorTime.of(LocalDate.now(), app, reason.name, timeMs))
    }

    /**
     * The service went down. [byUser] tells switching it off from the system taking it down, which
     * is nobody's bypass.
     */
    fun onServiceStopped(byUser: Boolean) = post { recorder, now ->
        recorder.end(BypassEnd.SUPERSEDED, now) { type, _ -> !type.survivesRestart }
        if (byUser) recorder.start(BypassType.STOP, now)
    }

    fun onServiceStarted() = post { recorder, now ->
        recorder.end(BypassEnd.SWITCHED_ON, now) { type, _ -> type.isOff }
    }

    /** [app] is in front, which the groups take for [subject]; null when nothing is. */
    fun onForeground(app: String?, subject: String? = app) = post { recorder, now ->
        recorder.onForeground(app, subject, now)
    }
}
