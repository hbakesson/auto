package com.example.nearestcirclek

/**
 * A chain the app can search for in OpenStreetMap. Names are the chains' own brand names,
 * as they appear in Google Maps. Within each [Kind] the order is roughly by size in Sweden
 * (largest first); the settings screen lists them in this order.
 *
 * @param photonQuery free-text query sent to Photon.
 * @param nameMatch matches the chain's name in results (Photon and Overpass both match loosely).
 * @param overpassRegex POSIX regex for Overpass `brand`/`name` filters (case-insensitive).
 */
enum class Brand(
    val kind: Kind,
    val displayName: String,
    /** Used where the full name plus a detour ("McDonald's +3 min") is too wide for a row. */
    val shortName: String = displayName,
    val photonQuery: String,
    val nameMatch: Regex,
    val overpassRegex: String,
) {
    // Fuel stations.
    CIRCLE_K(Kind.FUEL, "Circle K", photonQuery = "circle k", nameMatch = name("""circle\s*k"""), overpassRegex = "circle ?k"),
    OKQ8(Kind.FUEL, "OKQ8", photonQuery = "okq8", nameMatch = name("""okq\s*8"""), overpassRegex = "okq ?8"),
    PREEM(Kind.FUEL, "Preem", photonQuery = "preem", nameMatch = name("""\bpreem\b"""), overpassRegex = "preem"),
    ST1(Kind.FUEL, "St1", photonQuery = "st1", nameMatch = name("""\bst\s?1\b"""), overpassRegex = "^st ?1"),
    INGO(Kind.FUEL, "Ingo", photonQuery = "ingo", nameMatch = name("""\bingo\b"""), overpassRegex = "^ingo"),
    QSTAR(Kind.FUEL, "Qstar", photonQuery = "qstar", nameMatch = name("""q\s*star"""), overpassRegex = "q ?star"),
    TANKA(Kind.FUEL, "Tanka", photonQuery = "tanka", nameMatch = name("""\btanka\b"""), overpassRegex = "^tanka"),
    SHELL(Kind.FUEL, "Shell", photonQuery = "shell", nameMatch = name("""\bshell\b"""), overpassRegex = "shell"),
    BILISTEN(Kind.FUEL, "Bilisten", photonQuery = "bilisten", nameMatch = name("""bilisten"""), overpassRegex = "bilisten"),
    DIN_X(Kind.FUEL, "Din-X", photonQuery = "din-x", nameMatch = name("""\bdin\s*-?\s*x\b"""), overpassRegex = "din ?-?x"),

    // Burger chains.
    MCDONALDS(Kind.BURGER, "McDonald's", shortName = "McD", photonQuery = "mcdonald's", nameMatch = name("""mc\s*donald"""), overpassRegex = "mc ?donald"),
    // "Max" or "Max Burgers", but not "Maxi" or "Maximilian".
    MAX(Kind.BURGER, "Max", photonQuery = "max", nameMatch = name("""^max(\s|$)"""), overpassRegex = "^max( |$)"),
    BURGER_KING(Kind.BURGER, "Burger King", shortName = "BK", photonQuery = "burger king", nameMatch = name("""burger\s*king"""), overpassRegex = "burger ?king"),
    SIBYLLA(Kind.BURGER, "Sibylla", photonQuery = "sibylla", nameMatch = name("""sibylla"""), overpassRegex = "sibylla"),
    BRODERNAS(Kind.BURGER, "Brödernas", photonQuery = "brödernas", nameMatch = name("""br[öo]dernas"""), overpassRegex = "br[öo]dernas"),
    BASTARD_BURGERS(Kind.BURGER, "Bastard Burgers", shortName = "Bastard", photonQuery = "bastard burgers", nameMatch = name("""bastard\s*burger"""), overpassRegex = "bastard ?burger"),
    FRASSES(Kind.BURGER, "Frasses", photonQuery = "frasses", nameMatch = name("""frasses"""), overpassRegex = "frasses"),
    JURESKOGS(Kind.BURGER, "Jureskogs", photonQuery = "jureskogs", nameMatch = name("""jureskog"""), overpassRegex = "jureskog"),
    PRIME_BURGER(Kind.BURGER, "Prime Burger", shortName = "Prime", photonQuery = "prime burger", nameMatch = name("""prime\s*burger"""), overpassRegex = "prime ?burger"),
    FLIPPIN_BURGERS(Kind.BURGER, "Flippin' Burgers", shortName = "Flippin'", photonQuery = "flippin burgers", nameMatch = name("""flippin"""), overpassRegex = "flippin"),
    ;

    /**
     * OSM `amenity` values places of this chain may be tagged with. Some burger chains are
     * mapped as `restaurant` rather than `fast_food`.
     */
    val amenities: List<String> get() = kind.amenities

    /** One character for the map marker of a place that isn't from the primary chain. */
    val markerLabel: String get() = shortName.take(1).uppercase()

    enum class Kind(val amenities: List<String>) {
        FUEL(listOf("fuel")),
        BURGER(listOf("fast_food", "restaurant")),
    }

    companion object {
        fun of(kind: Kind): List<Brand> = entries.filter { it.kind == kind }
    }
}

