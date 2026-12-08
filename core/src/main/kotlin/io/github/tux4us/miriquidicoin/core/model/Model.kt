package io.github.tux4us.miriquidicoin.core.model

import java.math.BigDecimal
import java.time.Instant

/** 1 BTC = 100 000 000 Satoshi. Im MVP (nur Bitcoin) rechnen wir intern in Satoshi (Long), nie mit Double. */
const val SATS_PER_BTC: Long = 100_000_000L

enum class AccountType { WALLET, EXCHANGE, MANUAL }

/** Netzwerk eines Legs. Asset ist in beiden Fällen BTC. */
enum class Network { ONCHAIN, LIGHTNING, INTERNAL }

/** Ein Konto: Wallet (z. B. BitBox per zpub), Exchange (Coinbase, Pocket) oder manuell. */
data class Account(
    val id: String,
    val label: String,
    val type: AccountType,
    val source: String,
    /** z. B. zpub. Wird nur lokal verwendet, nie an Dritte übertragen (außer abgeleitete Adressen an die Esplora-API). */
    val xpub: String? = null,
)

/**
 * Normalisiertes, steuerlich relevantes Ereignis (Tabelle tx_event + tx_leg, für BTC-only zusammengefasst).
 *
 * @param amountSats Bewegte Menge ohne Gebühr, immer positiv. Richtung ergibt sich aus [type].
 * @param eurValue   Tatsächlicher EUR-Gegenwert (Kaufpreis/Verkaufserlös), falls die Quelle ihn liefert.
 *                   Fehlt er (z. B. Wallet of Satoshi), bewertet die Engine mit dem Tageskurs.
 * @param feeSats    Gebühr in BTC, wird zusätzlich zu [amountSats] vom Konto abgebucht.
 * @param feeEur     Gebühr in EUR (z. B. Kaufgebühr bei Pocket). Bei Käufen Anschaffungsnebenkosten,
 *                   bei Verkäufen Werbungskosten.
 */
data class TxEvent(
    val id: String,
    val accountId: String,
    val timestamp: Instant,
    val type: EventType,
    val amountSats: Long,
    val eurValue: BigDecimal? = null,
    val feeSats: Long = 0,
    val feeEur: BigDecimal = BigDecimal.ZERO,
    val network: Network = Network.ONCHAIN,
    val txHash: String? = null,
    val externalId: String? = null,
    val note: String? = null,
) {
    init {
        require(amountSats >= 0) { "amountSats muss >= 0 sein" }
        require(feeSats >= 0) { "feeSats muss >= 0 sein" }
    }
}

enum class EventType(val isInflow: Boolean) {
    /** Kauf gegen EUR. */
    BUY(true),
    /** Verkauf gegen EUR. */
    SELL(false),
    /** Eingang aus eigenem Konto (mit TransferLink steuerneutral). */
    TRANSFER_IN(true),
    /** Ausgang an eigenes Konto (mit TransferLink steuerneutral). */
    TRANSFER_OUT(false),
    /** Zahlung mit BTC/Lightning für Waren oder Leistungen: Veräußerung (Tausch). */
    PAYMENT_OUT(false),
    /** Eingang unbekannter Herkunft (Prüfliste). Wird bis zur Klärung als Anschaffung zum Marktwert behandelt. */
    UNKNOWN_IN(true),
    /** Einkünfte nach § 22 Nr. 3 EStG (z. B. Zahlung für eine Leistung, Rewards). */
    INCOME(true),
    /** Schenkung erhalten. Annahme: Anschaffung zum Marktwert, bis Daten des Schenkers erfasst sind. */
    GIFT_IN(true),
    /** Schenkung gemacht: Abgang ohne Veräußerung. */
    GIFT_OUT(false),
    /** Reine Gebühr in BTC ohne Hauptbewegung. */
    FEE(false),
}

/** Bestätigte oder vorgeschlagene Verknüpfung zweier Ereignisse als Transfer zwischen eigenen Konten. */
data class TransferLink(
    val outEventId: String,
    val inEventId: String,
    val confidence: Double = 1.0,
    val confirmedByUser: Boolean = false,
)

/** Zulässige Umklassifizierungen (user_override): Richtung bleibt gleich. */
fun EventType.reclassifyOptions(): List<EventType> =
    if (isInflow) listOf(EventType.TRANSFER_IN, EventType.UNKNOWN_IN, EventType.INCOME, EventType.GIFT_IN, EventType.BUY)
    else listOf(EventType.TRANSFER_OUT, EventType.PAYMENT_OUT, EventType.SELL, EventType.GIFT_OUT, EventType.FEE)

/** Wendet Typ-Korrekturen des Nutzers an. Rohdaten bleiben unverändert. */
fun List<TxEvent>.withTypeOverrides(overrides: Map<String, EventType>): List<TxEvent> =
    map { e -> overrides[e.id]?.takeIf { it.isInflow == e.type.isInflow }?.let { e.copy(type = it) } ?: e }
