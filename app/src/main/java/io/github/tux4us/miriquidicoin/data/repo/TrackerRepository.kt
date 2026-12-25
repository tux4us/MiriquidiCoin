package io.github.tux4us.miriquidicoin.data.repo

import io.github.tux4us.miriquidicoin.core.bitcoin.ExtendedPublicKey
import io.github.tux4us.miriquidicoin.core.bitcoin.ScriptType
import io.github.tux4us.miriquidicoin.core.importer.CoinbaseCsvImporter
import io.github.tux4us.miriquidicoin.core.importer.ImportResult
import io.github.tux4us.miriquidicoin.core.net.Http
import io.github.tux4us.miriquidicoin.core.net.isNetworkProblem
import io.github.tux4us.miriquidicoin.core.sync.CoinbaseClient
import io.github.tux4us.miriquidicoin.core.sync.EsploraWalletSync
import io.github.tux4us.miriquidicoin.core.model.withTypeOverrides
import io.github.tux4us.miriquidicoin.data.db.UserOverrideEntity
import io.github.tux4us.miriquidicoin.core.importer.PocketCsvImporter
import io.github.tux4us.miriquidicoin.core.importer.TransferMatcher
import io.github.tux4us.miriquidicoin.core.importer.isActive
import io.github.tux4us.miriquidicoin.core.importer.isRejected
import io.github.tux4us.miriquidicoin.core.importer.WalletOfSatoshiCsvImporter
import io.github.tux4us.miriquidicoin.core.model.Account
import io.github.tux4us.miriquidicoin.core.model.AccountType
import io.github.tux4us.miriquidicoin.core.model.EventType
import io.github.tux4us.miriquidicoin.core.model.Network
import io.github.tux4us.miriquidicoin.core.model.TransferLink
import io.github.tux4us.miriquidicoin.core.model.TxEvent
import io.github.tux4us.miriquidicoin.core.price.InMemoryPriceProvider
import io.github.tux4us.miriquidicoin.core.price.PriceProvider
import io.github.tux4us.miriquidicoin.core.sync.PriceUpdate
import io.github.tux4us.miriquidicoin.core.sync.PriceUpdater
import io.github.tux4us.miriquidicoin.core.sample.SampleData
import io.github.tux4us.miriquidicoin.data.db.AccountEntity
import io.github.tux4us.miriquidicoin.data.db.PricePointEntity
import io.github.tux4us.miriquidicoin.data.db.RawRecordEntity
import io.github.tux4us.miriquidicoin.data.db.SettingEntity
import io.github.tux4us.miriquidicoin.data.db.TrackerDao
import io.github.tux4us.miriquidicoin.data.db.TransferLinkEntity
import io.github.tux4us.miriquidicoin.data.db.TxEventEntity
import java.math.BigDecimal
import java.time.Instant
import java.time.LocalDate

data class PortfolioData(
    val accounts: List<Account>,
    val events: List<TxEvent>,
    /** Links, die die Engine verwendet (bestätigt oder per Tx-Hash sicher). */
    val links: List<TransferLink>,
    /** Unbestätigte Vorschläge für die Prüfliste. */
    val suggestedLinks: List<TransferLink>,
    val prices: PriceProvider,
    /** Gespeicherte Tageskurse (für den Portfolio-Chart). */
    val priceMap: Map<LocalDate, BigDecimal>,
    val currentPriceEur: BigDecimal,
    val reform2027Enabled: Boolean,
    val containsSampleData: Boolean,
    val typeOverrides: Map<String, EventType>,
    val esploraUrl: String,
    val esploraFallbackUrl: String?,
    /** Vom Nutzer als geprüft markierte Hinweise: (Ereignis-ID, WarningCode-Name). */
    val acknowledged: Set<Pair<String, String>> = emptySet(),
)

