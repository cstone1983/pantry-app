package io.github.cstone1983.pantry.sync

import java.io.BufferedReader

/**
 * Reads the household server's live notices (server-sent events from /sync/events): lines of
 * "event: name" and "data: text", with a blank line ending each event. Lines starting with ":"
 * are pings that only keep the connection open.
 */
object LiveEvents {
  /** One event from the stream. */
  data class Event(val name: String, val data: String)

  /**
   * Calls [onEvent] for each event until the stream ends (returns normally) or reading fails
   * (throws). Pings call [onPing], so the caller can tell the line is still alive.
   */
  fun read(reader: BufferedReader, onPing: () -> Unit = {}, onEvent: (Event) -> Unit) {
    var name = ""
    val data = StringBuilder()
    while (true) {
      val line = reader.readLine() ?: return
      when {
        line.isEmpty() -> {
          if (name.isNotEmpty() || data.isNotEmpty()) onEvent(Event(name.ifEmpty { "message" }, data.toString()))
          name = ""
          data.setLength(0)
        }
        line.startsWith(":") -> onPing()
        else -> {
          val colon = line.indexOf(':')
          val field = if (colon < 0) line else line.substring(0, colon)
          var value = if (colon < 0) "" else line.substring(colon + 1)
          if (value.startsWith(" ")) value = value.substring(1)
          when (field) {
            "event" -> name = value
            "data" -> {
              if (data.isNotEmpty()) data.append('\n')
              data.append(value)
            }
            // "retry" and "id" aren't needed: the phone keeps its own wait between tries.
          }
        }
      }
    }
  }
}
