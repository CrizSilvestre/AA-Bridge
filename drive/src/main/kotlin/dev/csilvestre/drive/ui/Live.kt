package dev.csilvestre.drive.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.remember
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn

/**
 * Database queries shared by every screen and kept warm for a few minutes after you leave a tab.
 * Without it each tab re-ran its queries on entry and drew one empty frame before the data
 * arrived: that was the little jump when switching tabs.
 */
internal object Live {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val flows = HashMap<String, StateFlow<Any?>>()

    @Suppress("UNCHECKED_CAST")
    fun <T> of(key: String, initial: T, make: () -> Flow<T>): StateFlow<T> =
        flows.getOrPut(key) { make().stateIn(scope, SharingStarted.WhileSubscribed(5 * 60_000), initial) as StateFlow<Any?> } as StateFlow<T>
}

@Composable
internal fun <T> live(key: String, initial: T, make: () -> Flow<T>): State<T> =
    remember(key) { Live.of(key, initial, make) }.collectAsState()
