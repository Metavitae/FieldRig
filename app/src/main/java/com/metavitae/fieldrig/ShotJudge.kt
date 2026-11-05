package com.metavitae.fieldrig

import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

/**
 * The shot judge (founder, Nov 5: zoom and the target's perceived movement are how the game decides a shot).
 * Inputs at the moment of SHOOT: the weapon, the distance (from body size in the zoomed picture), the shooter's
 * steadiness (gyroscope), the target's movement across the picture (camera, own swing taken out) and the target
 * phone's word (still / walking / running). Output: hit + zone, or miss + why, and how far to lead.
 *
 * Range, reload and damage come from the weapon sheet v2.5/2.6. Projectile speed and spread are FIRST GUESSES
 * for feel (not in the sheet yet) — the field test is what tunes them.
 */
object ShotJudge {
    data class Weapon(val id: String, val name: String, val range: Float, val speedMps: Float, val spreadAt10m: Float, val damage: Int, val longRange: Boolean)
    val WEAPONS = listOf(
        Weapon("crossbow", "Crossbow", 40f, 60f, 0.03f, 60, false),
        Weapon("longbow", "Longbow", 80f, 55f, 0.05f, 35, true),
        Weapon("pistol", "Flintlock pistol", 20f, 120f, 0.08f, 70, false),
        Weapon("longrifle", "Long rifle", 90f, 300f, 0.04f, 90, true),
        Weapon("shotgun", "Shotgun", 25f, 400f, 0.35f, 35, false),
        Weapon("scoped", "Scoped rifle", 150f, 800f, 0.01f, 55, true),
    )

    /** How long the hand's wobble is counted before the shot leaves (reaction + trigger). */
    const val WOBBLE_S = 0.08f
    /** Walking and running speeds used when the camera could not see the movement (direction unknown). */
    fun phoneSpeed(state: String?) = when (state) { "walking" -> 1.3f; "running" -> 3.0f; else -> 0f }

    data class Verdict(val hit: Boolean, val zone: String, val reason: String, val leadM: Float, val leadBodies: Float,
                       val flightS: Float, val shakeM: Float, val landX: Float, val landY: Float)

    /**
     * pose: the body at the trigger moment (upright, 0..1). distM: distance. yawRate: shooter's turning (rad/s) at the trigger.
     * targetMps: signed speed across the picture, + = moving right (null when the camera could not measure it).
     * w,h: picture size. focalPx: focal length in picture pixels at the current zoom. rnd: 0..1 for the wobble direction.
     */
    fun judge(wp: Weapon, pose: List<P>?, distM: Float, yawRate: Float, targetMps: Float?, phoneState: String?,
              w: Int, h: Int, focalPx: Float, rnd: Float = 0.5f): Verdict {
        if (pose == null || distM <= 0f) return Verdict(false, "none", "no body in the sight", 0f, 0f, 0f, 0f, 0.5f, 0.5f)
        if (distM > wp.range) return Verdict(false, "none", "out of range (%.0f m, ${wp.name} reaches %.0f m)".format(java.util.Locale.US, distM, wp.range), 0f, 0f, 0f, 0f, 0.5f, 0.5f)
        val flight = distM / wp.speedMps
        // the target keeps moving while the shot flies: it lands that far BEHIND the body's new position
        val speed = targetMps ?: phoneSpeed(phoneState)
        val unknownDir = targetMps == null && speed > 0f
        val lead = speed * flight                                    // metres the body moves during the flight
        val shake = abs(yawRate) * WOBBLE_S * distM                  // metres of wobble at the target
        val mToX = focalPx / distM / w                               // metres -> share of picture width
        val mToY = focalPx / distM / h
        val ang = rnd * 2 * Math.PI
        val dirX = if (unknownDir) (if (rnd < 0.5f) 1f else -1f) else 1f
        // land point, in the picture of the trigger moment, relative to the body: aim minus the body's travel, plus wobble
        val lx = 0.5f - lead * dirX * mToX + (shake * cos(ang)).toFloat() * mToX
        val ly = 0.5f + (shake * sin(ang)).toFloat() * mToY
        var zone = Zones.at(pose, w, h, lx, ly).zone
        // shotgun: the spread can still catch the body when the centre misses
        if (zone == "miss" && wp.spreadAt10m > 0.2f) {
            val r = wp.spreadAt10m * distM / 10f
            val steps = 8
            for (i in 0 until steps) { val a = i * 2 * Math.PI / steps
                val z = Zones.at(pose, w, h, lx + (r * cos(a)).toFloat() * mToX, ly + (r * sin(a)).toFloat() * mToY).zone
                if (z != "miss") { zone = z; break } }
        }
        val shW = kotlin.math.hypot((pose[11].x - pose[12].x) * w, (pose[11].y - pose[12].y) * h).coerceAtLeast(1f) / focalPx * distM
        val leadBodies = if (shW > 0) lead / (shW * 1.2f) else 0f
        val reason = when {
            zone != "miss" && lead < 0.05f && shake < 0.05f -> "clean hit"
            zone != "miss" -> "hit" + (if (lead >= 0.05f) " · they moved %.0f cm while it flew".format(java.util.Locale.US, lead * 100) else "") + (if (shake >= 0.05f) " · hand shook %.0f cm".format(java.util.Locale.US, shake * 100) else "")
            lead >= shake -> "miss · they moved %.0f cm while it flew%s · aim %.1f body-widths ahead".format(java.util.Locale.US, lead * 100, if (unknownDir) " (direction unknown)" else "", leadBodies)
            else -> "miss · hand shook %.0f cm at the target · hold steadier".format(java.util.Locale.US, shake * 100)
        }
        return Verdict(zone != "miss", zone, reason, lead, leadBodies, flight, shake, lx, ly)
    }
}
