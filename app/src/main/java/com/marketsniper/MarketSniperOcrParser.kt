package com.marketsniper

import java.math.BigDecimal
import java.math.RoundingMode
import kotlin.math.abs
import kotlin.math.max

/**
 * Parses marketplace prices. Positioned OCR lines are preferred so labels in
 * the buy and sell columns are not mixed merely because they are adjacent in
 * ML Kit's reading order.
 */
object MarketSniperOcrParser {
    enum class Role { BUY_REQUEST, SELL_LOT, OTHER }

    data class PriceObservation(
        val raw: String,
        val cents: Long,
        val role: Role,
        val sourceLine: String
    )

    data class PositionedLine(
        val text: String,
        val left: Int,
        val top: Int,
        val right: Int,
        val bottom: Int
    ) {
        val centerX: Int get() = (left + right) / 2
        val height: Int get() = (bottom - top).coerceAtLeast(1)
    }

    private val priceRegex = Regex(
        "(?<![A-Za-z0-9])([0-9OQDIl|]{1,7}(?:[\\s\\u00A0\\u202F][0-9OQDIl|]{3})*(?:[.,][0-9OQDIl|]{2}))(?![A-Za-z0-9])"
    )

    fun parseLines(lines: List<String>): List<PriceObservation> =
        parse(lines) { index ->
            val own = classify(lines[index])
            if (own != Role.OTHER) return@parse own
            val nearby = (-2..2).filter { it != 0 }.mapNotNull { offset ->
                val at = index + offset
                if (at !in lines.indices) null
                else classify(lines[at]).takeIf { it != Role.OTHER }?.let { (abs(offset) * 2 + if (offset > 0) 1 else 0) to it }
            }
            nearestUnambiguousRole(nearby)
        }

    fun parsePositionedLines(lines: List<PositionedLine>): List<PriceObservation> =
        parse(lines.map { it.text }) { index ->
            val own = classify(lines[index].text)
            if (own != Role.OTHER) return@parse own
            val priceLine = lines[index]
            val candidates = lines.indices.mapNotNull { otherIndex ->
                if (otherIndex == index) return@mapNotNull null
                val label = lines[otherIndex]
                val role = classify(label.text)
                if (role == Role.OTHER) return@mapNotNull null

                val verticalGap = when {
                    label.bottom < priceLine.top -> priceLine.top - label.bottom
                    priceLine.bottom < label.top -> label.top - priceLine.bottom
                    else -> 0
                }
                val horizontalDistance = abs(label.centerX - priceLine.centerX)
                val maxVerticalGap = max(priceLine.height, label.height) * 3
                val maxHorizontalGap = max(100, (priceLine.right - priceLine.left + label.right - label.left))
                if (verticalGap > maxVerticalGap || horizontalDistance > maxHorizontalGap) null
                else (verticalGap * 2 + horizontalDistance) to role
            }
            nearestUnambiguousRole(candidates)
        }

    private fun nearestUnambiguousRole(candidates: List<Pair<Int, Role>>): Role {
        if (candidates.isEmpty()) return Role.OTHER
        val nearest = candidates.minOf { it.first }
        val roles = candidates.filter { it.first == nearest }.map { it.second }.distinct()
        return roles.singleOrNull() ?: Role.OTHER
    }

    private inline fun parse(lines: List<String>, roleFor: (Int) -> Role): List<PriceObservation> {
        val found = mutableListOf<PriceObservation>()
        for ((index, line) in lines.withIndex()) {
            val role = roleFor(index)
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
        val compact = value.replace(Regex("[\\s\\u00A0\\u202F]"), "").replace(',', '.')
        return try {
            BigDecimal(compact).setScale(2, RoundingMode.HALF_UP)
                .movePointRight(2).longValueExact().takeIf { it > 0L }
        } catch (_: Exception) {
            null
        }
    }
}
