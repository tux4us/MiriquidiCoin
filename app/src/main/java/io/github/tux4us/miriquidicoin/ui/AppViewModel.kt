package io.github.tux4us.miriquidicoin.ui

import android.app.Application
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import io.github.tux4us.miriquidicoin.MiriquidiApp
import io.github.tux4us.miriquidicoin.core.engine.EngineResult
import io.github.tux4us.miriquidicoin.core.engine.FifoEngine
import io.github.tux4us.miriquidicoin.core.model.Account
import io.github.tux4us.miriquidicoin.core.model.TransferLink
import io.github.tux4us.miriquidicoin.core.model.TxEvent
import io.github.tux4us.miriquidicoin.core.model.EventType
import io.github.tux4us.miriquidicoin.core.bitcoin.ScriptType
import io.github.tux4us.miriquidicoin.core.price.berlinDate
import io.github.tux4us.miriquidicoin.core.report.PortfolioHistories
import io.github.tux4us.miriquidicoin.core.sync.BitstampPriceSource
import io.github.tux4us.miriquidicoin.core.report.PortfolioSummary
import io.github.tux4us.miriquidicoin.core.report.TaxReportBuilder
import io.github.tux4us.miriquidicoin.core.report.TaxYearReport
import io.github.tux4us.miriquidicoin.core.tax.TaxRuleSetResolver
import io.github.tux4us.miriquidicoin.data.backup.ImportMode
import io.github.tux4us.miriquidicoin.data.profile.Profile
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.math.BigDecimal
import java.time.LocalDate

data class LoadedState(
    val profile: Profile,
    val profiles: List<Profile>,
    val accounts: List<Account>,
    val events: List<TxEvent>,
    val links: List<TransferLink>,
    val suggestedLinks: List<TransferLink>,
    val result: EngineResult,
    val portfolio: PortfolioSummary,
    /** Tageswerte für den Portfolio-Chart auf der Startseite, gesamt und je Konto. */
    val history: PortfolioHistories,
    val years: List<Int>,
    val reports: Map<Int, TaxYearReport>,
    val reform2027: Boolean,
    val containsSampleData: Boolean,
    val priceEur: BigDecimal,
    val typeOverrides: Map<String, EventType>,
    val esploraUrl: String,
    val esploraFallbackUrl: String?,
    val coinbaseKeyName: String?,
    /** Lokale ID des Profils, das auf diesem Gerät "Ich" ist (gerätelokal, nie synchronisiert). */
    val meProfileId: String?,
    val cloudConfigured: Boolean,
    /** Letzter erfolgreicher Abruf des aktuellen Kurses (ms, 0 = nie) und Quelle. */
    val priceUpdatedMs: Long = 0,
    val priceSource: String? = null,
    /** Meldung, wenn die letzte automatische Kursaktualisierung fehlgeschlagen ist. */
    val priceProblem: String? = null,
    /** Hinweise, die der Nutzer als geprüft markiert hat (nicht mehr in der Prüfliste). */
    val acknowledgedWarnings: List<io.github.tux4us.miriquidicoin.core.engine.EngineWarning> = emptyList(),
) {
    fun accountLabel(id: String) = accounts.firstOrNull { it.id == id }?.label ?: id
    val linkedEventIds: Set<String> = links.flatMap { listOf(it.outEventId, it.inEventId) }.toSet()
}

/** 1T-Ansicht: Stundenkurse werden nur bei Bedarf geladen und nicht gespeichert. */
sealed interface IntradayState {
    data object Idle : IntradayState
    data object Loading : IntradayState
    data class Ready(val history: PortfolioHistories, val loadedAtMs: Long) : IntradayState
    data class Error(val message: String) : IntradayState
}

sealed interface UiState {
    data object Loading : UiState
    data class Ready(val data: LoadedState) : UiState
    data class Error(val message: String) : UiState
}

class AppViewModel(app: Application) : AndroidViewModel(app) {
    private val container = (app as MiriquidiApp).container

    private val _state = MutableStateFlow<UiState>(UiState.Loading)
    val state: StateFlow<UiState> = _state.asStateFlow()

    private val _selectedYear = MutableStateFlow(LocalDate.now().year)
    val selectedYear: StateFlow<Int> = _selectedYear.asStateFlow()

