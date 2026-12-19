package io.github.cstone1983.pantry.domain

/**
 * Finds items that are probably the same thing under another name, such as "Italian Sauce
 * Traditional" and "Traditional Italian Sauce" from Prego. Open Food Facts, the other lookups and
 * Claude word the same product differently, and a second barcode for the same product (another
 * size or pack) would otherwise become a second item.
 *
 * Two names match when, leaving out the brand, sizes, small words and plurals, they have the same
 * words in any order, or one name's words are all in the other ("Taco Shells" and "Crunchy Taco
 * Shells"). Two different brands never match. A match is only ever a suggestion: the person says
 * whether it's the same item.
 */
object ItemMatch {
  /** What an item is compared by. */
  data class Item(val id: String, val name: String, val brand: String? = null)

  enum class Kind {
    /** The same words, in any order. */
    SAME_WORDS,
    /** One name's words are all in the other, which has a few more. */
    FEWER_WORDS,
  }

  data class Match(val item: Item, val kind: Kind, val extraWords: Int, val sameBrand: Boolean)

  /** A likely duplicate pair, [a] and [b] in a steady order (by name). */
  data class Pair(val a: Item, val b: Item, val kind: Kind) {
    val key: String get() = pairKey(a.id, b.id)
  }

  private val SMALL_WORDS = setOf("the", "a", "an", "and", "of", "with", "in", "for", "or", "to", "by")
  private val UNITS = setOf(
    "oz", "fl", "floz", "g", "gr", "gram", "grams", "kg", "lb", "lbs", "ml", "l", "liter", "litre", "ltr",
    "ct", "count", "pk", "pack", "pcs", "pc", "piece", "pieces", "each", "ea", "qt", "pt", "gal",
  )

  /** The words that matter in a name: no sizes, units, small words or plural endings. */
  fun words(text: String?): Set<String> {
    if (text.isNullOrBlank()) return emptySet()
    return text.lowercase()
      .replace("'", "").replace("\u2019", "")
      .split(Regex("[^a-z0-9]+"))
      .asSequence()
      .filter { it.isNotEmpty() }
      .filter { !it[0].isDigit() }
      .filter { it !in SMALL_WORDS && it !in UNITS }
      .map(::singular)
      .toSet()
  }

  private fun singular(w: String): String = when {
    w.length <= 3 -> w
    w.endsWith("ies") -> w.dropLast(3) + "y"
    w.endsWith("oes") -> w.dropLast(2)
    w.endsWith("sses") || w.endsWith("xes") || w.endsWith("ches") || w.endsWith("shes") -> w.dropLast(2)
    w.endsWith("ss") || w.endsWith("us") -> w
    w.endsWith("s") -> w.dropLast(1)
    else -> w
  }

  /** How [candidate] compares with [other], or null when they don't look like the same item. */
  fun compare(candidate: Item, other: Item): Match? {
    if (candidate.id == other.id && candidate.id.isNotEmpty()) return null
    val cb = words(candidate.brand)
    val ob = words(other.brand)
    val bothBranded = cb.isNotEmpty() && ob.isNotEmpty()
    if (bothBranded && cb.intersect(ob).isEmpty()) return null
    val rawC = words(candidate.name)
    val rawO = words(other.name)
    // A brand written into the name ("Prego Traditional Italian Sauce") counts as the brand.
    val sameBrand = bothBranded || (cb.isNotEmpty() && rawO.containsAll(cb)) || (ob.isNotEmpty() && rawC.containsAll(ob))
    val c = rawC - cb - ob
    val o = rawO - cb - ob
    if (c.isEmpty() || o.isEmpty()) return null
    if (c == o) return Match(other, Kind.SAME_WORDS, 0, sameBrand)
    val (small, big) = if (c.size <= o.size) c to o else o to c
    if (!big.containsAll(small)) return null
    val extra = big.size - small.size
    // One shared word is too little unless the brand is the same too ("Milk" isn't "Chocolate Milk").
    if (small.size < 2 && !sameBrand) return null
    if (extra > 3) return null
    return Match(other, Kind.FEWER_WORDS, extra, sameBrand)
  }

  /** Items that look like [candidate], the likeliest first. */
  fun matches(candidate: Item, items: List<Item>): List<Match> =
    items.mapNotNull { compare(candidate, it) }
      .sortedWith(compareBy<Match>({ it.kind.ordinal }, { it.extraWords }, { !it.sameBrand }, { it.item.name.lowercase() }))

  /** Every pair of items that look like the same thing, except pairs marked as different. */
  fun likelyPairs(items: List<Item>, notSame: Set<String> = emptySet()): List<Pair> {
    val sorted = items.sortedBy { it.name.lowercase() }
    val out = ArrayList<Pair>()
    for (i in sorted.indices) for (j in i + 1 until sorted.size) {
      val a = sorted[i]
      val b = sorted[j]
      if (pairKey(a.id, b.id) in notSame) continue
      val m = compare(a, b) ?: continue
      out += Pair(a, b, m.kind)
    }
    return out.sortedWith(compareBy({ it.kind.ordinal }, { it.a.name.lowercase() }))
  }

  /** The same key whichever way round the two ids are given. */
  fun pairKey(a: String, b: String): String = if (a <= b) "$a|$b" else "$b|$a"
}
