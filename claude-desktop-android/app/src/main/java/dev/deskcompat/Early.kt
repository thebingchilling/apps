package dev.deskcompat

/** The script Claude adds to its page, as it can be kept between starts: without the values that are new at each one. */
object Early {
    private const val SECRET = "@cda-secret@"; private const val TOKEN = "@cda-token@"; private val token = Regex("\"frameToken\":\"([0-9a-f-]{36})\"")
    // Claude draws this at random to choose which starts it measures.
    private val draw = Regex("-draw=0(\\.\\d+)?(e-\\d+)?\"")
    /** Null if the values are not where they should be. */
    fun plain(script: String, secret: String): String? { val t = token.find(script) ?: return null; if (secret.isEmpty() || secret !in script) return null
        return script.replaceRange(t.range, "\"frameToken\":\"$TOKEN\"").replace(secret, SECRET) }
    fun fill(plain: String, secret: String, token: String) = plain.replace(TOKEN, token).replace(SECRET, secret)
    fun same(a: String, b: String?) = b != null && (a == b || draw.replace(a, "") == draw.replace(b, ""))
}
