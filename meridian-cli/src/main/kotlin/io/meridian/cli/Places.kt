package io.meridian.cli

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import kotlin.math.round

/** One place the person chose to keep. Only names and coordinates are stored. */
@Serializable
internal data class SavedPlace(val name: String, val latitude: Double, val longitude: Double)

@Serializable
private data class PlacesFile(val schema: String = PlaceStore.SCHEMA, val places: List<SavedPlace> = emptyList())

/** A saved-places problem with the exit code the CLI should use. */
internal class PlacesException(message: String, val exitCode: Int) : IllegalArgumentException(message)

/**
 * The CLI's own saved-places file. Applications own saved places (PROJECT_OVERVIEW.md); the
 * engine and its storage contract are not involved. See docs/specs/SAVED_PLACES.md.
 */
internal class PlaceStore(private val file: Path) {
    companion object {
        const val SCHEMA = "meridian-places/1"
        const val LIMIT = 20
        private const val PRECISION = 10_000.0
        private const val LATITUDE_LIMIT = 90.0
        private const val LONGITUDE_LIMIT = 180.0

        private val fileJson = Json {
            prettyPrint = true
            encodeDefaults = true
        }
        private val outputJson = Json { encodeDefaults = true }

        /** `$MERIDIAN_HOME/places.json`, else `~/.config/meridian/places.json`. */
        fun default(): PlaceStore {
            val home = System.getenv("MERIDIAN_HOME")?.takeIf { it.isNotBlank() }
                // Tests run in one process and cannot set an environment variable.
                ?: System.getProperty("meridian.home")?.takeIf { it.isNotBlank() }
            val directory = home?.let { Path.of(it) }
                ?: Path.of(System.getProperty("user.home"), ".config", "meridian")
            return PlaceStore(directory.resolve("places.json"))
        }

        fun text(places: List<SavedPlace>): String = if (places.isEmpty()) {
            "No saved places."
        } else {
            places.mapIndexed { index, place ->
                "${index + 1}. ${place.name} (${Fmt.two(place.latitude)}, ${Fmt.two(place.longitude)})"
            }.joinToString("\n")
        }

        fun json(places: List<SavedPlace>): String = outputJson.encodeToString(PlacesFile(places = places))

        /** Newest first, replacing the entry at the same coordinates. */
        fun added(places: List<SavedPlace>, place: SavedPlace): List<SavedPlace> {
            val existing = places.indexOfFirst { sameSpot(it, place) }
            val rest = if (existing >= 0) places.filterIndexed { index, _ -> index != existing } else places
            if (existing < 0 && rest.size >= LIMIT) {
                throw PlacesException("Saved places are full ($LIMIT). Remove one first.", Exit.USAGE)
            }
            return listOf(place) + rest
        }

        fun removed(places: List<SavedPlace>, selector: String): List<SavedPlace> {
            val index = selector.toIntOrNull()?.let { byIndex(places, it) } ?: byName(places, selector)
            return places.filterIndexed { position, _ -> position != index }
        }

        private fun byIndex(places: List<SavedPlace>, index: Int): Int {
            if (index !in 1..places.size) {
                throw PlacesException("There is no saved place $index; there are ${places.size}.", Exit.USAGE)
            }
            return index - 1
        }

        private fun byName(places: List<SavedPlace>, selector: String): Int {
            val matches = places.withIndex().filter { it.value.name.equals(selector.trim(), ignoreCase = true) }
            if (matches.isEmpty()) throw PlacesException("No saved place is called \"$selector\".", Exit.USAGE)
            if (matches.size > 1) {
                throw PlacesException("More than one saved place is called \"$selector\"; use an index.", Exit.USAGE)
            }
            return matches.single().index
        }

        private fun sameSpot(a: SavedPlace, b: SavedPlace): Boolean =
            round(a.latitude * PRECISION) == round(b.latitude * PRECISION) &&
                round(a.longitude * PRECISION) == round(b.longitude * PRECISION)
    }

    fun load(): List<SavedPlace> {
        if (!Files.exists(file)) return emptyList()
        val parsed = parse(read())
        if (parsed.schema != SCHEMA) throw invalid("use an unknown format")
        parsed.places.forEach(::requireValid)
        return parsed.places
    }

    fun save(places: List<SavedPlace>) {
        try {
            Files.createDirectories(file.parent)
            val temporary = Files.createTempFile(file.parent, "places", ".tmp")
            try {
                Files.writeString(temporary, fileJson.encodeToString(PlacesFile(places = places)) + "\n")
                replace(temporary)
            } finally {
                Files.deleteIfExists(temporary)
            }
        } catch (e: PlacesException) {
            throw e
        } catch (_: Exception) {
            throw PlacesException("Could not save places to $file.", Exit.NO_DATA)
        }
    }

    private fun read(): String = try {
        Files.readString(file)
    } catch (_: Exception) {
        throw PlacesException("Could not read saved places from $file.", Exit.NO_DATA)
    }

    private fun parse(text: String): PlacesFile = try {
        fileJson.decodeFromString<PlacesFile>(text)
    } catch (_: Exception) {
        throw invalid("are not valid")
    }

    private fun invalid(problem: String) =
        PlacesException("Saved places at $file $problem; move the file away to start again.", Exit.NO_DATA)

    private fun requireValid(place: SavedPlace) {
        if (!valid(place)) throw invalid("contain an invalid place")
    }

    private fun valid(place: SavedPlace): Boolean = place.name.isNotBlank() && inRange(place)

    private fun inRange(place: SavedPlace): Boolean =
        coordinate(place.latitude, LATITUDE_LIMIT) && coordinate(place.longitude, LONGITUDE_LIMIT)

    private fun coordinate(value: Double, limit: Double): Boolean = value.isFinite() && value in -limit..limit

    private fun replace(temporary: Path) {
        try {
            Files.move(temporary, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
        } catch (_: AtomicMoveNotSupportedException) {
            Files.move(temporary, file, StandardCopyOption.REPLACE_EXISTING)
        }
    }
}
