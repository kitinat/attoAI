package com.attoai.app.core

import java.util.Locale

/**
 * Tyre-pressure presentation in psi.
 *
 * The car reports tyre pressure in **kPa** (267 = 2.67 bar = 38.7 psi); the bridge/app keeps every
 * threshold and rule in bar, and only the display layer converts, so psi and bar cannot drift apart.
 */
object TyreUnits {

    /** 1 bar = 14.5037738 psi (exact enough for a 2-decimal readout). */
    const val BAR_TO_PSI: Double = 14.5037738

    /** 1 psi = 6.894757 kPa — the unit the car's own sensors report. */
    const val KPA_PER_PSI: Double = 6.894757

    const val KPA_PER_BAR: Double = 100.0

    /** Low-tyre rule threshold, still evaluated in bar (2.35 bar ≈ 34.1 psi). */
    const val LOW_THRESHOLD_BAR: Double = 2.35

    fun barToPsi(bar: Double): Double = bar * BAR_TO_PSI

    /**
     * 267 kPa -> 38.7 psi. The car sends pressure in kPa, so this is the conversion the dashboards
     * actually run; [barToPsi] stays for anything that still speaks bar internally.
     */
    fun kpaToPsi(kpa: Double): Double = kpa / KPA_PER_PSI

    fun kpaToBar(kpa: Double): Double = kpa / KPA_PER_BAR

    /** psi of the low-pressure threshold, for labels that show the limit. */
    val lowThresholdPsi: Double get() = barToPsi(LOW_THRESHOLD_BAR)

    /** One decimal is the resolution of a consumer tyre gauge; "—" when the value is unknown. */
    fun formatPsi(bar: Double?): String =
        bar?.let { String.format(Locale.US, "%.1f", barToPsi(it)) } ?: "—"

    /** kPa reading straight from the car, formatted as psi ("38.7"). */
    fun formatKpaAsPsi(kpa: Double?): String =
        kpa?.let { String.format(Locale.US, "%.1f", kpaToPsi(it)) } ?: "—"

    /** Value plus unit, e.g. "35.5 psi". */
    fun formatPsiWithUnit(bar: Double?): String =
        bar?.let { "${formatPsi(it)} psi" } ?: "—"
}
