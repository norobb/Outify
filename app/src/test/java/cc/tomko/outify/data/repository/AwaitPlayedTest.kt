package cc.tomko.outify.data.repository

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class AwaitPlayedTest {
    @Test
    fun pausesDoNotCountButTheTimeBeforeThemDoes() = runTest {
        val playing = MutableStateFlow(true)
        val job = launch { awaitPlayed(playing, 30_000) }
        advanceTimeBy(10_500)
        playing.value = false
        advanceTimeBy(600_000)
        assertFalse(job.isCompleted)
        playing.value = true
        runCurrent()
        advanceTimeBy(19_000)
        assertFalse(job.isCompleted)
        advanceTimeBy(1_001)
        assertTrue(job.isCompleted)
    }
}
