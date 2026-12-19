package io.github.cstone1983.pantry.sync

import java.io.BufferedReader
import java.io.IOException
import java.io.StringReader
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LiveEventsTest {
  private fun read(text: String): List<LiveEvents.Event> {
    val out = ArrayList<LiveEvents.Event>()
    LiveEvents.read(BufferedReader(StringReader(text))) { out += it }
    return out
  }

  @Test fun readsEventsAndSkipsPings() {
    val got = read("retry: 5000\nevent: ready\ndata: {}\n\n: ping\n\nevent: changed\ndata: {\"seq\":9,\"device\":\"p1\"}\n\n")
    assertEquals(listOf(LiveEvents.Event("ready", "{}"), LiveEvents.Event("changed", "{\"seq\":9,\"device\":\"p1\"}")), got)
  }

  @Test fun joinsDataLinesAndNamesUnnamedEvents() {
    assertEquals(listOf(LiveEvents.Event("message", "a\nb")), read("data: a\ndata:b\n\n"))
  }

  @Test fun anUnfinishedEventAtTheEndIsDropped() {
    assertEquals(emptyList<LiveEvents.Event>(), read("event: changed\ndata: {}"))
  }

  @Test fun deviceFromANotice() {
    assertEquals("p1", LiveLink.deviceOf("{\"seq\":9,\"device\":\"p1\"}"))
    assertEquals("", LiveLink.deviceOf("{}"))
  }

  @Test fun joinPlan() {
    assertEquals(JoinPlan.SEND, JoinPlan.decide(serverHasPantry = false, phoneHasItems = true))
    assertEquals(JoinPlan.SEND, JoinPlan.decide(serverHasPantry = false, phoneHasItems = false))
    assertEquals(JoinPlan.TAKE, JoinPlan.decide(serverHasPantry = true, phoneHasItems = false))
    assertEquals(JoinPlan.ASK, JoinPlan.decide(serverHasPantry = true, phoneHasItems = true))
  }
}

@OptIn(ExperimentalCoroutinesApi::class)
class LiveLinkTest {
  private val syncs = ArrayList<Long>()
  private val states = ArrayList<Boolean>()

  private fun TestScope.link(listen: suspend ((LiveEvents.Event) -> Unit) -> Unit) = LiveLink(
    backgroundScope, listen, myDevice = { "me" }, onChanged = { syncs += it }, onLive = { states += it },
  )

  @Test fun readyCatchesUpAndOtherPhonesChangesSync() = runTest(StandardTestDispatcher()) {
    val l = link { onEvent ->
      onEvent(LiveEvents.Event("ready", "{}"))
      onEvent(LiveEvents.Event("changed", "{\"seq\":2,\"device\":\"other\"}"))
      onEvent(LiveEvents.Event("changed", "{\"seq\":3,\"device\":\"me\"}"))
      awaitCancellation()
    }
    l.start()
    runCurrent()
    assertEquals(listOf(0L, LiveLink.CHANGE_DELAY_MS), syncs)
    assertTrue(states.last())
    l.stop()
    assertFalse(states.last())
    assertFalse(l.running)
  }

  @Test fun anOlderServerIsLeftAlone() = runTest(StandardTestDispatcher()) {
    var tries = 0
    val l = link { tries++; throw ServerError(404, "Not Found") }
    l.start()
    advanceTimeBy(120_000)
    assertEquals(1, tries)
    assertTrue(l.unsupported)
    l.start() // does nothing until reset
    advanceTimeBy(1_000)
    assertEquals(1, tries)
    l.reset()
    l.start()
    advanceTimeBy(1_000)
    assertEquals(2, tries)
  }

  @Test fun dropsAreRetriedWaitingLongerEachTime() = runTest(StandardTestDispatcher()) {
    val times = ArrayList<Long>()
    val l = link { times += testScheduler.currentTime; throw IOException("no signal") }
    l.start()
    advanceTimeBy(30_000)
    l.stop()
    // Tries at 0, then after waits of 2, 5 and 15 seconds.
    assertEquals(listOf(0L, 2_000L, 7_000L, 22_000L), times)
  }

  @Test fun aLineTheServerClosesReopensAtOnce() = runTest(StandardTestDispatcher()) {
    var opens = 0
    val gate = CompletableDeferred<Unit>()
    val l = link { onEvent ->
      opens++
      onEvent(LiveEvents.Event("ready", "{}"))
      if (opens >= 3) gate.await()
    }
    l.start()
    advanceTimeBy(2_000)
    assertEquals(3, opens)
    l.stop()
  }
}
