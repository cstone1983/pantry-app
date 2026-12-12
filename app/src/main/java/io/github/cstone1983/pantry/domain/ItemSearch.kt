package io.github.cstone1983.pantry.domain

/** The search on the All items page: every word typed has to match somewhere. */
object ItemSearch {
  /** What one item can be found by. */
  data class Fields(
    val name: String,
    val brand: String? = null,
    val size: String? = null,
    val categoryLabel: String = "",
    val notes: String = "",
    val barcodes: List<String> = emptyList(),
  )

  fun matches(query: String, f: Fields): Boolean {
    val words = query.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }
    if (words.isEmpty()) return true
    val text = listOfNotNull(f.name, f.brand, f.size, f.categoryLabel, f.notes)
    return words.all { w -> text.any { it.contains(w, ignoreCase = true) } || barcodeMatch(w, f.barcodes) != null }
  }

  /** The item's barcode containing the typed digits, if the query is a number (at least 4 digits). */
  fun barcodeMatch(query: String, barcodes: List<String>): String? {
    val digits = query.trim()
    if (digits.length < 4 || !digits.all { it.isDigit() }) return null
    return barcodes.firstOrNull { it.contains(digits) }
  }
}
