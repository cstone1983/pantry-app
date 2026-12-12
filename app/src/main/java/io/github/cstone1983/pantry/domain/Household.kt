package io.github.cstone1983.pantry.domain

import org.json.JSONObject

/** The family group as the server tells it: owners set on the server, members added in the app. */
data class Household(
  val you: String,
  val youAreOwner: Boolean,
  val owners: List<String>,
  val members: List<Member>,
) {
  data class Member(val username: String, val name: String)

  companion object {
    /** Reads the server's answer; missing parts read as empty rather than failing. */
    fun parse(o: JSONObject): Household {
      val owners = o.optJSONArray("owners")?.let { a -> (0 until a.length()).map { a.optString(it) }.filter { it.isNotBlank() } }.orEmpty()
      val members = o.optJSONArray("members")?.let { a ->
        (0 until a.length()).mapNotNull { i ->
          val m = a.optJSONObject(i) ?: return@mapNotNull null
          val user = m.optString("username").trim()
          if (user.isEmpty()) null else Member(user, m.optString("name").trim())
        }
      }.orEmpty()
      return Household(o.optString("you"), o.optBoolean("owner", false), owners, members)
    }

    private val USERNAME = Regex("^[A-Za-z0-9._@+-]{1,150}$")

    /** The same rule the server uses for Authentik sign-in names. */
    fun validUsername(name: String): Boolean = USERNAME.matches(name.trim())
  }
}
