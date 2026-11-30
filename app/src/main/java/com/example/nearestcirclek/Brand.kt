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
        photonQuery = "mcdonald's",
        amenity = "fast_food",
        nameMatch = Regex("""mc\s*donald""", RegexOption.IGNORE_CASE),
        overpassRegex = "mc ?donald",
    ),
}

/** What the two buttons on the home screen search for. */
enum class Category(val brands: List<Pair<Brand, Int>>) {
    /** The three nearest Circle K stations. */
    FUEL(listOf(Brand.CIRCLE_K to 3)),

    /** The three nearest Max restaurants, then the nearest McDonald's. */
    BURGER(listOf(Brand.MAX to 3, Brand.MCDONALDS to 1)),
}