private fun name(pattern: String) = Regex(pattern, RegexOption.IGNORE_CASE)

/** What the three buttons on the home screen search for. The chains come from [Settings]. */
enum class Category { FUEL, BURGER, COMBO }

/**
 * Chains searched together, showing the [count] best places among them. For [Category.FUEL]
 * and [Category.BURGER] the first group is the driver's primary chain (3 places) and the
 * second is the nearest one place among their other chosen chains.
 */
data class Group(val brands: List<Brand>, val count: Int)

/**
 * What a [Category] searches for with the driver's chosen chains.
 *
 * @param pairedWith if non-empty, only places that have one of these chains within
 *   [Combos.MAX_PAIR_METERS] are shown (one stop for both fuel and food).
 */
data class SearchPlan(val groups: List<Group>, val pairedWith: List<Brand> = emptyList()) {
    companion object {
        const val PRIMARY_COUNT = 3
        const val OTHERS_COUNT = 1
        const val COMBO_COUNT = 4

        fun of(category: Category, settings: Settings): SearchPlan = when (category) {
            Category.FUEL -> primaryAndOthers(settings, Brand.Kind.FUEL)
            Category.BURGER -> primaryAndOthers(settings, Brand.Kind.BURGER)
            Category.COMBO -> SearchPlan(
                listOf(Group(settings.chosen(Brand.Kind.FUEL), COMBO_COUNT)),
                pairedWith = settings.chosen(Brand.Kind.BURGER),
            )
        }

        private fun primaryAndOthers(settings: Settings, kind: Brand.Kind): SearchPlan {
            val primary = settings.primary(kind)
            val others = settings.chosen(kind) - primary
            return SearchPlan(
                listOfNotNull(
                    Group(listOf(primary), PRIMARY_COUNT),
                    others.takeIf { it.isNotEmpty() }?.let { Group(it, OTHERS_COUNT) },
                ),
            )
        }
    }
}

/** Pairs fuel stations with a nearby food place. */
object Combos {
    /** "Next door": close enough to walk or drive over in a minute. */
    const val MAX_PAIR_METERS = 500.0

    /**
     * Keeps the [stations] that have a [food] place within [maxMeters], in their original
     * order, each with its closest food place attached.
     */
    fun pair(stations: List<Station>, food: List<Station>, maxMeters: Double = MAX_PAIR_METERS): List<Station> =
        stations.mapNotNull { station ->
            food.map { it to StationRepository.haversineMeters(station.latitude, station.longitude, it.latitude, it.longitude) }
                .filter { (_, meters) -> meters <= maxMeters }
                .minByOrNull { (_, meters) -> meters }
                ?.let { (place, meters) -> station.copy(nearbyFood = place, nearbyFoodMeters = meters) }
        }
}