data class ImportSummary(
    val imported: Int,
    val skipped: Int,
    val issues: List<String>,
    val newLinkSuggestions: Int,
    val info: String? = null,
    /** Automatisch verknüpfte Transfers (TxID gleich oder eindeutiger exakter Betrag). */
    val autoLinked: Int = 0,
)

/** Ergebnis der Transfer-Zuordnung. */
data class MatchSummary(val autoLinked: Int, val suggested: Int)

/** Brücke zwischen verschlüsselter Datenbank (Room) und der reinen Kotlin-Engine in :core. */
class TrackerRepository(private val dao: TrackerDao) {

    suspend fun seedSampleDataIfEmpty() {
        if (dao.accountCount() > 0) return
        dao.upsertAccounts(SampleData.accounts.map { it.toEntity() })
        dao.insertEvents(SampleData.events.map { it.toEntity() })
        dao.insertLinks(SampleData.links.map { TransferLinkEntity(it.outEventId, it.inEventId, it.confidence, it.confirmedByUser) })
        val start = LocalDate.of(2023, 1, 1)
        val end = LocalDate.of(2026, 12, 31)
        dao.upsertPrices(
            generateSequence(start) { it.plusMonths(1) }.takeWhile { !it.isAfter(end) }.mapNotNull { d ->
                SampleData.prices.eurPerBtc(d)?.let { PricePointEntity(d.toString(), it.toPlainString(), "BEISPIEL") }
            }.toList(),
        )
        dao.upsertSettings(listOf(SettingEntity(KEY_SAMPLE, "true")))
    }

    suspend fun load(): PortfolioData {
        val prices = dao.prices().associate { LocalDate.parse(it.date) to BigDecimal(it.eurPerBtc) }
        val allLinks = dao.links().map { TransferLink(it.outEventId, it.inEventId, it.confidence, it.confirmedByUser) }
        val active = allLinks.filter { it.isActive }
        val suggested = allLinks.filter { !it.isActive && !it.isRejected }
        return PortfolioData(
            accounts = dao.accounts().map { it.toModel() },
            events = dao.events().map { it.toModel() }.withTypeOverrides(typeOverrides()),
            links = active,
            suggestedLinks = suggested,
            prices = InMemoryPriceProvider(prices),
            priceMap = prices,
            currentPriceEur = prices.maxByOrNull { it.key }?.value ?: BigDecimal.ZERO,
            reform2027Enabled = dao.setting(KEY_REFORM) == "true",
            containsSampleData = dao.setting(KEY_SAMPLE) == "true",
            typeOverrides = typeOverrides(),
            acknowledged = acknowledged(),
            esploraUrl = esploraUrl(),
            esploraFallbackUrl = esploraFallbackUrl(),
        )
    }

    private suspend fun typeOverrides(): Map<String, EventType> =
        dao.overrides().filter { it.field == "type" }.sortedBy { it.createdAtMs }
            .associate { it.eventId to EventType.valueOf(it.newValue) }

    /** Als geprüft markierte Hinweise. Gespeichert als user_override mit field "ack:<CODE>" (synchronisiert, im Backup). */
    private suspend fun acknowledged(): Set<Pair<String, String>> =
        dao.overrides().filter { it.field.startsWith(ACK_PREFIX) }.map { it.eventId to it.field.removePrefix(ACK_PREFIX) }.toSet()

    /** Hinweis zu einem Ereignis als geprüft markieren bzw. zurücknehmen. */
    suspend fun setAcknowledged(eventId: String, code: String, acknowledged: Boolean) {
        val field = ACK_PREFIX + code
        dao.deleteOverrides(eventId, field)
        if (acknowledged) dao.insertOverrides(listOf(UserOverrideEntity("$eventId:$field", eventId, field, "true", "Nutzer: geprüft", System.currentTimeMillis())))
    }

