package io.github.cstone1983.pantry.domain

object Csv {
  fun escape(value: String?): String {
    val v = value ?: ""
    return if (v.any { it == ',' || it == '"' || it == '\n' || it == '\r' }) "\"" + v.replace("\"", "\"\"") + "\"" else v
  }

  fun write(header: List<String>, rows: List<List<String?>>): String =
    (listOf(header) + rows).joinToString("\r\n") { row -> row.joinToString(",") { escape(it) } } + "\r\n"
}