    val settings: StateFlow<io.github.tux4us.miriquidicoin.data.settings.Settings> = container.settings.flow
    private var lastLoadMs = 0L

    /** Nach Rückkehr in die App neu laden, wenn der Hintergrund-Sync inzwischen Daten geholt hat. */
    fun onResume() {
        container.settings.refresh()
        val s = container.settings.current
        if (s.lastBgSyncMs > lastLoadMs || s.lastCloudSyncMs > lastLoadMs) reload()
        autoRefreshPrices()
    }

    private var priceRefreshRunning = false
    private var lastPriceProblem: String? = null

    /**
     * Kurs beim Öffnen und bei Rückkehr in die App automatisch holen, wenn er älter als [PRICE_MAX_AGE_MS] ist.
     * Leise im Hintergrund: Fehler erscheinen nur als Hinweis an der Kurszeile, nicht als Snackbar.
     */
    fun autoRefreshPrices(force: Boolean = false) {
        val data = (state.value as? UiState.Ready)?.data ?: return
        if (priceRefreshRunning) return
        if (!force && System.currentTimeMillis() - data.priceUpdatedMs < PRICE_MAX_AGE_MS) return
        priceRefreshRunning = true
        viewModelScope.launch {
            runCatching { withContext(Dispatchers.IO) { container.repository().syncPrices(container.http) } }
                .onSuccess { lastPriceProblem = it.problems.firstOrNull()?.takeIf { _ -> it.current == null } }
                .onFailure { lastPriceProblem = it.message ?: "Kurse nicht abrufbar" }
            priceRefreshRunning = false
            reload()
        }
    }

    /** Laufender Sync/Export: Text für die Fortschrittsanzeige, null = nichts läuft. */
    private val _busy = MutableStateFlow<String?>(null)
    val busy: StateFlow<String?> = _busy.asStateFlow()

    /** Kurze Rückmeldungen (Snackbar). */
    private val _messages = MutableStateFlow<String?>(null)
    val messages: StateFlow<String?> = _messages.asStateFlow()

    private var lastEngine: FifoEngine? = null

    private val _intraday = MutableStateFlow<IntradayState>(IntradayState.Idle)
    val intraday: StateFlow<IntradayState> = _intraday.asStateFlow()

    /** Stundenkurse (Bitstamp) für die 1T-Ansicht laden; höchstens alle 5 Minuten, außer [force]. */
    fun loadIntraday(force: Boolean = false) = viewModelScope.launch {
        val data = (state.value as? UiState.Ready)?.data ?: return@launch
        val engine = lastEngine ?: return@launch
        when (val cur = _intraday.value) {
            is IntradayState.Loading -> return@launch
            is IntradayState.Ready -> if (!force && System.currentTimeMillis() - cur.loadedAtMs < 5 * 60_000) return@launch
            else -> Unit
        }
        _intraday.value = IntradayState.Loading
        _intraday.value = runCatching {
            withContext(Dispatchers.IO) {
                val closes = BitstampPriceSource(container.http).hourlyClose()
                PortfolioHistories.intraday(data.events, data.links, engine, closes, java.time.Instant.now())
            }
        }.fold(
            { IntradayState.Ready(it, System.currentTimeMillis()) },
            { IntradayState.Error("Stundenkurse nicht abrufbar: ${it.message ?: it.javaClass.simpleName}") },
        )
    }

    init {
        reload().invokeOnCompletion { autoRefreshPrices() }
    }

    fun selectYear(year: Int) { _selectedYear.value = year }
    fun consumeMessage() { _messages.value = null }

    fun reload() = viewModelScope.launch {
        lastLoadMs = System.currentTimeMillis()
        _state.value = runCatching { withContext(Dispatchers.Default) { compute() } }
            .fold({ UiState.Ready(it) }, { UiState.Error(it.message ?: it.toString()) })
        _intraday.value = IntradayState.Idle // Daten können sich geändert haben; 1T wird bei Bedarf neu geladen
        (state.value as? UiState.Ready)?.data?.years?.let { ys ->
            if (_selectedYear.value !in ys && ys.isNotEmpty()) _selectedYear.value = ys.last()
        }
    }

