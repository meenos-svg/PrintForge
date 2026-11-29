package com.example.slicer

import kotlin.math.abs
import kotlin.math.roundToLong

/**
 * Streams G-code for a Klipper-based Flashforge Adventurer 5M: absolute XYZ (G90), relative
 * extrusion (M83), retraction on travels, and running totals for time / filament estimates.
 */
internal class GcodeWriter(
    private val retractLengthMm: Float,
    private val retractSpeedMmS: Float,
    private val travelSpeedMmS: Float = 200f,
    private val zSpeedMmS: Float = 15f,
    private val retractMinTravelMm: Float = 1.5f
) {
    private val sb = StringBuilder(1 shl 20)
    var lineCount = 0
        private set
    var x = 0f
        private set
    var y = 0f
        private set
    var z = 0f
        private set
    private var retracted = false

    /** Total filament pushed (mm), excluding retract/unretract pairs. */
    var filamentMm = 0.0
        private set
    var printSeconds = 0.0
        private set

    fun raw(line: String) {
        sb.append(line).append('\n')
        lineCount++
    }

    fun comment(text: String) = raw("; $text")

    fun addSeconds(s: Double) {
        printSeconds += s
    }

    fun setPosition(px: Float, py: Float, pz: Float) {
        x = px; y = py; z = pz
    }

    fun retract() {
        if (retracted || retractLengthMm <= 0f) return
        sb.append("G1 E-"); num(retractLengthMm); sb.append(" F"); sb.append((retractSpeedMmS * 60).toInt()); sb.append('\n')
        lineCount++
        printSeconds += retractLengthMm / retractSpeedMmS
        retracted = true
    }

    private fun unretract() {
        if (!retracted) return
        sb.append("G1 E"); num(retractLengthMm); sb.append(" F"); sb.append((retractSpeedMmS * 60).toInt()); sb.append('\n')
        lineCount++
        printSeconds += retractLengthMm / retractSpeedMmS
        retracted = false
    }

    fun moveZ(nz: Float) {
        if (abs(nz - z) < 1e-4f) return
        sb.append("G1 Z"); num(nz); sb.append(" F"); sb.append((zSpeedMmS * 60).toInt()); sb.append('\n')
        lineCount++
        printSeconds += abs(nz - z) / zSpeedMmS
        z = nz
    }

    fun travel(tx: Float, ty: Float) {
        val d = dist(x, y, tx, ty)
        if (d < 0.01f) return
        if (d > retractMinTravelMm) retract()
        sb.append("G0 X"); num(tx); sb.append(" Y"); num(ty); sb.append(" F"); sb.append((travelSpeedMmS * 60).toInt()); sb.append('\n')
        lineCount++
        printSeconds += d / travelSpeedMmS
        x = tx; y = ty
    }

    fun extrude(tx: Float, ty: Float, ePerMm: Float, speedMmS: Float) {
        val d = dist(x, y, tx, ty)
        if (d < 0.01f) return
        unretract()
        val e = d * ePerMm
        sb.append("G1 X"); num(tx); sb.append(" Y"); num(ty); sb.append(" E"); num(e, 5)
        sb.append(" F"); sb.append((speedMmS * 60).toInt()); sb.append('\n')
        lineCount++
        filamentMm += e
        printSeconds += d / speedMmS
        x = tx; y = ty
    }

    /** Appends a decimal without String.format (which is slow on large files). */
    private fun num(v: Float, decimals: Int = 3) {
        val scale = if (decimals == 5) 100_000L else 1_000L
        var n = (v.toDouble() * scale).roundToLong()
        if (n < 0) { sb.append('-'); n = -n }
        val ip = n / scale
        var fp = n % scale
        sb.append(ip)
        if (fp == 0L) return
        sb.append('.')
        var digits = decimals
        var div = scale / 10
        // Write fractional digits, then trim trailing zeros.
        val start = sb.length
        while (digits > 0) {
            sb.append(('0' + (fp / div).toInt()))
            fp %= div
            div /= 10
            digits--
        }
        var end = sb.length
        while (end > start && sb[end - 1] == '0') end--
        sb.setLength(end)
    }

    override fun toString(): String = sb.toString()
}
