package com.marketsniper

import java.math.BigDecimal
import java.math.RoundingMode

/**
 * Parses visible marketplace price lines. A role is assigned only when the
 * same OCR line contains an explicit buy/sell label; ambiguous prices remain OTHER.
 */
object MarketSniperOcrParser {
    enum class Role { BUY_REQUEST, SELL_LOT, OTHER }

    data class PriceObservation(
        val raw: String,
        val cents: Long,
        val role: Role,
        val sourceLine: String
    )

    private val priceRegex = Regex(
        "(?<![A-Za-z0-9])([0-9OQDIl|]{1,7}(?:[  ][0-9OQDIl|]{3})*(?:[.,][0-9OQDIl|]{2}))(?![A-Za-z0-9])"
    )

    fun parseLines(lines: List<String>): List<PriceObservation> {
        val found = mutableListOf<PriceObservation>()
        for ((index, line) in lines.withIndex()) {
            val ownRole = classify(line)
            val beforeRole = if (index > 0) classify(lines[index - 1]) else Role.OTHER
            val afterRole = if (index < lines.lastIndex) classify(lines[index + 1]) else Role.OTHER
            val neighbourRole = when {
                beforeRole != Role.OTHER && afterRole == Role.OTHER -> beforeRole
                afterRole != Role.OTHER && beforeRole == Role.OTHER -> afterRole
                else -> Role.OTHER
            }
            val role = if (ownRole == Role.OTHER) neighbourRole else ownRole
            val normalizedLine = normalizeConfusableDigits(line)
            for (match in priceRegex.findAll(normalizedLine)) {
                val raw = match.groupValues[1]
                val cents = parseCents(raw) ?: continue
                found += PriceObservation(raw, cents, role, line)
            }
        }
        return found.distinctBy { Triple(it.cents, it.role, it.sourceLine) }
    }

    private fun classify(line: String): Role {
        val value = line.lowercase()
        val buy = listOf("купить", "покуп", "запрос", "buy order", "buy request", "buy")
            .any { value.contains(it) }
        val sell = listOf("продать", "продаж", "предлож", "sell order", "sell lot", "sell")
            .any { value.contains(it) }
        return when {
            buy && !sell -> Role.BUY_REQUEST
            sell && !buy -> Role.SELL_LOT
            else -> Role.OTHER
        }
    }

    private fun normalizeConfusableDigits(value: String): String =
        value.replace('O', '0').replace('o', '0')
            .replace('Q', '0').replace('D', '0')
            .replace('I', '1').replace('l', '1').replace('|', '1')

    private fun parseCents(value: String): Long? {
        val compact = value.replace(" ", "").replace(" ", "")
            .replace(',', '.')
        return try {
            BigDecimal(compact).setScale(2, RoundingMode.HALF_UP)
                .movePointRight(2).longValueExact().takeIf { it > 0L }
        } catch (_: Exception) {
            null
        }
    }
}
