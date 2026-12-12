package io.github.cstone1983.pantry.data

/** Pictures kept by the household server are named by an address like `/images/<32 hex>`. */
object ServerPictures {
  private val path = Regex("^/images/[0-9a-f]{32}$")

  fun isServerPath(url: String?): Boolean = url != null && path.matches(url)
}
