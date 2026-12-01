package com.flx_apps.digitaldetox.ui.screens.color_allowance

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import com.flx_apps.digitaldetox.R
import com.flx_apps.digitaldetox.rules.ColorAllowance
import com.flx_apps.digitaldetox.ui.widgets.DrainingBar
import com.flx_apps.digitaldetox.ui.widgets.InterventionPrimaryButton
import com.flx_apps.digitaldetox.ui.widgets.InterventionScreen
import com.flx_apps.digitaldetox.ui.widgets.InterventionSecondaryButton
import com.flx_apps.digitaldetox.util.appLabel

/**
 * Where color is asked for, for the gray app it was opened over: how much of it, and then a short
 * wait. It fills the screen, so the app is not in color underneath in the meantime, and finishing
 * returns to the app. Leaving it in any way drops the request.
 */
class AskForColorActivity : ComponentActivity() {
    companion object {
        fun intent(context: Context): Intent = Intent(context, AskForColorActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)

        fun pendingIntent(context: Context): PendingIntent = PendingIntent.getActivity(
            context, 0, intent(context),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        /** Tells the user why there is nothing to ask for, or that there is something (null). */
        fun refusal(context: Context): String? {
            val target = ColorAllowance.target()
            return when {
                !ColorAllowance.canAsk() -> context.getString(R.string.colorAllowance_notNow)
                target == null -> context.getString(R.string.colorAllowance_notGray)
                ColorAllowance.leftMs(target) <= 0L -> context.getString(R.string.colorAllowance_none)
                else -> null
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(Color.TRANSPARENT)
        )
        super.onCreate(savedInstanceState)
        // read before this screen is the app in front itself; a recreated one has nothing to go by
        val target = ColorAllowance.target()?.takeIf { savedInstanceState == null }
        val refusal = refusal(this)
        if (target == null || refusal != null) {
            refusal?.let { Toast.makeText(applicationContext, it, Toast.LENGTH_SHORT).show() }
            finish()
            return
        }
        setContent {
            AskForColorScreen(
                appLabel = remember { appLabel(target.app) },
                leftMs = remember { ColorAllowance.leftMs(target) },
                onGranted = {
                    ColorAllowance.start(target, it)
                    finish()
                },
                onStayGray = ::finish
            )
        }
    }

    override fun onStop() {
        super.onStop()
        if (!isChangingConfigurations) finish()
    }
}

@Composable
internal fun AskForColorScreen(
    appLabel: String, leftMs: Long, onGranted: (Long) -> Unit, onStayGray: () -> Unit
) {
    val context = LocalContext.current
    var chosenMs by remember { mutableStateOf<Long?>(null) }
    var waited by remember { mutableStateOf(false) }
    val left = ColorAllowance.leftText(context, leftMs)
    InterventionScreen(
        icon = painterResource(R.drawable.ic_contrast),
        title = stringResource(R.string.colorAllowance_title, appLabel),
        message = stringResource(
            if (chosenMs == null) R.string.colorAllowance_message else R.string.colorAllowance_wait,
            left
        )
    ) {
        val chosen = chosenMs
        if (chosen != null) {
            DrainingBar(
                durationMs = ColorAllowance.WAIT_MS, onFinished = { waited = true }
            )
        }
        InterventionPrimaryButton(
            text = stringResource(R.string.colorAllowance_stayGray), onClick = onStayGray
        )
        if (chosen == null) {
            // what is left, where that is less than a chunk, is the last thing to ask for
            (ColorAllowance.CHUNKS_MS.filter { it < leftMs } + leftMs)
                .filter { it <= ColorAllowance.CHUNKS_MS.last() }
                .forEach { ms ->
                    InterventionSecondaryButton(
                        text = stringResource(
                            R.string.colorAllowance_use, ColorAllowance.leftText(context, ms)
                        ),
                        onClick = { chosenMs = ms }
                    )
                }
        } else {
            InterventionSecondaryButton(
                text = stringResource(
                    R.string.colorAllowance_use, ColorAllowance.leftText(context, chosen)
                ),
                onClick = { onGranted(chosen) },
                enabled = waited
            )
        }
    }
}