    private suspend fun compute(): LoadedState {
        val profile = container.profiles.current()
        val repo = container.repository()
        if (profile.withSampleData) repo.seedSampleDataIfEmpty()
        val data = repo.load()
        val engine = FifoEngine(TaxRuleSetResolver.germany(data.reform2027Enabled), data.prices)
        val raw = engine.run(data.events, data.links)
        // Als geprüft markierte Hinweise aus der Prüfliste (und dem Entwurfsstatus des Reports) herausnehmen
        val (acked, open) = raw.warnings.partition { w -> w.eventId != null && (w.eventId to w.code.name) in data.acknowledged }
        val result = raw.copy(warnings = open)
        lastEngine = engine
        val years = (data.events.map { it.timestamp.berlinDate().year } + LocalDate.now().year).distinct().sorted()
        return LoadedState(
            profile = profile,
            profiles = container.profiles.all(),
            accounts = data.accounts,
            events = data.events,
            links = data.links,
            suggestedLinks = data.suggestedLinks,
            result = result,
            acknowledgedWarnings = acked,
            portfolio = PortfolioSummary.of(data.accounts, result, data.currentPriceEur, LocalDate.now()),
            history = runCatching { PortfolioHistories.daily(data.events, data.links, engine, data.priceMap, LocalDate.now()) }
                .getOrDefault(PortfolioHistories.EMPTY),
            years = years,
            reports = years.associateWith { TaxReportBuilder.build(result, it) },
            reform2027 = data.reform2027Enabled,
            containsSampleData = data.containsSampleData,
            priceEur = data.currentPriceEur,
            typeOverrides = data.typeOverrides,
            esploraUrl = data.esploraUrl,
            esploraFallbackUrl = data.esploraFallbackUrl,
            coinbaseKeyName = container.keys.getSecret(cbKeyName(profile.id)),
            meProfileId = container.profiles.meId(),
            cloudConfigured = container.cloud.isConfigured(),
            priceUpdatedMs = repo.priceStatus().first,
            priceSource = repo.priceStatus().second,
            priceProblem = lastPriceProblem,
        )
    }

    fun setReform2027(enabled: Boolean) = viewModelScope.launch {
        container.repository().setReform2027(enabled); reload()
    }

    fun confirmLink(link: TransferLink) = viewModelScope.launch {
        container.repository().confirmLink(link); reload()
    }

    fun switchProfile(id: String) { container.profiles.setCurrent(id); reload() }

    /** Markiert ein Profil als "Ich" – nur auf diesem Gerät. */
    fun setMe(id: String) { container.profiles.setMe(id); reload() }

    /** Profil mit allen Werten löschen. */
    fun deleteProfile(id: String, removeRemoteState: Boolean) = runBusy("Profil löschen") {
        val p = container.profiles.byId(id) ?: error("Profil nicht gefunden")
        val issue = container.deleteProfile(p, removeRemoteState)
        listOfNotNull("Profil „${p.name}“ gelöscht", issue).joinToString(" · ")
    }

    /** Quelle mit allen Transaktionen löschen; Steuerberechnung wird danach neu gerechnet. */
    fun deleteAccount(accountId: String) = runBusy("Quelle löschen") {
        val n = container.repository().deleteAccount(accountId)
        if (accountId == "coinbase") {
            val id = container.profiles.current().id
            container.keys.putSecret(cbKeyName(id), null); container.keys.putSecret(cbPem(id), null)
        }
        "Quelle gelöscht ($n Transaktionen). Gewinne und Verluste sind neu berechnet."
    }

    fun renameProfile(id: String, name: String) { container.profiles.rename(id, name); reload() }

    fun addProfile(name: String) {
        val p = container.profiles.add(name)
        container.profiles.setCurrent(p.id)
        reload()
    }

    private fun readText(uri: Uri): String =
        getApplication<Application>().contentResolver.openInputStream(uri)?.use { it.readBytes().decodeToString() }
            ?: error("Datei konnte nicht gelesen werden")

    fun importCsv(uri: Uri, source: CsvSource) = viewModelScope.launch {
        runCatching {
            val text = withContext(Dispatchers.IO) { readText(uri) }
            val repo = container.repository()
            when (source) {
                CsvSource.WALLET_OF_SATOSHI -> repo.importWalletOfSatoshi(text)
                CsvSource.POCKET -> repo.importPocket(text)
                CsvSource.COINBASE -> repo.importCoinbaseCsv(text)
            }
        }.onSuccess {
            _messages.value = summary(it)
            reload()
        }.onFailure { _messages.value = "Import fehlgeschlagen: ${it.message}" }
    }

