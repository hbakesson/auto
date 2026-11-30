package com.example.nearestcirclek

/**
 * A chain the app can search for in OpenStreetMap.
 *
 * @param photonQuery free-text query sent to Photon.
 * @param amenity OSM `amenity` value the places are tagged with.
 * @param nameMatch matches the chain's name in results (Photon and Overpass both match loosely).
 * @param overpassRegex POSIX regex for Overpass `brand`/`name` filters (case-insensitive).
 */
enum class Brand(
    val displayName: String,
    /** Used where the full name plus a detour ("McDonald's +3 min") is too wide for a row. */
    val shortName: String = displayName,
    val photonQuery: String,
    val amenity: String,
    val nameMatch: Regex,
    val overpassRegex: String,
) {
    CIRCLE_K(
        displayName = "Circle K",
        photonQuery = "circle k",
        amenity = "fuel",
        nameMatch = Regex("""circle\s*k""", RegexOption.IGNORE_CASE),
        overpassRegex = "circle ?k",
    ),
    MAX(
        displayName = "Max",
        photonQuery = "max",
        amenity = "fast_food",
        // "Max" or "Max Burgers", but not "Maxi" or "Maximilian".
        nameMatch = Regex("""^max(\s|$)""", RegexOption.IGNORE_CASE),
        overpassRegex = "^max( |$)",
    ),
    MCDONALDS(
        displayName = "McDonald's",
        shortName = "McD",
        photonQuery = "mcdonald's",
        amenity = "fast_food",
        nameMatch = Regex("""mc\s*donald""", RegexOption.IGNORE_CASE),
        overpassRegex = "mc ?donald",
    ),
}

/**
 * What the buttons on the home screen search for.
 *
 * @param brands chains to list, each with how many places to show.
 * @param pairedWith if non-empty, only places that have one of these chains within
 *   [Combos.MAX_PAIR_METERS] are shown (one stop for both fuel and food).
 */
enum class Category(
    val brands: List<Pair<Brand, Int>>,
    val pairedWith: List<Brand> = emptyList(),
) {
    /** The three nearest Circle K stations. */
    FUEL(listOf(Brand.CIRCLE_K to 3)),

    /** The three nearest Max restaurants, then the nearest McDonald's. */
    BURGER(listOf(Brand.MAX to 3, Brand.MCDONALDS to 1)),

    /** The four nearest Circle K stations with a Max or McDonald's next door. */
    COMBO(listOf(Brand.CIRCLE_K to 4), pairedWith = listOf(Brand.MAX, Brand.MCDONALDS)),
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
