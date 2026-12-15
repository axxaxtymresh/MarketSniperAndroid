package com.marketsniper

import java.math.BigDecimal
import java.math.RoundingMode

/**
 * MarketSniper price calculations.
 * All prices use integer hundredths of gold (1.23 gold = 123).
 *
 * This class only computes candidate prices and timeout state. It does not
 * place or cancel orders in Standoff 2.
 */
object MarketSniperEngine {
    private const val STEP_CENTS = 1L
    const val UNFILLED_BID_TIMEOUT_MS = 2_000L

    data class PendingBid(
        val priceCents: Long,
        val placedAtElapsedMs: Long
    ) {
        init {
            require(priceCents > 0L) { "Bid price must be positive" }
            require(placedAtElapsedMs >= 0L) { "Elapsed time cannot be negative" }
        }

        fun isExpired(nowElapsedMs: Long): Boolean =
            nowElapsedMs >= placedAtElapsedMs &&
                nowElapsedMs - placedAtElapsedMs >= UNFILLED_BID_TIMEOUT_MS
    }


    enum class OrderState { IDLE, CANDIDATE_READY, BID_PENDING, CANCEL_REQUIRED, FILLED, CANCELLED }

    data class OrderSnapshot(
        val state: OrderState,
        val bidPriceCents: Long? = null,
        val submittedAtElapsedMs: Long? = null
    )

    /**
     * Small deterministic order lifecycle. UI automation must call markSubmitted
     * only after it has positively confirmed that the game accepted the bid.
     */
    class OrderLifecycle {
        private var snapshot = OrderSnapshot(OrderState.IDLE)

        @Synchronized
        fun offerCandidate(priceCents: Long): OrderSnapshot {
            require(priceCents > 0L)
            if (snapshot.state == OrderState.BID_PENDING ||
                snapshot.state == OrderState.CANCEL_REQUIRED) return snapshot
            snapshot = OrderSnapshot(OrderState.CANDIDATE_READY, priceCents)
            return snapshot
        }

        @Synchronized
        fun markSubmitted(nowElapsedMs: Long): OrderSnapshot {
            require(nowElapsedMs >= 0L)
            if (snapshot.state != OrderState.CANDIDATE_READY) return snapshot
            snapshot = snapshot.copy(
                state = OrderState.BID_PENDING,
                submittedAtElapsedMs = nowElapsedMs
            )
            return snapshot
        }

        @Synchronized
        fun markFilled(): OrderSnapshot {
            if (snapshot.state == OrderState.BID_PENDING ||
                snapshot.state == OrderState.CANCEL_REQUIRED) {
                snapshot = snapshot.copy(state = OrderState.FILLED)
            }
            return snapshot
        }

        @Synchronized
        fun update(nowElapsedMs: Long): OrderSnapshot {
            val submittedAt = snapshot.submittedAtElapsedMs
            if (snapshot.state == OrderState.BID_PENDING &&
                submittedAt != null &&
                nowElapsedMs >= submittedAt &&
                nowElapsedMs - submittedAt >= UNFILLED_BID_TIMEOUT_MS) {
                snapshot = snapshot.copy(state = OrderState.CANCEL_REQUIRED)
            }
            return snapshot
        }

        @Synchronized
        fun markCancelled(): OrderSnapshot {
            if (snapshot.state == OrderState.CANCEL_REQUIRED) {
                snapshot = snapshot.copy(state = OrderState.CANCELLED)
            }
            return snapshot
        }

        @Synchronized
        fun reset(): OrderSnapshot {
            snapshot = OrderSnapshot(OrderState.IDLE)
            return snapshot
        }

        @Synchronized
        fun current(): OrderSnapshot = snapshot
    }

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
                .takeIf { it > 0L }
        } catch (_: NumberFormatException) {
            null
        } catch (_: ArithmeticException) {
            null
        }
    }

    fun formatPrice(cents: Long): String {
        require(cents >= 0L) { "Price cannot be negative" }
        return BigDecimal.valueOf(cents, 2).setScale(2).toPlainString()
    }

    /** Detect a rise larger than one minimum price step. */
    fun isPriceIncrease(previousCents: Long?, currentCents: Long): Boolean =
        previousCents != null &&
            previousCents > 0L &&
            currentCents > previousCents &&
            currentCents - previousCents > STEP_CENTS

    /**
     * Outbid the visible highest buy request by 0.01 gold, but never reach
     * or exceed the cheapest sell lot. minJumpCents is a strategy threshold
     * that must be configured from observed market behaviour.
     */
    fun calculateSnipingBidCents(
        previousBuyRequestCents: Long?,
        currentBuyRequestCents: Long,
        lowestSellLotCents: Long,
        minJumpCents: Long
    ): Long? {
        if (previousBuyRequestCents == null || previousBuyRequestCents <= 0L) return null
        if (currentBuyRequestCents <= previousBuyRequestCents) return null
        if (lowestSellLotCents <= 0L || minJumpCents <= 0L) return null

        val jump = currentBuyRequestCents - previousBuyRequestCents
        if (jump < minJumpCents) return null
        if (currentBuyRequestCents > Long.MAX_VALUE - STEP_CENTS) return null

        val candidate = currentBuyRequestCents + STEP_CENTS
        return candidate.takeIf { it < lowestSellLotCents }
    }

    /** Returns true at or after the two-second deadline. */
    fun shouldCancelUnfilledBid(elapsedMs: Long): Boolean =
        elapsedMs >= UNFILLED_BID_TIMEOUT_MS

    /** Legacy manual calculator retained for the existing UI. */
    fun calculateCounterPriceCents(
        currentRequestPriceCents: Long,
        inputPriceCents: Long
    ): Long? {
        if (currentRequestPriceCents <= 0L || inputPriceCents <= STEP_CENTS * 3L) return null
        val candidate = inputPriceCents - STEP_CENTS
        return if (currentRequestPriceCents < candidate) {
            if (currentRequestPriceCents > Long.MAX_VALUE - STEP_CENTS) null
            else currentRequestPriceCents + STEP_CENTS
        } else {
            candidate
        }
    }
}