    fun addXpubWallet(label: String, xpub: String, scriptType: ScriptType?) = viewModelScope.launch {
        runCatching { container.repository().addXpubWallet(label, xpub, scriptType) }
            .onSuccess { _messages.value = "Wallet „${it.label}“ angelegt. Jetzt „Synchronisieren“ tippen."; reload() }
            .onFailure { _messages.value = it.message ?: "Wallet konnte nicht angelegt werden" }
    }

    private fun runBusy(label: String, block: suspend () -> String) = viewModelScope.launch {
        if (_busy.value != null) { _messages.value = "Bitte warten: ${_busy.value}"; return@launch }
        _busy.value = label
        runCatching { withContext(Dispatchers.IO) { block() } }
            .onSuccess { _messages.value = it; reload() }
            .onFailure { _messages.value = "$label fehlgeschlagen: ${it.message}" }
        _busy.value = null
    }

    private fun summary(s: io.github.tux4us.miriquidicoin.data.repo.ImportSummary) =
        listOfNotNull(
            "${s.imported} neu, ${s.skipped} schon vorhanden",
            s.info,
            if (s.autoLinked > 0) "${s.autoLinked} Transfers verknüpft" else null,
            if (s.newLinkSuggestions > 0) "${s.newLinkSuggestions} Transfer-Vorschläge" else null,
            if (s.issues.isNotEmpty()) "${s.issues.size} Hinweise: ${s.issues.first()}" else null,
        ).joinToString(" · ")

    fun syncWallet(accountId: String) = runBusy("Wallet-Abgleich") {
        summary(container.repository().syncWallet(accountId, container.http) { p -> _busy.value = "Wallet-Abgleich: $p" })
    }

    fun syncPrices() = runBusy("Kursabruf") {
        val u = container.repository().syncPrices(container.http)
        lastPriceProblem = if (u.current == null) u.problems.firstOrNull() else null
        listOfNotNull(
            u.current?.let { "Aktueller Kurs von ${priceSourceLabel(u.currentSource)}" },
            if (u.dailyCloses.isNotEmpty()) "${u.dailyCloses.size} Tageskurse aktualisiert" else null,
            u.problems.firstOrNull()?.let { "Hinweis: $it" },
        ).joinToString(" · ")
    }

    fun saveCoinbaseKey(keyName: String, privateKeyPem: String) {
        val id = container.profiles.current().id
        runCatching { io.github.tux4us.miriquidicoin.core.sync.CoinbaseClient.parseEcPrivateKey(privateKeyPem) }
            .onFailure { _messages.value = "Privater Schlüssel nicht lesbar (ECDSA-PEM erwartet)"; return }
        container.keys.putSecret(cbKeyName(id), keyName.trim())
        container.keys.putSecret(cbPem(id), privateKeyPem.trim())
        _messages.value = "Coinbase-Schlüssel gespeichert (verschlüsselt, nicht im Backup)"
        reload()
    }

    fun deleteCoinbaseKey() {
        val id = container.profiles.current().id
        container.keys.putSecret(cbKeyName(id), null); container.keys.putSecret(cbPem(id), null)
        _messages.value = "Coinbase-Schlüssel gelöscht"; reload()
    }

    fun syncCoinbase() = runBusy("Coinbase-Abgleich") {
        val id = container.profiles.current().id
        val name = container.keys.getSecret(cbKeyName(id)) ?: error("Kein Schlüssel hinterlegt")
        val pem = container.keys.getSecret(cbPem(id)) ?: error("Kein Schlüssel hinterlegt")
        summary(container.repository().syncCoinbase(name, pem, container.http))
    }

    fun setEsploraUrl(url: String) = viewModelScope.launch {
        if (!url.trim().startsWith("https://") && !url.trim().startsWith("http://")) { _messages.value = "Adresse muss mit https:// beginnen"; return@launch }
        container.repository().setEsploraUrl(url); _messages.value = "Esplora-Server gespeichert"; reload()
    }

