package io.github.tux4us.miriquidicoin.core.report

import io.github.tux4us.miriquidicoin.core.engine.EngineResult
import io.github.tux4us.miriquidicoin.core.engine.Lot
import io.github.tux4us.miriquidicoin.core.model.Account
import io.github.tux4us.miriquidicoin.core.model.SATS_PER_BTC
import java.math.BigDecimal
import java.math.RoundingMode
import java.time.LocalDate

data class AccountHolding(
    val account: Account,
    val sats: Long,
    val costEur: BigDecimal,
    val valueEur: BigDecimal,
) {
    val unrealizedEur: BigDecimal get() = valueEur - costEur
}

data class PortfolioSummary(
    val holdings: List<AccountHolding>,
    val priceEur: BigDecimal,
    val totalSats: Long,
    val totalCostEur: BigDecimal,
    val totalValueEur: BigDecimal,
    /** Bestand, der heute schon steuerfrei veräußert werden könnte (§ 23, > 1 Jahr). */
    val taxFreeSats: Long,
    /** Lots, die in den nächsten 90 Tagen steuerfrei werden. */
    val soonTaxFree: List<Lot>,
) {
    val unrealizedEur: BigDecimal get() = totalValueEur - totalCostEur

    companion object {
        fun of(accounts: List<Account>, result: EngineResult, priceEur: BigDecimal, today: LocalDate): PortfolioSummary {
            fun value(sats: Long) = priceEur.multiply(BigDecimal(sats)).divide(BigDecimal(SATS_PER_BTC), 2, RoundingMode.HALF_EVEN)
            val holdings = accounts.map { acc ->
                val lots = result.lotsOf(acc.id)
                val sats = lots.sumOf { it.remainingSats }
                AccountHolding(acc, sats, lots.sumOf { it.costEur }, value(sats))
            }
            val lots = result.openLots
            return PortfolioSummary(
                holdings = holdings,
                priceEur = priceEur,
                totalSats = holdings.sumOf { it.sats },
                totalCostEur = holdings.sumOf { it.costEur },
                totalValueEur = holdings.sumOf { it.valueEur },
                taxFreeSats = lots.filter { !today.isBefore(it.taxFreeFrom) }.sumOf { it.remainingSats },
                soonTaxFree = lots.filter { today.isBefore(it.taxFreeFrom) && !today.plusDays(90).isBefore(it.taxFreeFrom) }.sortedBy { it.taxFreeFrom },
            )
        }
    }
}
