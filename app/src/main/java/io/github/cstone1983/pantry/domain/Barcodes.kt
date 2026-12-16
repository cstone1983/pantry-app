package io.github.cstone1983.pantry.domain

/** Barcode clean-up so one product scanned as UPC-A or EAN-13 is remembered once. */
object Barcodes {
  /** The form a barcode is stored under: digits-only UPC-A (12) becomes its EAN-13 (13). */
  fun normalize(raw: String): String? {
    val s = raw.trim().filterNot { it.isWhitespace() }
    if (s.isEmpty()) return null
    if (s.all { it.isDigit() } && s.length == 12) return "0$s"
    return s
  }

  /** True when [code] is a GTIN (8, 12, 13 or 14 digits) with a correct check digit. */
  fun isValidGtin(code: String): Boolean {
    if (code.length !in setOf(8, 12, 13, 14) || !code.all { it.isDigit() }) return false
    val digits = code.map { it - '0' }
    val body = digits.dropLast(1).reversed()
    val sum = body.withIndex().sumOf { (i, d) -> if (i % 2 == 0) d * 3 else d }
    return (10 - sum % 10) % 10 == digits.last()
  }

  /** UPC-E (8 digits, number system 0 or 1) written out as UPC-A, or null if it isn't one. */
  fun expandUpcE(code: String): String? {
    if (code.length != 8 || !code.all { it.isDigit() } || code[0] !in "01") return null
    val ns = code[0]
    val d = code.substring(1, 7)
    val check = code[7]
    val last = d[5]
    val (maker, item) = when (last) {
      '0', '1', '2' -> "${d[0]}${d[1]}${last}00" to "00${d[2]}${d[3]}${d[4]}"
      '3' -> "${d[0]}${d[1]}${d[2]}00" to "000${d[3]}${d[4]}"
      '4' -> "${d[0]}${d[1]}${d[2]}${d[3]}0" to "0000${d[4]}"
      else -> d.substring(0, 5) to "0000$last"
    }
    val upcA = "$ns$maker$item$check"
    return if (isValidGtin(upcA)) upcA else null
  }

  /**
   * The form the household server takes (6 to 14 digits, tried as [lookupForms] orders them), or
   * null for a code it can't look up, such as a shop's own short number or a code with letters.
   */
  fun serverForm(code: String): String? =
    lookupForms(code).firstOrNull { it.length in 6..14 && it.all(Char::isDigit) }

  /** The forms worth trying in an online lookup, the stored form first. */
  fun lookupForms(code: String): List<String> {
    val out = LinkedHashSet<String>()
    out += code
    if (code.length == 13 && code.startsWith("0")) out += code.substring(1)
    expandUpcE(code)?.let { out += it; out += "0$it" }
    return out.toList()
  }
}

/** How Claude joins in when a new barcode was scanned. */
enum class ClaudeStart {
  /** A lookup found it, so Claude isn't needed. */
  NONE,
  /** This phone isn't signed in to the household server, so Claude can't be asked. */
  SIGN_IN,
  /** Ask Claude about the barcode first; a photo of the front comes next if it doesn't know. */
  BARCODE,
  /** A code no online list or server lookup takes (a shop's own number): go straight to a photo. */
  PHOTO;

  companion object {
    fun of(found: Boolean, signedIn: Boolean, code: String): ClaudeStart = when {
      found -> NONE
      !signedIn -> SIGN_IN
      Barcodes.serverForm(code) == null -> PHOTO
      else -> BARCODE
    }
  }
}