    /** Ausweichserver setzen (null/leer = aus). */
    fun setEsploraFallback(url: String?) = viewModelScope.launch {
        val u = url?.trim().orEmpty()
        if (u.isNotEmpty() && !u.startsWith("https://") && !u.startsWith("http://")) { _messages.value = "Adresse muss mit https:// beginnen"; return@launch }
        container.repository().setEsploraFallbackUrl(u.ifEmpty { null })
        _messages.value = if (u.isEmpty()) "Ausweichserver aus" else "Ausweichserver gespeichert"; reload()
    }

    fun setTypeOverride(eventId: String, type: EventType?) = viewModelScope.launch {
        container.repository().run { setTypeOverride(eventId, type); rematch() }; reload()
    }

    /** Sammel-Einstufung: mehrere Ereignisse auf einmal einem Typ zuordnen. */
    fun setTypeOverrides(eventIds: List<String>, type: EventType?) = runBusy("Einstufen") {
        val repo = container.repository()
        repo.setTypeOverrides(eventIds, type)
        val m = repo.rematch()
        listOfNotNull("${eventIds.size} Ereignisse eingestuft", matchText(m)).joinToString(" · ")
    }

    fun setAcknowledged(w: io.github.tux4us.miriquidicoin.core.engine.EngineWarning, acknowledged: Boolean) = viewModelScope.launch {
        val id = w.eventId ?: return@launch
        container.repository().setAcknowledged(id, w.code.name, acknowledged); reload()
    }

    fun confirmAllLinks() = runBusy("Vorschläge bestätigen") {
        "${container.repository().confirmAllSuggestions()} Transfers bestätigt"
    }

    fun rejectLink(link: TransferLink) = runBusy("Verknüpfung lösen") {
        val m = container.repository().rejectLink(link)
        listOfNotNull("Verknüpfung gelöst", matchText(m)).joinToString(" · ")
    }

    fun rematch() = runBusy("Zuordnung") {
        matchText(container.repository().rematch()) ?: "Keine neuen Zuordnungen gefunden"
    }

    private fun matchText(m: io.github.tux4us.miriquidicoin.data.repo.MatchSummary) = listOfNotNull(
        if (m.autoLinked > 0) "${m.autoLinked} Transfers automatisch verknüpft" else null,
        if (m.suggested > 0) "${m.suggested} Vorschläge zum Prüfen" else null,
    ).joinToString(" · ").ifEmpty { null }

    fun exportPdf(uri: Uri, year: Int) = runBusy("PDF-Export") {
        val d = (state.value as? UiState.Ready)?.data ?: error("Keine Daten")
        val report = d.reports[year] ?: error("Kein Report für $year")
        getApplication<Application>().contentResolver.openOutputStream(uri, "wt")?.use {
            io.github.tux4us.miriquidicoin.report.PdfReport.write(it, report, d.profile.name, d.accounts)
        } ?: error("Zieldatei konnte nicht geöffnet werden")
        "PDF für $year gespeichert"
    }

    // ---- Sicherheit und Automatik ----

    private fun applySettings(change: (io.github.tux4us.miriquidicoin.data.settings.Settings) -> io.github.tux4us.miriquidicoin.data.settings.Settings) {
        container.settings.update(change)
        io.github.tux4us.miriquidicoin.work.Scheduler.apply(getApplication(), container.settings.current)
    }

    fun setLock(enabled: Boolean) {
        if (enabled && !io.github.tux4us.miriquidicoin.security.AppLock.isAvailable(getApplication())) {
            _messages.value = "Keine Displaysperre/Biometrie am Gerät eingerichtet"; return
        }
        applySettings { it.copy(lockEnabled = enabled) }
        _messages.value = if (enabled) "App-Sperre aktiv (nach 60 s im Hintergrund)" else "App-Sperre aus"
    }

    fun setSecureScreen(enabled: Boolean) {
        applySettings { it.copy(secureScreen = enabled) }
        _messages.value = "Bildschirmschutz ${if (enabled) "an" else "aus"} (wirkt beim nächsten Öffnen)"
    }

    fun setBgSync(enabled: Boolean, wifiOnly: Boolean, hours: Int) =
        applySettings { it.copy(bgSyncEnabled = enabled, bgSyncWifiOnly = wifiOnly, bgSyncIntervalHours = hours) }