    /** Umklassifizieren: Korrektur als eigene Schicht (user_override), Rohdaten bleiben unverändert. */
    suspend fun setTypeOverride(eventId: String, type: EventType?) {
        dao.deleteOverrides(eventId, "type")
        if (type != null) dao.insertOverrides(listOf(UserOverrideEntity("$eventId:type", eventId, "type", type.name, "Nutzer", System.currentTimeMillis())))
    }

    suspend fun esploraUrl(): String = dao.setting(KEY_ESPLORA) ?: EsploraWalletSync.DEFAULT_ESPLORA
    /** Ausweichserver (leer = aus). Bekommt die abgeleiteten Adressen nur, wenn der Hauptserver ausfällt. */
    suspend fun esploraFallbackUrl(): String? = dao.setting(KEY_ESPLORA_FALLBACK)?.takeIf { it.isNotBlank() }
    suspend fun setEsploraFallbackUrl(url: String?) = dao.upsertSettings(listOf(SettingEntity(KEY_ESPLORA_FALLBACK, url?.trim()?.trimEnd('/').orEmpty())))
    suspend fun setEsploraUrl(url: String) = dao.upsertSettings(listOf(SettingEntity(KEY_ESPLORA, url.trim().trimEnd('/'))))

    /** BitBox/xpub-Wallet über Esplora abgleichen (blockierend, im IO-Dispatcher aufrufen). */
    suspend fun syncWallet(accountId: String, http: Http, onProgress: (String) -> Unit): ImportSummary {
        val acc = dao.accounts().first { it.id == accountId }
        val xpub = acc.xpub ?: error("Kein xpub hinterlegt")
        val type = scriptTypeOf(acc.source)
        val cacheKey = KEY_ESPLORA_COUNTS_PREFIX + accountId
        val known = dao.setting(cacheKey)?.let { runCatching { countsJson.decodeFromString<Map<String, Int>>(it) }.getOrNull() }.orEmpty()
        val primary = esploraUrl()
        val fallback = esploraFallbackUrl()?.takeIf { it != primary }
        var via: String? = null
        val res = try {
            EsploraWalletSync(http, primary).sync(accountId, xpub, type, onProgress, known)
        } catch (e: java.io.IOException) {
            // Hauptserver nicht erreichbar oder drosselt: einmal über den eingetragenen Ausweichserver versuchen
            val switchable = e.isNetworkProblem() || generateSequence<Throwable>(e) { it.cause }
                .any { it is io.github.tux4us.miriquidicoin.core.net.HttpException && (it.code == 429 || it.code >= 500) }
            if (fallback == null || !switchable) throw e
            onProgress("${e.message?.substringBefore(':')} – versuche Ausweichserver")
            via = java.net.URI(fallback).host
            EsploraWalletSync(http, fallback).sync(accountId, xpub, type, onProgress, known)
        }
        val summary = store(acc.toModel(), ImportResult(res.events, res.issues.map { io.github.tux4us.miriquidicoin.core.importer.ImportIssue(0, it) }, res.rawRecords))
        // Erst nach erfolgreichem Speichern merken, welche Adressen schon vollständig geladen sind
        dao.upsertSettings(listOf(SettingEntity(cacheKey, countsJson.encodeToString(res.txCounts))))
        return summary.copy(info = listOfNotNull(
            "${res.usedAddresses} genutzte Adressen, ${res.fetchedAddresses} neu geladen, ${res.unconfirmedSkipped} unbestätigt übersprungen",
            via?.let { "über Ausweichserver $it" },
        ).joinToString(", "))
    }

