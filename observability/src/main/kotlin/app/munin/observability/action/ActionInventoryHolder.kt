package app.munin.observability.action

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import javax.inject.Inject
import javax.inject.Singleton

/**
 * The most recent [ActionInventory], for the God View to render.
 *
 * **In memory only, latest only, never persisted.** Two reasons, both deliberate.
 *
 * A view id is not a memory. Writing these into the encrypted Vault would put a growing table of
 * another app's internal identifiers next to the user's actual content, with its own retention and
 * export questions, to serve a panel that only ever shows the newest one.
 *
 * And a live inventory cannot go stale in a way that misleads. Holding only the latest means the panel
 * shows what the last reel exposed, timestamped; holding a history would invite reading a control that
 * existed three app versions ago as one that exists now.
 *
 * Cleared when capture stops, so the panel never attributes a finding to a session that has ended.
 */
@Singleton
class ActionInventoryHolder
    @Inject
    constructor() {
        private val state = MutableStateFlow(ActionInventory.NONE)

        val latest: StateFlow<ActionInventory> = state.asStateFlow()

        fun publish(inventory: ActionInventory) {
            state.value = inventory
        }

        fun clear() {
            state.value = ActionInventory.NONE
        }
    }
