package com.polemarxos.metapin.core

import com.polemarxos.metapin.core.io.FileData
import java.io.File
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.ZoneOffset

object TestUtil {
    val ATHENS = GeoPoint(37.971536, 23.725750, 156.5, 271.25)
    val SOUTH_WEST = GeoPoint(-33.856784, -151.215297) // negative both
    val ZONE: ZoneId = ZoneId.of("Europe/Athens")

    val scenarios: List<Pair<String, MetaEdit>> = listOf(
        "gps" to MetaEdit(gps = GpsChange.Set(ATHENS)),
        "gps2" to MetaEdit(gps = GpsChange.Set(SOUTH_WEST)),
        "text" to MetaEdit(text = mapOf(TextField.AUTHOR to "Γιώργος Παπαδόπουλος", TextField.COPYRIGHT to "© 2026 MetaPin",
            TextField.DESCRIPTION to "Ακρόπολη at sunset", TextField.MAKE to "Xiaomi", TextField.MODEL to "17 Ultra")),
        "date" to MetaEdit(date = DateChange.Set(LocalDateTime.of(2024, 8, 15, 19, 30, 5), ZoneOffset.ofHours(3))),
        "shift" to MetaEdit(date = DateChange.Shift(3600 * 2 + 61)),
        "nogps" to MetaEdit(gps = GpsChange.Remove),
        "strip" to MetaEdit(stripAll = true),
        "all" to MetaEdit(gps = GpsChange.Set(ATHENS), date = DateChange.Set(LocalDateTime.of(2024, 8, 15, 19, 30, 5), ZoneOffset.ofHours(3)),
            text = mapOf(TextField.AUTHOR to "Author A")),
    )

    /** Copies [src] to [dst] and applies [edit] there. */
    fun edit(src: File, dst: File, edit: MetaEdit): Pair<Format, Boolean> {
        dst.parentFile.mkdirs()
        src.copyTo(dst, overwrite = true)
        FileData(dst).use { d ->
            val f = Detect.format(d, dst.name)
            if (!f.writable) return f to false
            val changed = MetaWriter.apply(d, f, edit, {
                val t = File.createTempFile("mptmp", ".tmp", dst.parentFile); t.deleteOnExit(); FileData(t)
            }, ZONE)
            return f to changed
        }
    }

    fun summary(f: File): Summary = FileData(f, false).use { MetaReader.summary(it, f.name, ZONE) }
}