    /** Tageskurse ab dem ersten Ereignis (spätestens 2023) bis heute, plus aktueller Kurs. Überschreibt Beispielkurse. */
    /**
     * Kurse aktualisieren (robust, siehe PriceUpdater): Tageskurse ab der ersten Lücke von Bitstamp,
     * aktueller Kurs von Bitstamp oder ersatzweise Kraken/Coinbase. Zeitpunkt und Quelle werden gespeichert.
     * Wirft nur, wenn gar nichts geladen werden konnte.
     */
    suspend fun syncPrices(http: Http): PriceUpdate {
        val first = dao.events().minOfOrNull { java.time.Instant.ofEpochMilli(it.timestampMs).atZone(java.time.ZoneOffset.UTC).toLocalDate() }
        val earliest = listOfNotNull(first, LocalDate.of(2023, 1, 1)).min()
        val today = LocalDate.now()
        val stored = dao.prices().filter { it.source != "BEISPIEL" }.map { LocalDate.parse(it.date) }.toSet()
        val upd = PriceUpdater(http).update(stored, earliest, today)
        val points = upd.dailyCloses.map { (d, p) -> PricePointEntity(d.toString(), p.toPlainString(), "bitstamp-close") }.toMutableList()
        upd.current?.let { points += PricePointEntity(today.toString(), it.toPlainString(), upd.currentSource ?: "ticker") }
        if (points.isNotEmpty()) dao.upsertPrices(points)
        if (upd.current != null) {
            dao.upsertSettings(listOf(
                SettingEntity(KEY_PRICE_UPDATED_MS, System.currentTimeMillis().toString()),
                SettingEntity(KEY_PRICE_SOURCE, upd.currentSource.orEmpty()),
            ))
        }
        if (!upd.anySuccess) throw java.io.IOException(upd.problems.firstOrNull() ?: "Kurse nicht abrufbar")
        return upd
    }

    /** Wann der aktuelle Kurs zuletzt erfolgreich geholt wurde (ms) und von wo. */
    suspend fun priceStatus(): Pair<Long, String?> =
        (dao.setting(KEY_PRICE_UPDATED_MS)?.toLongOrNull() ?: 0L) to dao.setting(KEY_PRICE_SOURCE)?.takeIf { it.isNotBlank() }

    suspend fun syncCoinbase(keyName: String, privateKeyPem: String, http: Http): ImportSummary {
        val acc = Account("coinbase", "Coinbase", AccountType.EXCHANGE, "coinbase-api")
        val res = CoinbaseClient(http, keyName, privateKeyPem).syncBtc(acc.id)
        // API-Daten sind maßgeblich: vorhandene Ereignisse werden aktualisiert (z. B. Auszahlungsbetrag ohne Gebühr ab 0.3.1)
        return store(acc, ImportResult(res.events, res.issues.map { io.github.tux4us.miriquidicoin.core.importer.ImportIssue(0, it) }, res.rawRecords), replaceExisting = true)
    }

    suspend fun importCoinbaseCsv(csv: String): ImportSummary =
        store(Account("coinbase", "Coinbase", AccountType.EXCHANGE, "coinbase-api"), CoinbaseCsvImporter("coinbase").import(csv))

    /** Quelle samt Transaktionen löschen. FIFO wird beim nächsten Laden ohnehin komplett neu berechnet. */
    suspend fun deleteAccount(accountId: String): Int =
        dao.deleteAccountCascade(accountId).also { dao.deleteSettingByKey(KEY_ESPLORA_COUNTS_PREFIX + accountId) }

    suspend fun setReform2027(enabled: Boolean) = dao.upsertSettings(listOf(SettingEntity(KEY_REFORM, enabled.toString())))

    suspend fun confirmLink(link: TransferLink) =
        dao.upsertLinks(listOf(TransferLinkEntity(link.outEventId, link.inEventId, link.confidence, true)))

    /** Alle offenen Vorschläge auf einmal bestätigen. @return Anzahl */
    suspend fun confirmAllSuggestions(): Int {
        val open = dao.links().filter { val l = it.toModel(); !l.isActive && !l.isRejected }
        dao.upsertLinks(open.map { it.copy(confirmedByUser = true) })
        return open.size
    }

    /** Vorschlag oder Verknüpfung ablehnen: das Paar wird nie wieder vorgeschlagen, beide Ereignisse sind wieder frei. */
    suspend fun rejectLink(link: TransferLink): MatchSummary {
        dao.upsertLinks(listOf(TransferLinkEntity(link.outEventId, link.inEventId, TransferMatcher.REJECTED, false)))
        return rematch()
    }

