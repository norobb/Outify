package cc.tomko.outify.core.spirc

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class KeepSessionAliveTest {
    private val state = MutableStateFlow(SpircState.Ready)

    @Test
    fun `a session lost without a network change comes back however long it takes`() = runTest {
        var restarts = 0
        backgroundScope.launch {
            keepSessionAlive(state, signedIn = { true }) {
                restarts++
                state.value = SpircState.Rebuilding
                launch { state.value = if (restarts < 8) SpircState.Failed else SpircState.Ready }
            }
        }
        runCurrent()
        state.value = SpircState.Failed
        advanceTimeBy(60 * 60_000)
        assertEquals(8, restarts)
        assertEquals(SpircState.Ready, state.value)

        // Lost again later: the waits start over.
        state.value = SpircState.Failed
        advanceTimeBy(2_001)
        assertEquals(9, restarts)
    }

    @Test
    fun `signed out it does not retry`() = runTest {
        var restarts = 0
        backgroundScope.launch { keepSessionAlive(state, signedIn = { false }) { restarts++ } }
        state.value = SpircState.Failed
        advanceTimeBy(60 * 60_000)
        assertEquals(0, restarts)
    }
}
