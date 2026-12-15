package com.marketsniper

import java.math.BigDecimal
import java.math.RoundingMode

/**
 * Prices are stored as integer hundredths of gold:
 * 1.23 gold = 123 cents. This avoids floating-point rounding.
 */
object MarketSniperEngine {
    private const val STEP_CENTS = 1L

    /** Time to wait for a successful catch before cancelling an unfilled bid. */
    const val UNFILLED_BID_TIMEOUT_MS = 2_000L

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
     * Trigger when the observed buy request rises by more than one
     * minimum price step since the previous OCR sample.
     */
    fun isPriceIncrease(previousCents: Long?, currentCents: Long): Boolean =
        previousCents != null && currentCents - previousCents > STEP_CENTS

    /**
     * Calculate a counter-bid after a sharp increase in the buy request.
     * The bid is one price step above the current buy request, and must
     * remain strictly below the cheapest visible sell lot.
     *
     * Returns null if there was no qualifying jump or no profitable price
     * gap. This method only calculates a candidate; it does not submit it.
     */
    fun calculateSnipingBidCents(
        previousBuyRequestCents: Long?,
        currentBuyRequestCents: Long,
        lowestSellLotCents: Long,
        minJumpCents: Long
    ): Long? {
        if (previousBuyRequestCents == null) return null
        if (currentBuyRequestCents <= 0L || lowestSellLotCents <= 0L) return null
        if (minJumpCents < STEP_CENTS) return null

        val jump = currentBuyRequestCents - previousBuyRequestCents
        if (jump < minJumpCents) return null

        val candidateBid = currentBuyRequestCents + STEP_CENTS
        return candidateBid.takeIf { it < lowestSellLotCents }
    }

    /** True when an unfilled bid has reached the two-second cancellation deadline. */
    fun shouldCancelUnfilledBid(elapsedMs: Long): Boolean =
        elapsedMs >= UNFILLED_BID_TIMEOUT_MS

    /**
     * Legacy helper retained for compatibility with the earlier prototype.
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
