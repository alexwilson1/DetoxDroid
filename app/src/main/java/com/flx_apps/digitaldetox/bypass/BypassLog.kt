package com.flx_apps.digitaldetox.bypass

import android.content.Context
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
            val recorder = BypassRecorder { event ->
                dao.upsert(
                    if (event.type == BypassType.STOP.name && event.endedAt != null) {
                        withSystemAppTimes(appContext, event, event.endedAt)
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
    private fun withSystemAppTimes(context: Context, event: BypassEvent, endedAt: Long): BypassEvent {
        if (!UsageAccessUtil.hasUsageAccess(context)) return event
        val times = runCatching {
            UsageStatsProvider.foregroundTimeByPackage(event.startedAt, endedAt)
        }.getOrDefault(emptyMap())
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

    fun onGroupSwitched(groupId: String, on: Boolean) = post { recorder, now ->
        if (on) {
            recorder.end(BypassEnd.SWITCHED_ON, now) { type, key ->
                type == BypassType.GROUP_OFF && key == groupId
            }
        } else {
            recorder.start(BypassType.GROUP_OFF, now, key = groupId, subject = groupId)
        }
    }

    fun onGroupDeleted(groupId: String) = post { recorder, now ->
        recorder.end(BypassEnd.SUPERSEDED, now) { type, key ->
            type == BypassType.GROUP_OFF && key == groupId
        }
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
        recorder.end(BypassEnd.SWITCHED_ON, now) { type, _ -> type == BypassType.STOP }
    }

    /** [app] is in front, which the groups take for [subject]; null when nothing is. */
    fun onForeground(app: String?, subject: String? = app) = post { recorder, now ->
        recorder.onForeground(app, subject, now)
    }
}