    fun syncAllNow() {
        io.github.tux4us.miriquidicoin.work.Scheduler.syncNow(getApplication())
        _messages.value = "Hintergrund-Sync gestartet"
    }

    fun setAutoBackupFolder(uri: Uri) {
        val flags = android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION or android.content.Intent.FLAG_GRANT_WRITE_URI_PERMISSION
        runCatching { getApplication<Application>().contentResolver.takePersistableUriPermission(uri, flags) }
            .onFailure { _messages.value = "Ordner-Berechtigung fehlgeschlagen: ${it.message}"; return }
        applySettings { it.copy(autoBackupTreeUri = uri.toString()) }
        _messages.value = "Backup-Ordner gespeichert"
    }

    /** Passwort wird Keystore-verschlüsselt gespeichert, damit das Backup ohne Eingabe laufen kann. */
    fun setAutoBackup(enabled: Boolean, password: CharArray?, days: Int) {
        if (password != null) container.keys.putSecret(io.github.tux4us.miriquidicoin.work.BackupWorker.AUTO_BACKUP_PASSWORD, String(password))
        if (enabled && container.keys.getSecret(io.github.tux4us.miriquidicoin.work.BackupWorker.AUTO_BACKUP_PASSWORD) == null) {
            _messages.value = "Bitte zuerst ein Backup-Passwort festlegen"; return
        }
        if (!enabled) container.keys.putSecret(io.github.tux4us.miriquidicoin.work.BackupWorker.AUTO_BACKUP_PASSWORD, null)
        applySettings { it.copy(autoBackupEnabled = enabled, autoBackupIntervalDays = days) }
        password?.fill(' ')
    }

    fun backupNow() {
        io.github.tux4us.miriquidicoin.work.Scheduler.backupNow(getApplication())
        _messages.value = "Backup läuft im Hintergrund"
    }

    fun setTor(enabled: Boolean, port: Int) {
        applySettings { it.copy(torEnabled = enabled, torSocksPort = port) }
        _messages.value = if (enabled) "Tor aktiv: Orbot muss laufen (SOCKS-Port $port)" else "Tor aus"
    }

    fun testTor() = runBusy("Tor-Test") {
        val body = container.http.get("https://check.torproject.org/api/ip", emptyMap())
        if (Regex("\"IsTor\"\\s*:\\s*true").containsMatchIn(body)) "Verbindung läuft über Tor ✓" else "Verbindung läuft NICHT über Tor: $body"
    }

    private fun cbKeyName(profileId: String) = "coinbase_key_$profileId"
    private fun cbPem(profileId: String) = "coinbase_pem_$profileId"

    fun exportBackup(uri: Uri, password: CharArray) = viewModelScope.launch {
        runCatching {
            container.backup.export(container.database().dao(), container.profiles.current().name, container.appVersion, uri, password)
        }.onSuccess { _messages.value = "Backup gespeichert" }
            .onFailure { _messages.value = "Backup fehlgeschlagen: ${it.message}" }
        password.fill(' ')
    }

    fun importBackup(uri: Uri, password: CharArray, mode: ImportMode) = viewModelScope.launch {
        runCatching { container.backup.import(container.database().dao(), uri, password, mode) }
            .onSuccess {
                // Verbundenes Profil: Backup darf nichts auf anderen Geräten löschen; Nextcloud-Stand hat beim nächsten Sync Vorrang
                withContext(Dispatchers.IO) { container.cloud.resetAfterRestore(container.profiles.current()) }
                _messages.value = "Backup von Profil „$it“ eingespielt"; reload()
            }
            .onFailure { _messages.value = "Import fehlgeschlagen: ${it.message}" }
        password.fill(' ')
    }

    // ---- Nextcloud-Synchronisation ----

    /** Ergebnis der Suche nach Nextcloud-Profilen (null = keine Suche aktiv). */
    private val _discovered = MutableStateFlow<List<io.github.tux4us.miriquidicoin.data.cloud.DiscoveredProfile>?>(null)
    val discovered: StateFlow<List<io.github.tux4us.miriquidicoin.data.cloud.DiscoveredProfile>?> = _discovered.asStateFlow()

