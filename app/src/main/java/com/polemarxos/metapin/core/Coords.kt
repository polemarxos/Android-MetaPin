package com.polemarxos.metapin.core

import java.net.URLDecoder
import java.util.Locale

/** Turns whatever the user pastes (numbers, degrees, map links) into a place. */
object Coords {
    sealed interface Result {
        data class Ok(val point: GeoPoint) : Result
        /** A short link (maps.app.goo.gl …) that has to be opened first to see where it points. */
        data class Resolve(val url: String) : Result
        data object Fail : Result
    }

    private const val NUM = "-?\\d{1,3}(?:\\.\\d+)?"

    private val shortHosts = listOf("maps.app.goo.gl", "goo.gl/maps", "g.co/kgs", "maps.google.com/?cid", "share.google")

    fun parse(input: String): Result {
        val raw = input.trim()
        if (raw.isEmpty()) return Result.Fail
        val url = Regex("(https?://\\S+|geo:\\S+)", RegexOption.IGNORE_CASE).find(raw)?.value
        if (url != null) {
            fromUrl(url)?.let { return Result.Ok(it) }
            if (shortHosts.any { url.contains(it, ignoreCase = true) }) return Result.Resolve(url)
        }
        fromText(raw)?.let { return Result.Ok(it) }
        if (url != null) return Result.Resolve(url)
        return Result.Fail
    }

    fun fromUrl(u: String): GeoPoint? {
        val s = runCatching { URLDecoder.decode(u.replace("+", "%2B"), "UTF-8") }.getOrDefault(u)
        val pats = listOf(
            Regex("!3d($NUM)!4d($NUM)"),
            Regex("[?&#](?:q|query|ll|sll|center|destination|daddr|coordinate|coordinates|loc|point)=(?:loc:)?\\s*($NUM)\\s*[, ~]\\s*($NUM)"),
            Regex("[?&]cp=($NUM)~($NUM)"),
            Regex("mlat=($NUM)&mlon=($NUM)"),
            Regex("@($NUM),($NUM)"),
            Regex("#map=\\d+(?:\\.\\d+)?/($NUM)/($NUM)"),
            Regex("geo:($NUM),($NUM)", RegexOption.IGNORE_CASE),
            Regex("/maps/(?:search|dir|place)/\\+?($NUM),\\+?($NUM)"),
        )
        for (p in pats) {
            val m = p.find(s) ?: continue
            val lat = m.groupValues[1].toDouble()
            val lon = m.groupValues[2].toDouble()
            if (p.pattern.startsWith("geo:") && lat == 0.0 && lon == 0.0) continue
            if (lat in -90.0..90.0 && lon in -180.0..180.0) return GeoPoint(lat, lon)
        }
        return null
    }

    fun fromText(input: String): GeoPoint? {
        var s = input.uppercase(Locale.ROOT)
            .replace('′', '\'').replace('’', '\'').replace('‘', '\'').replace('´', '\'')
            .replace('″', '"').replace('”', '"').replace('“', '"').replace("''", "\"")
            .replace('º', '°').replace('˚', '°')
            .replace("Β", "N").replace("Ν", "S").replace("Α", "E").replace("Δ", "W") // Greek initials Β(όρειο) Ν(ότιο) Α(νατολικό) Δ(υτικό)
            .replace("NORTH", "N").replace("SOUTH", "S").replace("EAST", "E").replace("WEST", "W")
        // Decimal commas ("37,9755 23,7348" or "37,9755; 23,7348").
        if (!s.contains('.') && Regex("^\\s*-?\\d+,\\d+\\s*[;\\s/|]\\s*-?\\d+,\\d+\\s*$").matches(s)) {
            s = s.replace(Regex("(\\d),(\\d)"), "$1.$2")
        }
        val tokens = Regex("[NSEW]|-?\\d+(?:\\.\\d+)?").findAll(s).map { it.value }.toList()
        if (tokens.isEmpty() || tokens.size > 10) return null
        val letters = tokens.filter { it.length == 1 && it[0] in "NSEW" }
        val groups = ArrayList<Pair<Char?, List<Double>>>()
        if (letters.isEmpty()) {
            val nums = tokens.map { it.toDouble() }
            when (nums.size) {
                2 -> { groups += null to listOf(nums[0]); groups += null to listOf(nums[1]) }
                4 -> { groups += null to nums.subList(0, 2); groups += null to nums.subList(2, 4) }
                6 -> { groups += null to nums.subList(0, 3); groups += null to nums.subList(3, 6) }
                else -> return null
            }
        } else {
            if (letters.size != 2) return null
            val prefix = tokens.first().let { it.length == 1 && it[0] in "NSEW" }
            var cur = ArrayList<Double>()
            var letter: Char? = null
            for (t in tokens) {
                if (t.length == 1 && t[0] in "NSEW") {
                    if (prefix) {
                        if (letter != null) { groups += letter to cur; cur = ArrayList() }
                        letter = t[0]
                    } else { groups += t[0] to cur; cur = ArrayList() }
                } else cur += t.toDouble()
            }
            if (prefix && letter != null) groups += letter to cur
            if (groups.size != 2) return null
        }
        fun value(g: Pair<Char?, List<Double>>): Double? {
            val n = g.second
            if (n.isEmpty() || n.size > 3) return null
            val neg = n[0] < 0 || g.first == 'S' || g.first == 'W'
            val d = kotlin.math.abs(n[0])
            val m = n.getOrNull(1) ?: 0.0
            val sec = n.getOrNull(2) ?: 0.0
            if (m >= 60 || sec >= 60 || m < 0 || sec < 0) return null
            val v = d + m / 60 + sec / 3600
            return if (neg) -v else v
        }
        var a = value(groups[0]) ?: return null
        var b = value(groups[1]) ?: return null
        val la = groups[0].first; val lb = groups[1].first
        if ((la == 'E' || la == 'W') && (lb == 'N' || lb == 'S')) { val t = a; a = b; b = t }
        if (a !in -90.0..90.0 || b !in -180.0..180.0) return null
        if (a == 0.0 && b == 0.0) return null
        return GeoPoint(a, b)
    }

    fun format(p: GeoPoint): String = String.format(Locale.US, "%.6f, %.6f", p.lat, p.lon)

    fun formatDms(p: GeoPoint): String {
        fun one(v: Double, pos: Char, neg: Char): String {
            val a = kotlin.math.abs(v)
            val d = a.toInt()
            val mF = (a - d) * 60
            val m = mF.toInt()
            val s = (mF - m) * 60
            return String.format(Locale.US, "%d°%02d'%04.1f\"%c", d, m, s, if (v >= 0) pos else neg)
        }
        return one(p.lat, 'N', 'S') + " " + one(p.lon, 'E', 'W')
    }
}
