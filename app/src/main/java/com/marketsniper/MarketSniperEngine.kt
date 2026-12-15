
package com.marketsniper

data class MarketRequest(
    val id: String,
    val itemName: String,
    val price: Long,
    val observedAtMillis: Long
)

data class SniperDecision(
    val request: MarketRequest,
    val suggestedPrice: Long?,
    val reason: String,
    val isNewRequest: Boolean
)

class MarketSniperEngine(
    private val priceStep: Long = 1L,
    private val maxAgeMillis: Long = 30_000L
) {
    private val seen = mutableSetOf<String>()

    fun evaluate(
        request: MarketRequest,
        lowestListingPrice: Long,
        now: Long
    ): SniperDecision {
        if (request.id.isBlank() || request.itemName.isBlank()) {
            return SniperDecision(request, null, "Некорректная заявка", false)
        }

        if (!seen.add(request.id)) {
            return SniperDecision(request, null, "Уже обработана", false)
        }

        if (request.price <= 0 || lowestListingPrice <= 0) {
            return SniperDecision(request, null, "Некорректная цена", true)
        }

        if (now < request.observedAtMillis ||
            now - request.observedAtMillis > maxAgeMillis
        ) {
            return SniperDecision(request, null, "Заявка устарела", true)
        }

        val limit = lowestListingPrice - 1

        if (request.price >= limit) {
            return SniperDecision(
                request, null, "Нет безопасного диапазона", true
            )
        }

        val nextPrice = request.price + priceStep

        if (nextPrice <= request.price || nextPrice > limit) {
            return SniperDecision(
                request, null, "Достигнут ценовой предел", true
            )
        }

        return SniperDecision(
            request,
            nextPrice,
            "Новая заявка обнаружена",
            true
        )
    }

    fun reset() {
        seen.clear()
    }
}
