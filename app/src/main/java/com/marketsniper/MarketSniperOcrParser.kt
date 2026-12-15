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

    // Accept OCR spacing variants (regular, non-breaking and narrow spaces) in grouped prices.
    private val priceRegex = Regex(
        "(?<![A-Za-z0-9])([0-9OQDIl|]{1,7}(?:[\\\\s\\\\u00A0\\\\u202F][0-9OQDIl|]{3})*(?:[.,][0-9OQDIl|]{2}))(?![A-Za-z0-9])"
    )

    fun parseLines(lines: List<String>): List<PriceObservation> {
        val found = mutableListOf<PriceObservation>()
        for ((index, line) in lines.withIndex()) {
            val ownRole = classify(line)
            val nearby = (-2..2).filter { it != 0 }
                .mapNotNull { offset ->
                    val neighbourIndex = index + offset
                    if (neighbourIndex !in lines.indices) null
                    else classify(lines[neighbourIndex]).takeIf { it != Role.OTHER }?.let { offset to it }
                }
            val nearestDistance = nearby.minOfOrNull { kotlin.math.abs(it.first) }
            val nearestRoles = nearby.filter { kotlin.math.abs(it.first) == nearestDistance }.map { it.second }.distinct()
            val nearbyRole = nearestRoles.singleOrNull() ?: Role.OTHER
            val role = if (ownRole != Role.OTHER) ownRole else nearbyRole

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
        val buy = listOf("купить", "покуп", "заявк", "запрос", "buy order", "buy request", "buy")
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
        val compact = value.replace(Regex("[\\\\s\\\\u00A0\\\\u202F]"), "")
            .replace(',', '.')
        return try {
            BigDecimal(compact).setScale(2, RoundingMode.HALF_UP)
                .movePointRight(2).longValueExact().takeIf { it > 0L }
        } catch (_: Exception) {
            null
        }
    }
}