    fun configureCloud(server: String, login: String, appPassword: String, folder: String) = runBusy("Nextcloud-Anmeldung") {
        container.cloud.configure(server, login, appPassword, folder).also {
            io.github.tux4us.miriquidicoin.work.Scheduler.apply(getApplication(), container.settings.current)
        }
    }

    fun forgetCloud() = runBusy("Nextcloud trennen") {
        container.cloud.forget()
        io.github.tux4us.miriquidicoin.work.Scheduler.apply(getApplication(), container.settings.current)
        "Nextcloud-Zugang auf diesem Gerät entfernt. Daten auf der Nextcloud bleiben erhalten."
    }

    /** Aktuelles Profil erstmals hochladen. */
    fun enableCloud(displayName: String, password: CharArray) = runBusy("Profil hochladen") {
        try {
            val r = container.cloud.enable(container.profiles.current(), displayName, password)
            "Profil verbunden: ${r.summary()}"
        } finally { password.fill(' ') }
    }

    fun discoverCloud(password: CharArray) = runBusy("Nextcloud durchsuchen") {
        try {
            val (found, total) = container.cloud.discover(password)
            _discovered.value = found
            when {
                total == 0 -> "Keine weiteren Profile auf der Nextcloud gefunden"
                found.isEmpty() -> "$total Profile gefunden, aber keines lässt sich mit diesem Passwort öffnen"
                else -> "${found.size} von $total Profilen mit diesem Passwort geöffnet"
            }
        } finally { password.fill(' ') }
    }

    fun clearDiscovered() { _discovered.value = null }

    /** @param targetProfileId null = als neues Profil anlegen, sonst mit vorhandenem lokalen Profil zusammenführen. */
    fun joinCloud(syncId: String, password: CharArray, targetProfileId: String?) = runBusy("Profil verbinden") {
        try {
            val (p, r) = container.cloud.join(syncId, password, targetProfileId)
            _discovered.value = null
            container.profiles.setCurrent(p.id)
            "„${p.name}“ verbunden: ${r.summary()}"
        } finally { password.fill(' ') }
    }

    fun disconnectCloud() = runBusy("Verbindung trennen") {
        container.cloud.disconnect(container.profiles.current())
        "Profil auf diesem Gerät von der Nextcloud getrennt. Lokale Daten bleiben."
    }

    fun cloudSyncNow() = runBusy("Nextcloud-Sync") {
        val (log, _) = container.cloud.syncAll()
        val text = log.joinToString("; ").ifBlank { "Kein Profil verbunden" }
        container.settings.update { it.copy(lastCloudSyncMs = System.currentTimeMillis(), lastCloudSyncResult = text.take(500)) }
        text
    }

    fun setCloudAuto(enabled: Boolean, wifiOnly: Boolean, hours: Int) =
        applySettings { it.copy(cloudAutoEnabled = enabled, cloudWifiOnly = wifiOnly, cloudIntervalHours = hours) }

    fun exportTaxCsv(uri: Uri, year: Int) = viewModelScope.launch {
        val report = (state.value as? UiState.Ready)?.data?.reports?.get(year) ?: return@launch
        runCatching {
            withContext(Dispatchers.IO) {
                getApplication<Application>().contentResolver.openOutputStream(uri, "wt")?.use {
                    it.write(TaxReportBuilder.disposalsCsv(report).toByteArray())
                } ?: error("Zieldatei konnte nicht geöffnet werden")
            }
        }.onSuccess { _messages.value = "CSV für $year gespeichert" }
            .onFailure { _messages.value = "Export fehlgeschlagen: ${it.message}" }
    }
}

enum class CsvSource { WALLET_OF_SATOSHI, POCKET, COINBASE }

/** Kurs gilt nach 10 Minuten als veraltet und wird beim Öffnen der App neu geholt. */
const val PRICE_MAX_AGE_MS = 10 * 60_000L

fun priceSourceLabel(source: String?): String = when (source) {
    "bitstamp-ticker", "bitstamp-close" -> "Bitstamp"
    "kraken-ticker" -> "Kraken (Ausweichquelle)"
    "coinbase-spot" -> "Coinbase (Ausweichquelle)"
    null, "" -> "unbekannt"
    else -> source
}