    /**
     * Transfer-Zuordnung über alle Konten neu berechnen. Offene Vorschläge und automatische Treffer werden verworfen und
     * neu ermittelt; bestätigte, TxID-sichere und abgelehnte Verknüpfungen bleiben. Typ-Korrekturen werden berücksichtigt.
     */
    suspend fun rematch(): MatchSummary {
        dao.deleteOpenLinks()
        val existing = dao.links().map { it.toModel() }
        val events = dao.events().map { it.toModel() }.withTypeOverrides(typeOverrides())
        val found = TransferMatcher().suggest(events, existing)
        dao.insertLinks(found.map { TransferLinkEntity(it.outEventId, it.inEventId, it.confidence, it.confirmedByUser) })
        return MatchSummary(autoLinked = found.count { it.isActive }, suggested = found.count { !it.isActive })
    }

    /** Mehrere Ereignisse auf einmal umklassifizieren (Sammel-Einstufung in der Prüfliste). */
    suspend fun setTypeOverrides(eventIds: Collection<String>, type: EventType?) {
        val now = System.currentTimeMillis()
        for (id in eventIds) dao.deleteOverrides(id, "type")
        if (type != null) dao.insertOverrides(eventIds.map { UserOverrideEntity("$it:type", it, "type", type.name, "Nutzer (Sammel-Einstufung)", now) })
    }

    /**
     * Legt eine watch-only Wallet per xpub/ypub/zpub an (BitBoxApp: Konto → Kontoinformationen → erweiterter öffentlicher Schlüssel).
     * Danach "Synchronisieren" im Quellen-Screen.
     */
    suspend fun addXpubWallet(label: String, xpub: String, scriptType: ScriptType?): Account {
        val key = xpub.trim()
        val parsed = runCatching { ExtendedPublicKey.parse(key) }.getOrElse { throw IllegalArgumentException("Ungültiger Schlüssel: ${it.message}") }
        val type = scriptType ?: parsed.defaultScriptType
        val id = "xpub-" + java.security.MessageDigest.getInstance("SHA-256").digest(key.toByteArray())
            .take(4).joinToString("") { "%02x".format(it) }
        val account = Account(id, label.trim().ifBlank { "BitBox" }, AccountType.WALLET, "xpub:${type.name}", key)
        dao.upsertAccounts(listOf(account.toEntity()))
        return account
    }

    suspend fun importWalletOfSatoshi(csv: String): ImportSummary =
        importInto(Account("wos", "Wallet of Satoshi", AccountType.WALLET, "wos-csv"), WalletOfSatoshiCsvImporter("wos").import(csv))

    /**
     * Pocket-Export (vollständige Historie). Vorhandene Pocket-Ereignisse werden aktualisiert. Auszahlungen, die der
     * frühere Platzhalter-Import je Kauf erzeugt hat, werden entfernt, wenn die Datei echte Auszahlungszeilen enthält.
     */
    suspend fun importPocket(csv: String): ImportSummary {
        val result = PocketCsvImporter("pocket").import(csv)
        val hasRealOuts = result.events.any { it.type == EventType.TRANSFER_OUT && it.note == "Auszahlung von Pocket" }
        val stale = dao.events().filter { e ->
            e.accountId == "pocket" && (
                // IDs bis 0.3.1 ("pocket:<ref>:buy|out") ohne Zeitpunkt: bei Sparplänen fielen alle Käufe auf eine ID zusammen
                e.id.split(':').size == 3 ||
                    // je Kauf erzeugte Auszahlungen, wenn die Datei echte Auszahlungszeilen hat
                    (hasRealOuts && e.type == EventType.TRANSFER_OUT.name && e.note in SYNTHETIC_POCKET_OUT_NOTES)
                )
        }.map { it.id }
        if (stale.isNotEmpty()) { dao.deleteLinksOfEvents(stale); dao.deleteEventsByIds(stale); dao.deleteRawByIds(stale) }
        // Mehrere Dateien (z. B. je Jahr) nacheinander importieren ist möglich: vorhandene Zeilen anderer Dateien bleiben
        return store(Account("pocket", "Pocket", AccountType.EXCHANGE, "pocket-csv"), result, replaceExisting = true)
    }

