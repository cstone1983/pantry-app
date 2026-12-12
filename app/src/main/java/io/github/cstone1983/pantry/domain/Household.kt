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

  /** Someone already on the sign-in server (Authentik), for the owner's picker. */
  data class Person(
    val username: String,
    val name: String,
    val owner: Boolean,
    val member: Boolean,
    val you: Boolean,
    /** In another family group, or owns one, so they can't be added here. */
    val elsewhere: Boolean = false,
  ) {
    val shown: String get() = name.ifBlank { username }

    /** Not in the group yet and free to join, so the owner can add them. */
    val pickable: Boolean get() = !owner && !member && !you && !elsewhere
  }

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

    /** The server's people list; rows without a usable sign-in name are left out. */
    fun parsePeople(o: JSONObject): List<Person> {
      val a = o.optJSONArray("people") ?: return emptyList()
      return (0 until a.length()).mapNotNull { i ->
        val p = a.optJSONObject(i) ?: return@mapNotNull null
        val user = p.optString("username").trim()
        if (!validUsername(user)) null
        else Person(user, p.optString("name").trim(), p.optBoolean("owner"), p.optBoolean("member"), p.optBoolean("you"), p.optBoolean("elsewhere"))
      }
    }

    /**
     * People matching what the owner typed (name or sign-in name, any case), people who can be
     * added first, then by name.
     */
    fun filterPeople(people: List<Person>, query: String): List<Person> {
      val q = query.trim().lowercase()
      return people
        .filter { q.isEmpty() || it.username.lowercase().contains(q) || it.name.lowercase().contains(q) }
        .sortedWith(compareBy<Person>({ !it.pickable }, { it.shown.lowercase() }, { it.username.lowercase() }))
    }

    private val USERNAME = Regex("^[A-Za-z0-9._@+-]{1,150}$")

    /** The same rule the server uses for Authentik sign-in names. */
    fun validUsername(name: String): Boolean = USERNAME.matches(name.trim())
  }
}
