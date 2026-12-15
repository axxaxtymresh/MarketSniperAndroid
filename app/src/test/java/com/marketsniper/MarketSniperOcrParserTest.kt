package com.marketsniper

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class MarketSniperOcrParserTest {
    @Test
    fun parsesDecimalAndConfusableDigits() {
        val result = MarketSniperOcrParser.parseLines(listOf("Цена 1O,25"))
        assertEquals(1, result.size)
        assertEquals(1_025L, result.first().cents)
    }

    @Test
    fun associatesLabelOnAdjacentLine() {
        val result = MarketSniperOcrParser.parseLines(listOf("Запрос на покупку", "125,50", "Продажа", "130.00"))
        assertEquals(MarketSniperOcrParser.Role.BUY_REQUEST, result[0].role)
        assertEquals(MarketSniperOcrParser.Role.SELL_LOT, result[1].role)
        assertEquals(12_550L, result[0].cents)
        assertEquals(13_000L, result[1].cents)
    }

    @Test
    fun leavesAmbiguousPricesUnclassified() {
        val result = MarketSniperOcrParser.parseLines(listOf("125.50"))
        assertTrue(result.all { it.role == MarketSniperOcrParser.Role.OTHER })
    }
}
