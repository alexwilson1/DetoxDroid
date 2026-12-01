package com.flx_apps.digitaldetox.ui.screens.home

import android.app.Application
import android.content.Intent
import androidx.core.net.toUri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import java.time.LocalDate
import java.time.ZoneId
import com.flx_apps.digitaldetox.util.startOfDayMillis
import com.flx_apps.digitaldetox.bypass.BypassLog
import com.flx_apps.digitaldetox.bypass.BypassSummary
import com.flx_apps.digitaldetox.features.CommitmentPasswordFeature
import com.flx_apps.digitaldetox.features.EmergencyBrakeFeature
import com.flx_apps.digitaldetox.features.PauseButtonFeature
import com.flx_apps.digitaldetox.system_integration.AccessibilityServiceController
import com.flx_apps.digitaldetox.system_integration.DetoxDroidAccessibilityService
import com.flx_apps.digitaldetox.system_integration.DetoxDroidDeviceAdminReceiver
import com.flx_apps.digitaldetox.system_integration.DetoxDroidState
import com.flx_apps.digitaldetox.util.NavigationUtil
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import timber.log.Timber
import javax.inject.Inject

/**
 * The state of the snackbar on the home screen.
 */
enum class HomeScreenSnackbarState {
    Hidden, ShowStartAcccessibilityServiceManually, CommitmentPasswordLocked, BrakeRunning
}

/** How often the user paused today, and for how long altogether. */
data class PausesToday(val count: Int, val totalMs: Long)

