package io.github.cstone1983.pantry.sync

import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * Keeps the household server's live line open while the app is on screen, so a change made on
 * another phone shows here within a second or two. Each notice only starts an ordinary sync; the
 * notice itself carries no stock. When the line drops it tries again, waiting longer each time.
 * A server older than live notices (404) is left alone: the app still syncs when it opens.
 */
class LiveLink(
  private val scope: CoroutineScope,
  private val listen: suspend ((LiveEvents.Event) -> Unit) -> Unit,
  private val myDevice: suspend () -> String,
  /** Sync after this many milliseconds. */
  private val onChanged: (Long) -> Unit,
  /** True while the line is open. */
  private val onLive: (Boolean) -> Unit,
  private val waits: List<Long> = listOf(2_000, 5_000, 15_000, 30_000, 60_000),
) {
  private var job: Job? = null

  /** The server doesn't offer live notices; stays so until the app restarts or signs in again. */
  @Volatile var unsupported = false
    private set

  val running: Boolean get() = synchronized(this) { job?.isActive == true }

  @Synchronized fun start() {
    if (unsupported || job?.isActive == true) return
    job = scope.launch { run() }
  }

  @Synchronized fun stop() {
    job?.cancel()
    job = null
    onLive(false)
  }

  /** After signing in again (maybe to an updated server), try live notices once more. */
  fun reset() {
    unsupported = false
  }

  private suspend fun run() {
    val me = runCatching { myDevice() }.getOrDefault("")
    var failures = 0
    while (currentCoroutineContext().isActive) {
      var opened = false
      try {
        listen { event ->
          when (event.name) {
            "ready" -> {
              opened = true
              failures = 0
              onLive(true)
              // Catch up on anything that changed while the line was closed.
              onChanged(0)
            }
            "changed" -> if (deviceOf(event.data) != me || me.isEmpty()) onChanged(CHANGE_DELAY_MS)
          }
        }
      } catch (e: CancellationException) {
        throw e
      } catch (e: ServerError) {
        if (e.status == 404) {
          unsupported = true
          onLive(false)
          return
        }
      } catch (e: Exception) {
        // Dropped connection, no signal, server restarting: try again below.
      }
      onLive(false)
      // The server ends each line after a few minutes; reconnect at once then. Anything else
      // (refused, dropped, never opened) waits a little longer each time.
      if (opened) {
        delay(RECONNECT_MS)
      } else {
        delay(waits[minOf(failures, waits.size - 1)])
        failures++
      }
    }
  }

  companion object {
    /** A short pause so changes made together on another phone come in one sync. */
    const val CHANGE_DELAY_MS = 300L
    private const val RECONNECT_MS = 250L
    private val DEVICE = Regex("\"device\"\\s*:\\s*\"([^\"]*)\"")

    /** The phone that made the change, from a notice's data; empty when it doesn't say. */
    fun deviceOf(data: String): String = DEVICE.find(data)?.groupValues?.get(1).orEmpty()
  }
}

/** What to do with a phone that isn't backed up to the server yet, once signed in. */
enum class JoinPlan {
  /** The server's pantry is empty: send this phone's pantry up and keep it backed up. */
  SEND,

  /** This phone has nothing of its own and the server has a pantry (a new phone): take it in. */
  TAKE,

  /** Both have a pantry: one would replace the other, so the owner chooses. */
  ASK;

  companion object {
    fun decide(serverHasPantry: Boolean, phoneHasItems: Boolean): JoinPlan = when {
      !serverHasPantry -> SEND
      !phoneHasItems -> TAKE
      else -> ASK
    }
  }
}
