package com.marketsniper

import java.math.BigDecimal
import java.math.RoundingMode

/**
 * Price values are stored as integer hundredths of gold:
 * 1.23 gold = 123 cents. This avoids floating-point rounding.
 */
object MarketSniperEngine {
    private const val STEP_CENTS = 1L

    fun parsePriceCents(raw: String): Long? {
        val normalized = raw.trim()
            .replace(" ", "")
            .replace(',', '.')
            .replace(Regex("[^0-9.]"), "")
        if (normalized.isBlank()) return null

        return try {
            BigDecimal(normalized)
                .setScale(2, RoundingMode.HALF_UP)
                .movePointRight(2)
                .longValueExact()
        } catch (_: Exception) {
            null
        }
    }

    fun formatPrice(cents: Long): String =
        BigDecimal.valueOf(cents, 2).setScale(2).toPlainString()

    /**
     * Mirrors the PC script: trigger only when the observed price rises
     * by more than 0.01 gold compared with the previous OCR reading.
     */
    fun isPriceIncrease(previousCents: Long?, currentCents: Long): Boolean =
        previousCents != null && currentCents - previousCents > STEP_CENTS

    /**
     * Mirrors the original Python calculation exactly:
     * candidate = input price - 0.01
     * if current price < candidate, use current price + 0.01;
     * otherwise use candidate.
     */
    fun calculateCounterPriceCents(
        currentRequestPriceCents: Long,
        inputPriceCents: Long
    ): Long? {
        if (currentRequestPriceCents <= 0L || inputPriceCents <= 3L) return null

        val candidate = inputPriceCents - STEP_CENTS
        return if (currentRequestPriceCents < candidate) {
            currentRequestPriceCents + STEP_CENTS
        } else {
            candidate
        }
    }
}
