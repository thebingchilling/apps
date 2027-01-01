package app.nowbar.core

data class PlaceName(val full: String, val short: String) {
    companion object {
        fun of(name: String, detail: String?, nameFirst: Boolean = true): PlaceName {
            val extra = detail?.takeIf { it.isNotBlank() && it != name }
                ?: return PlaceName(name, name)
            return PlaceName(if (nameFirst) "$name, $extra" else "$extra, $name", name)
        }
    }
}

data class AddressParts(
    val street: String? = null,
    val suburb: String? = null,
    val city: String? = null,
    val county: String? = null,
    val region: String? = null,
    val country: String? = null,
)

enum class PlaceDetail { CITY, SUBURB, STREET }

/** Picks "suburb, city", or "street, city" where the suburb is missing or is the city itself. */
object PlaceNaming {
    private val SHORT = mapOf(
        "Street" to "St", "Road" to "Rd", "Avenue" to "Ave", "Drive" to "Dr", "Lane" to "Ln",
        "Boulevard" to "Blvd", "Highway" to "Hwy", "Parade" to "Pde", "Crescent" to "Cres", "Parkway" to "Pkwy",
    )
    private val COMPASS = setOf("North", "South", "East", "West")

    fun choose(found: List<AddressParts>, detail: PlaceDetail): PlaceName? {
        val nearest = found.firstOrNull() ?: return null
        val city = listOf(nearest.city, nearest.county, nearest.region, nearest.country)
            .firstOrNull { !it.isNullOrBlank() } ?: return null
        // The nearest address often lacks a suburb or street while the next one along has it.
        val sameCity = found.filter { it.city == nearest.city }
        fun first(part: (AddressParts) -> String?) = sameCity.firstNotNullOfOrNull { a ->
            part(a)?.substringBefore(", ")?.takeIf { it.isNotBlank() && !it.equals(city, ignoreCase = true) }
        }
        val suburb = if (detail >= PlaceDetail.SUBURB) first { it.suburb } else null
        val street = if (detail >= PlaceDetail.STREET) first { a -> a.street?.takeIf { it != UNNAMED } } else null
        val specific = suburb ?: street?.let(::shorten)
        return if (specific != null) PlaceName.of(city, specific, nameFirst = false)
        else PlaceName.of(city, nearest.region)
    }

    fun shorten(street: String): String {
        val words = street.split(' ').toMutableList()
        val i = if (words.last() in COMPASS) words.lastIndex - 1 else words.lastIndex
        val short = SHORT[words.getOrNull(i)] ?: return street
        if (i == 0 || words[i - 1] == "The") return street
        words[i] = short
        return words.joinToString(" ")
    }

    private const val UNNAMED = "Unnamed Road"
}
