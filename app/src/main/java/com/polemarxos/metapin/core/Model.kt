package com.polemarxos.metapin.core

import java.time.LocalDateTime
import java.time.ZoneOffset

/** A place on Earth. Altitude in metres above sea level, direction in degrees (0 = north, clockwise). */
data class GeoPoint(
    val lat: Double,
    val lon: Double,
    val alt: Double? = null,
    val direction: Double? = null,
) {
    init {
        require(lat in -90.0..90.0 && lon in -180.0..180.0) { "Coordinates out of range" }
    }

    fun valid() = !lat.isNaN() && !lon.isNaN()
}

/** The text fields a user can edit (images only). */
enum class TextField { AUTHOR, COPYRIGHT, DESCRIPTION, MAKE, MODEL }

sealed interface GpsChange {
    data object Keep : GpsChange
    data object Remove : GpsChange
    data class Set(val point: GeoPoint) : GpsChange
}

sealed interface DateChange {
    data object Keep : DateChange
    /** Sets the time the photo was taken (and digitized/modified). [offset] null keeps or leaves out the time zone. */
    data class Set(val time: LocalDateTime, val offset: ZoneOffset? = null) : DateChange
    /** Moves every date by this many seconds (fixes a camera clock). */
    data class Shift(val seconds: Long) : DateChange
}

/** Everything one save can change. */
data class MetaEdit(
    val gps: GpsChange = GpsChange.Keep,
    val date: DateChange = DateChange.Keep,
    /** Field → new value; an empty string clears the field. */
    val text: Map<TextField, String> = emptyMap(),
    /** Removes all personal metadata (location, dates, camera, author …). Keeps orientation and colour profile. */
    val stripAll: Boolean = false,
) {
    val isEmpty get() = gps == GpsChange.Keep && date == DateChange.Keep && text.isEmpty() && !stripAll
}

enum class Kind { IMAGE, VIDEO, OTHER }

enum class Format(val label: String, val kind: Kind, val writable: Boolean, val mime: String) {
    JPEG("JPEG", Kind.IMAGE, true, "image/jpeg"),
    PNG("PNG", Kind.IMAGE, true, "image/png"),
    WEBP("WebP", Kind.IMAGE, true, "image/webp"),
    HEIF("HEIC / HEIF", Kind.IMAGE, true, "image/heif"),
    AVIF("AVIF", Kind.IMAGE, true, "image/avif"),
    DNG("DNG", Kind.IMAGE, true, "image/x-adobe-dng"),
    TIFF("TIFF", Kind.IMAGE, true, "image/tiff"),
    RAW("RAW", Kind.IMAGE, false, "image/x-raw"),
    GIF("GIF", Kind.IMAGE, false, "image/gif"),
    BMP("BMP", Kind.IMAGE, false, "image/bmp"),
    PSD("PSD", Kind.IMAGE, false, "image/vnd.adobe.photoshop"),
    ICO("ICO", Kind.IMAGE, false, "image/x-icon"),
    MP4("MP4", Kind.VIDEO, true, "video/mp4"),
    MOV("MOV", Kind.VIDEO, true, "video/quicktime"),
    GP3("3GP", Kind.VIDEO, true, "video/3gpp"),
    MKV("MKV / WebM", Kind.VIDEO, false, "video/x-matroska"),
    AVI("AVI", Kind.VIDEO, false, "video/x-msvideo"),
    UNKNOWN("Unknown", Kind.OTHER, false, "application/octet-stream");

    val isVideo get() = kind == Kind.VIDEO
    /** Text fields (author, copyright …) are kept in EXIF, which videos don't have. */
    val supportsText get() = writable && kind == Kind.IMAGE
}

/** What the app shows on a file's page. */
data class Summary(
    val format: Format,
    val gps: GeoPoint? = null,
    val taken: LocalDateTime? = null,
    val offset: ZoneOffset? = null,
    val text: Map<TextField, String> = emptyMap(),
    val width: Int? = null,
    val height: Int? = null,
    val durationMs: Long? = null,
    val orientation: Int? = null,
    val lens: String? = null,
    val iso: String? = null,
    val exposure: String? = null,
    val fNumber: String? = null,
    val focal: String? = null,
    val software: String? = null,
)

/** A file the app can't change, with the reason shown to the user. */
class NotWritableException(message: String) : Exception(message)

class BadFileException(message: String) : Exception(message)
