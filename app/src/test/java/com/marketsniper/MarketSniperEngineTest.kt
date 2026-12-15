package com.marketsniper

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MarketSniperEngineTest {

    @Test
    fun parsesPricesWithoutFloatingPointErrors() {
        assertEquals(125L, MarketSniperEngine.parsePriceCents("1.25"))
        assertEquals(125L, MarketSniperEngine.parsePriceCents("1,25"))
        assertNull(MarketSniperEngine.parsePriceCents(""))
        assertNull(MarketSniperEngine.parsePriceCents("0"))
        assertNull(MarketSniperEngine.parsePriceCents("1.2.3"))
    }

    @Test
    fun detectsOnlyActualUpwardMovement() {
        assertTrue(MarketSniperEngine.isPriceIncrease(100L, 102L))
        assertFalse(MarketSniperEngine.isPriceIncrease(100L, 101L))
        assertFalse(MarketSniperEngine.isPriceIncrease(100L, 99L))
        assertFalse(MarketSniperEngine.isPriceIncrease(null, 102L))
    }

    @Test
    fun bidsOneStepAboveRequestOnlyWhenBelowCheapestSellLot() {
        assertEquals(
            1_011L,
            MarketSniperEngine.calculateSnipingBidCents(1_000L, 1_010L, 1_100L, 10L)
        )
        assertNull(
            MarketSniperEngine.calculateSnipingBidCents(1_000L, 1_010L, 1_011L, 10L)
        )
        assertNull(
            MarketSniperEngine.calculateSnipingBidCents(1_000L, 1_010L, 1_100L, 11L)
        )
    }

    @Test
    fun twoSecondTimeoutIsExactAndDoesNotExpireEarly() {
        assertFalse(MarketSniperEngine.shouldCancelUnfilledBid(1_999L))
        assertTrue(MarketSniperEngine.shouldCancelUnfilledBid(2_000L))
        assertTrue(MarketSniperEngine.PendingBid(1_000L, 5_000L).isExpired(7_000L))
        assertFalse(MarketSniperEngine.PendingBid(1_000L, 5_000L).isExpired(6_999L))
        assertFalse(MarketSniperEngine.PendingBid(1_000L, 5_000L).isExpired(4_999L))
    }

    @Test
    fun formatsCentsExactly() {
        assertEquals("12.34", MarketSniperEngine.formatPrice(1_234L))
    }
}
