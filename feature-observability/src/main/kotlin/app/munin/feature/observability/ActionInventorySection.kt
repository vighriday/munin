package app.munin.feature.observability

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.munin.observability.action.ActionInventory
import app.munin.observability.action.DiscoveredControl

/**
 * What the reel on screen advertises it can do — **read, never performed**.
 *
 * This is the discovery half of the automation question, and the wording throughout is deliberate
 * about which half it is. Every string says what was *found*, never what could be *done*: there are no
 * verbs in the imperative, no buttons, and nothing that reads as an offer. A panel that looked like a
 * set of controls would misrepresent what the app is willing to do, which is exactly the kind of
 * quiet overstatement the God View exists to prevent.
 *
 * This respects the ban on acting inside another app; the `t3Guard` Gradle task
 * enforces that ban on every build.
 */
@Composable
internal fun ActionInventoryCard(inventory: ActionInventory) {
    Card(shape = RoundedCornerShape(10.dp), modifier = Modifier.testTag(ACTIONS_TAG)) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Text(
                text = stringResource(R.string.god_view_actions_disclaimer),
                style = MaterialTheme.typography.bodySmall,
            )

            // A local val, so the null check smart-casts: `deniedReason` lives in :observability, and
            // Kotlin will not smart-cast a public property declared in another module.
            val denied = inventory.deniedReason
            when {
                // Three distinct empty states, because they are three different facts and a panel that
                // rendered them identically would be lying about at least two of them.
                inventory.neverObserved ->
                    Body(stringResource(R.string.god_view_actions_never_observed))

                denied != null ->
                    Body(stringResource(R.string.god_view_actions_denied, denied))

                inventory.isEmpty ->
                    Body(stringResource(R.string.god_view_actions_none_found))

                else -> inventory.controls.forEach { ControlRow(it) }
            }

            // The scan count is what stops a short list reading as a failed walk.
            Text(
                text =
                    pluralStringResource(
                        R.plurals.god_view_actions_scanned,
                        inventory.nodesScanned,
                        inventory.nodesScanned,
                    ),
                style = MaterialTheme.typography.labelSmall,
            )
            if (inventory.unaddressable > 0) {
                // Never silently truncated: dropping these would turn "11 actionable nodes, 3 you can
                // aim at" into "Instagram exposes 3 things", which is a different and wrong claim.
                Text(
                    text =
                        pluralStringResource(
                            R.plurals.god_view_actions_unaddressable,
                            inventory.unaddressable,
                            inventory.unaddressable,
                        ),
                    style = MaterialTheme.typography.labelSmall,
                )
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ControlRow(control: DiscoveredControl) {
    val spoken = spokenDescription(control)
    Column(
        modifier =
            Modifier
                .fillMaxWidth()
                .padding(top = 4.dp)
                // Merged: a control is one thing, and reading its id, its label and its action list as
                // three separate stops leaves a screen-reader user assembling the row themselves.
                .semantics(mergeDescendants = true) { contentDescription = spoken },
        verticalArrangement = Arrangement.spacedBy(1.dp),
    ) {
        Text(
            // The durable, non-personal handle. Untranslated like every other machine token here.
            text = control.viewId ?: stringResource(R.string.god_view_actions_no_id),
            style = MaterialTheme.typography.labelSmall,
            fontFamily = FontFamily.Monospace,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        control.label?.let {
            Text(
                text = it,
                style = MaterialTheme.typography.bodySmall,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            // Action names stay as enum names: they are the framework's vocabulary, and a translated
            // "CLICK" would not match what a developer reads in the docs or the logs.
            control.actions.sortedBy { it.name }.forEach { action ->
                Text(
                    text = action.name,
                    style = MaterialTheme.typography.labelSmall,
                    fontFamily = FontFamily.Monospace,
                )
            }
        }
        // Omitted entirely when a tap would land directly: an empty Text is still a node a screen
        // reader can stop on, and "" says nothing worth stopping for.
        reachability(control).takeIf { it.isNotBlank() }?.let {
            Text(text = it, style = MaterialTheme.typography.labelSmall)
        }
    }
}

/**
 * How a tap aimed here would land — the single most useful line on this panel.
 *
 * "Like is tappable" and "Like is an image inside something tappable" are different situations, and
 * confusing them is the most common reason a naive automation taps nothing at all.
 */
@Composable
private fun reachability(control: DiscoveredControl): String {
    val viaParent = control.clickableAncestorDepth
    return when {
        control.labelRedacted -> stringResource(R.string.god_view_actions_label_redacted)
        !control.enabled -> stringResource(R.string.god_view_actions_disabled)
        viaParent != null -> pluralStringResource(R.plurals.god_view_actions_via_parent, viaParent, viaParent)
        control.addressable -> ""
        else -> stringResource(R.string.god_view_actions_not_addressable)
    }
}

@Composable
private fun spokenDescription(control: DiscoveredControl): String {
    val name = control.label ?: control.viewId ?: stringResource(R.string.god_view_actions_no_id)
    val actions = control.actions.sortedBy { it.name }.joinToString(", ") { it.name }
    val reach = reachability(control)
    return listOf(name, actions, reach).filter { it.isNotBlank() }.joinToString(" · ")
}

@Composable
private fun Body(text: String) {
    Text(text = text, style = MaterialTheme.typography.bodySmall)
}

internal const val ACTIONS_TAG = "god_view_actions"