@HiltViewModel
class HomeViewModel @Inject constructor(
    private val application: Application
) : AndroidViewModel(application) {
    /**
     * The current state of the accessibility service. This is a [StateFlow], so it can be observed
     * by other components.
     * @see DetoxDroidAccessibilityService.state
     */
    val detoxDroidState: StateFlow<DetoxDroidState> = DetoxDroidAccessibilityService.state

    private val _snackbarState = MutableStateFlow(HomeScreenSnackbarState.Hidden)
    val snackbarState: StateFlow<HomeScreenSnackbarState> = _snackbarState

    /** The pauses there were today, for the pause dialog to mention; null until they are read. */
    private val _pausesToday = MutableStateFlow<PausesToday?>(null)
    val pausesToday: StateFlow<PausesToday?> = _pausesToday

    /** The length of the pause that waits for the commitment passphrase, or null. */
    private val _pauseAwaitingPassphrase = MutableStateFlow<Long?>(null)
    val pauseAwaitingPassphrase: StateFlow<Long?> = _pauseAwaitingPassphrase

    private val _showPauseOrStopDialog = MutableStateFlow(false)
    val showPauseOrStopDialog: StateFlow<Boolean> = _showPauseOrStopDialog

    private val _showStopWarning1 = MutableStateFlow(false)
    val showStopWarning1: StateFlow<Boolean> = _showStopWarning1

    private val _showStopWarning2 = MutableStateFlow(false)
    val showStopWarning2: StateFlow<Boolean> = _showStopWarning2

    /**
     * Offers to pause or stop DetoxDroid. A brake allows neither, so it is reported right away.
     */
    fun requestPauseOrStop() {
        if (EmergencyBrakeFeature.isBraking()) {
            setSnackbarState(HomeScreenSnackbarState.BrakeRunning)
            return
        }
        setShowPauseOrStopDialog(true)
        _pausesToday.value = null
        viewModelScope.launch(Dispatchers.IO) {
            runCatching {
                val zone = ZoneId.systemDefault()
                val now = System.currentTimeMillis()
                val start = LocalDate.now().startOfDayMillis(zone)
                // the home screen makes this view model without Hilt, so nothing can be injected
                val pauses = BypassLog.dao(application).getStartedBetween(start, now + 1)
                    .filter { BypassSummary.typeOf(it)?.isPause == true }
                _pausesToday.value =
                    PausesToday(pauses.size, pauses.sumOf { BypassSummary.durationMs(it, now) })
            }.onFailure { Timber.w(it, "Could not read today's pauses") }
        }
    }

    /**
     * Starts the stop warnings, unless the commitment password would refuse the stop after them.
     */
    fun requestStop() {
        setShowPauseOrStopDialog(false)
        if (CommitmentPasswordFeature.isActivated && !CommitmentPasswordFeature.isSessionUnlocked()) {
            setSnackbarState(HomeScreenSnackbarState.CommitmentPasswordLocked)
            return
        }
        setShowStopWarning1(true)
    }

    /**
     * Stops DetoxDroid after the last warning. The service may have gone down or a pause begun
     * while the warnings were up, in which case toggling would start it again.
     */
    fun confirmStop() {
        setShowStopWarning2(false)
        if (detoxDroidState.value == DetoxDroidState.Active) toggleDetoxDroidIsRunning()
    }

    fun setShowPauseOrStopDialog(show: Boolean) {
        _showPauseOrStopDialog.value = show
    }

    fun setShowStopWarning1(show: Boolean) {
        _showStopWarning1.value = show
    }

    fun setShowStopWarning2(show: Boolean) {
        _showStopWarning2.value = show
    }

    /**
     * Pauses DetoxDroid for [durationMillis], once the passphrase was given if the commitment
     * password is on. The passphrase is for this one pause: it unlocks nothing else.
     */
    fun pauseDetoxDroid(durationMillis: Long) {
        if (PauseButtonFeature.needsPassphrase()) _pauseAwaitingPassphrase.value = durationMillis
        else PauseButtonFeature.pauseFor(application, durationMillis)
    }

    fun onPausePassphraseVerified() {
        val durationMillis = _pauseAwaitingPassphrase.value ?: return
        _pauseAwaitingPassphrase.value = null
        PauseButtonFeature.pauseFor(application, durationMillis, passphraseVerified = true)
    }

    fun cancelPauseAwaitingPassphrase() {
        _pauseAwaitingPassphrase.value = null
    }

    /**
     * Toggles the state of the accessibility service.
     * Returns null when blocked by the Commitment Password.
     * @param justAgreed whether the user agreed to the accessibility disclosure a moment ago. A
     * service DetoxDroid cannot switch on by itself then opens the accessibility settings directly,
     * rather than asking once more in a snackbar.
     * @return the new state of the accessibility service or null if the (de-)activation failed
     * @see DetoxDroidAccessibilityService
     * @see DetoxDroidState
     */
    fun toggleDetoxDroidIsRunning(justAgreed: Boolean = false): DetoxDroidState? {
        Timber.d("state = ${detoxDroidState.value}")

        // Block stopping DetoxDroid while Commitment Password is active and locked
        if (detoxDroidState.value == DetoxDroidState.Active
            && CommitmentPasswordFeature.isActivated
            && !CommitmentPasswordFeature.isSessionUnlocked()
        ) {
            setSnackbarState(HomeScreenSnackbarState.CommitmentPasswordLocked)
            return null
        }

        // stopping DetoxDroid would end a brake on the spot
        if (detoxDroidState.value != DetoxDroidState.Inactive && EmergencyBrakeFeature.isBraking()) {
            setSnackbarState(HomeScreenSnackbarState.BrakeRunning)
            return null
        }

        val shouldBeRunning = detoxDroidState.value != DetoxDroidState.Active
        kotlin.runCatching {
            if (shouldBeRunning && AccessibilityServiceController.activate(application)) {
                return DetoxDroidState.Active
            } else if (!shouldBeRunning && AccessibilityServiceController.deactivate(application)) {
                return DetoxDroidState.Inactive
            }
        }

        if (shouldBeRunning && justAgreed) {
            NavigationUtil.openAccessibilitySettings(application)
            return null
        }
        setSnackbarState(HomeScreenSnackbarState.ShowStartAcccessibilityServiceManually)
        return null
    }

    fun setSnackbarState(state: HomeScreenSnackbarState) {
        _snackbarState.value = state
    }

    /**
     * Stops DetoxDroid and all running features, revokes the device admin permission and uninstalls.
     * Blocked whenever Commitment Password is active.
     */
    fun uninstallDetoxDroid(): Boolean {
        if (CommitmentPasswordFeature.isActivated) {
            setSnackbarState(HomeScreenSnackbarState.CommitmentPasswordLocked)
            return false
        }
        if (EmergencyBrakeFeature.isBraking()) {
            setSnackbarState(HomeScreenSnackbarState.BrakeRunning)
            return false
        }
        DetoxDroidAccessibilityService.instance?.onDestroy()
        kotlin.runCatching { AccessibilityServiceController.deactivate(application) }
        kotlin.runCatching { DetoxDroidDeviceAdminReceiver.revokePermission(application) }
        val intent = Intent(Intent.ACTION_DELETE)
        intent.data = "package:${application.packageName}".toUri()
        intent.flags = Intent.FLAG_ACTIVITY_NEW_TASK
        application.startActivity(intent)
        return true
    }
}