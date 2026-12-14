package com.pajero.sound.data

import kotlin.math.abs
import kotlin.math.sign

/**
 * Where the left/right image goes, stage by stage. The Rockford 8701A222 only gets Teyes FRONT L/R (2 inputs) and
 * spreads them over all speakers itself, so everything that makes Teyes FL and FR differ shifts the whole stage.
 *
 * Shift sign: + = to the RIGHT, - = to the LEFT. Units differ per stage (Teyes steps, amp steps, delay units), so
 * each one is also given as a fraction of its own full range; the "net" is only a rough direction indicator.
 *
 * Directions:
 *  - Teyes balance 0..16, 8 = centre, lower = left: field preset "driver" sets (4,4) in com.syu.ms [static; LHD].
 *  - Teyes level per speaker 0..16, 8 = 0 dB: the louder side pulls the image.
 *  - Teyes delay per speaker: the later side loses (precedence effect), the image goes to the earlier side.
 *  - Amp balance 0 right .. 11 .. 22 left (fw/hiworld_mt08_patch README).
 */
data class Shift(val label: String, val detail: String, val value: Int?, val range: Int) {
    /** -1..1, null = not reported. */
    val frac: Float? get() = value?.let { (it.toFloat() / range).coerceIn(-1f, 1f) }
    val known get() = value != null
    val centred get() = value == 0
}

object Stereo {
    const val TEYES_MID = 8
    const val AMP_MID = 11
    private const val DELAY_RANGE = 20

    fun teyesBalance(bal: Int?) = Shift("Teyes balance", bal?.let { "$it of 16 (8 = centre)" } ?: "not reported",
        bal?.let { it - TEYES_MID }, TEYES_MID)

    fun teyesLevel(fl: Int?, fr: Int?) = Shift("Teyes level FL / FR",
        if (fl == null || fr == null) "not reported" else "FL $fl · FR $fr (8 = 0 dB)",
        if (fl == null || fr == null) null else fr - fl, 16)

    fun teyesDelay(fl: Int?, fr: Int?) = Shift("Teyes delay FL / FR",
        if (fl == null || fr == null) "not reported" else "FL $fl · FR $fr (0 = none)",
        if (fl == null || fr == null) null else fl - fr, DELAY_RANGE)

    fun ampBalance(label: String, bal: Int?) = Shift(label, bal?.let { "$it of 22 (11 = centre)" } ?: "not reported",
        bal?.let { AMP_MID - it }, AMP_MID)

    /** Rough overall direction -1..1 from the known stages. */
    fun net(shifts: List<Shift>): Float = shifts.mapNotNull { it.frac }.sum().coerceIn(-1f, 1f)

    fun side(v: Int?): String = when {
        v == null -> "?"
        v == 0 -> "centre"
        v > 0 -> "R ${abs(v)}"
        else -> "L ${abs(v)}"
    }

    /** One-line verdict: which stages push which way. */
    fun verdict(shifts: List<Shift>): String {
        val off = shifts.filter { it.known && !it.centred }
        if (off.isEmpty()) return if (shifts.all { it.known }) "Nothing in the chain shifts left/right."
                                  else "Nothing reported shifts left/right (some values are unknown)."
        val r = off.filter { (it.value ?: 0) > 0 }.map { it.label }
        val l = off.filter { (it.value ?: 0) < 0 }.map { it.label }
        return listOfNotNull(
            r.takeIf { it.isNotEmpty() }?.let { "To the RIGHT: " + it.joinToString(", ") },
            l.takeIf { it.isNotEmpty() }?.let { "To the LEFT: " + it.joinToString(", ") },
        ).joinToString(" · ")
    }

    fun direction(net: Float) = when {
        abs(net) < 0.05f -> "centred"
        sign(net) > 0 -> "towards the right"
        else -> "towards the left"
    }
}
