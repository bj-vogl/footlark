package dev.placeholder.running.tracking.heartrate

import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

/** A strap that stays connected but stops sending (R-06 follow-up): the connection ends, so the reconnect loop runs. */
class SilenceTest {
    @Test
    fun aConnectionThatGoesSilentEnds() = runBlocking {
        val silentAfterThree = flow {
            repeat(3) { emit(it); delay(20) }
            awaitCancellation() // connected, but nothing more comes
        }
        val got = withTimeout(5_000) { silentAfterThree.endAfterSilence(300).toList() }
        assertEquals(listOf(0, 1, 2), got)
    }

    @Test
    fun aStrapThatKeepsSendingIsNotCutOff() = runBlocking {
        val steady = flow { repeat(20) { emit(it); delay(50) } } // 1 s in all, never 300 ms quiet
        assertEquals((0 until 20).toList(), steady.endAfterSilence(300).toList())
    }

    @Test
    fun anErrorStillArrives() {
        val failing = flow<Int> { emit(1); throw IllegalStateException("gatt") }
        assertThrows(IllegalStateException::class.java) { runBlocking { failing.endAfterSilence(300).toList() } }
    }
}