    private suspend fun importInto(account: Account, result: ImportResult): ImportSummary = store(account, result)

    private suspend fun store(account: Account, result: ImportResult, replaceExisting: Boolean = false): ImportSummary {
        if (dao.accounts().none { it.id == account.id }) dao.upsertAccounts(listOf(account.toEntity()))
        val entities = result.events.map { it.toEntity() }
        val inserted = if (replaceExisting) {
            val known = dao.events().map { it.id }.toSet()
            dao.upsertEvents(entities)
            entities.count { it.id !in known }
        } else {
            dao.insertEvents(entities).count { it != -1L }
        }
        val now = System.currentTimeMillis()
        dao.insertRaw(result.rawRecords.map { (id, line) -> RawRecordEntity(id, account.id, account.source, line, now) })
        // Transfer-Zuordnung über alle Konten neu berechnen
        val m = rematch()
        return ImportSummary(inserted, result.events.size - inserted, result.issues.map { "Zeile ${it.line}: ${it.message}" }, m.suggested, autoLinked = m.autoLinked)
    }

    private fun TransferLinkEntity.toModel() = TransferLink(outEventId, inEventId, confidence, confirmedByUser)

    companion object {
        private val SYNTHETIC_POCKET_OUT_NOTES = setOf("Auszahlung an BitBox", "Auszahlung an eigene Wallet")
        const val ACK_PREFIX = "ack:"
        const val KEY_REFORM = "reform2027"
        const val KEY_PRICE_UPDATED_MS = "priceUpdatedMs"
        const val KEY_PRICE_SOURCE = "priceSource"
        const val KEY_SAMPLE = "containsSampleData"
        const val KEY_ESPLORA = "esploraUrl"
        const val KEY_ESPLORA_FALLBACK = "esploraFallbackUrl"
        /** Gerätelokaler Cache (Adresse → Tx-Anzahl) je xpub-Konto; wird nicht synchronisiert. */
        const val KEY_ESPLORA_COUNTS_PREFIX = "esploraCounts:"
        private val countsJson = kotlinx.serialization.json.Json { ignoreUnknownKeys = true }

        fun scriptTypeOf(source: String): ScriptType? =
            source.removePrefix("xpub:").let { s -> ScriptType.entries.firstOrNull { it.name == s } }
    }
}

/** Prüft Format und Prüfsumme (Base58Check) eines xpub/ypub/zpub. */
fun isPlausibleXpub(s: String) = ExtendedPublicKey.isValid(s)

fun Account.toEntity() = AccountEntity(id, label, type.name, source, xpub)
fun AccountEntity.toModel() = Account(id, label, AccountType.valueOf(type), source, xpub)

fun TxEvent.toEntity() = TxEventEntity(
    id = id, accountId = accountId, timestampMs = timestamp.toEpochMilli(), type = type.name, amountSats = amountSats,
    eurValue = eurValue?.toPlainString(), feeSats = feeSats, feeEur = feeEur.toPlainString(), network = network.name,
    txHash = txHash, externalId = externalId ?: id, note = note,
)

fun TxEventEntity.toModel() = TxEvent(
    id = id, accountId = accountId, timestamp = Instant.ofEpochMilli(timestampMs), type = EventType.valueOf(type),
    amountSats = amountSats, eurValue = eurValue?.let(::BigDecimal), feeSats = feeSats, feeEur = BigDecimal(feeEur),
    network = Network.valueOf(network), txHash = txHash, externalId = externalId, note = note,
)
