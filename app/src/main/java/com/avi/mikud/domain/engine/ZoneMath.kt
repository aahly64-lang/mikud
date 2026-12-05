package com.avi.mikud.domain.engine

import com.avi.mikud.domain.model.Zone
import kotlin.math.asin
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

/** Places ("zones") on the child's phone: distance, inside / outside, and how hard to look. Pure. */
object ZoneMath {
    /** Within this distance of a place's edge the phone watches closely (GPS); farther away, cheap Wi-Fi / cell location is enough. */
    const val NEAR_M = 2_000.0
    /** Fixes less accurate than this are ignored (they could flip inside / outside by mistake). */
    const val MAX_ACCURACY_M = 400f

    fun distanceM(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Double {
        val r = 6_371_000.0
        val dLat = Math.toRadians(lat2 - lat1)
        val dLon = Math.toRadians(lon2 - lon1)
        val a = sin(dLat / 2).pow(2) + cos(Math.toRadians(lat1)) * cos(Math.toRadians(lat2)) * sin(dLon / 2).pow(2)
        return 2 * r * asin(sqrt(a.coerceIn(0.0, 1.0)))
    }

    /**
     * The new inside / outside state of [z] for a fix, or null when the fix can't tell (too inaccurate,
     * or on the edge). Entering needs the fix clearly inside, leaving needs it clearly outside, so a
     * phone standing at the edge doesn't send "arrived / left / arrived".
     */
    fun inside(z: Zone, lat: Double, lon: Double, accuracyM: Float, wasInside: Boolean?): Boolean? {
        if (accuracyM > MAX_ACCURACY_M) return null
        val d = distanceM(z.lat, z.lon, lat, lon)
        val margin = maxOf(25.0, accuracyM.toDouble() * 0.5)
        return when {
            d <= z.radiusM -> if (wasInside == true || d + accuracyM <= z.radiusM + margin) true else null
            d > z.radiusM + margin -> false
            else -> wasInside
        }
    }

    /** True when the phone is close enough to some place's edge to need precise (GPS) checks. */
    fun near(zones: List<Zone>, lat: Double, lon: Double): Boolean =
        zones.any { kotlin.math.abs(distanceM(it.lat, it.lon, lat, lon) - it.radiusM) <= NEAR_M }
}
