package com.flx_apps.digitaldetox.ui.screens.usage_stats

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.flx_apps.digitaldetox.R

/**
 * Whether the numbers are about the restricted apps or about all of them, here and wherever else
 * they show, and which apps the restricted ones are.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun UsageScopeSelector(
    restrictedOnly: Boolean,
    restrictedAppLabels: List<String>,
    onSelected: (restrictedOnly: Boolean) -> Unit
) {
    Column(modifier = Modifier.fillMaxWidth()) {
        SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
            listOf(true, false).forEachIndexed { index, option ->
                SegmentedButton(
                    selected = option == restrictedOnly,
                    onClick = { onSelected(option) },
                    shape = SegmentedButtonDefaults.itemShape(index, 2)
                ) {
                    Text(
                        stringResource(
                            if (option) R.string.usageStats_scope_restricted
                            else R.string.usageStats_scope_all
                        ),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }
        Text(
            text = when {
                !restrictedOnly -> stringResource(R.string.usageStats_scope_all_hint)
                restrictedAppLabels.isEmpty() ->
                    stringResource(R.string.usageStats_scope_allExcept_hint)

                restrictedAppLabels.size <= MAX_NAMES ->
                    stringResource(
                        R.string.usageStats_scope_restricted_hint,
                        restrictedAppLabels.joinToString(", ")
                    )

                else -> (restrictedAppLabels.size - MAX_NAMES).let { more ->
                    pluralStringResource(
                        R.plurals.usageStats_scope_restricted_hint_more, more,
                        restrictedAppLabels.take(MAX_NAMES).joinToString(", "), more
                    )
                }
            },
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(top = 4.dp)
        )
    }
}

/** How many of the restricted apps are named. */
private const val MAX_NAMES = 4
