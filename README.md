# MiriquidiCoin

Local-first Android-App zum steuerlich nachvollziehbaren Tracking eines **Bitcoin**-Portfolios (Deutschland).
Stand: Funktionsumfang 0.3.0 (08.12.2026). versionName bleibt 0.1.0 / versionCode 1, bis die App läuft. Keine Steuerberatung.

- **applicationId / Package:** `io.github.tux4us.miriquidicoin`
- **Mindestversion:** Android 10 (API 29), Ziel API 36, kompiliert gegen API 37.2 (von Compose, Navigation und Biometric verlangt)
- **Stack:** Kotlin, Jetpack Compose (Material 3), Room + SQLCipher, Android Keystore, Bouncy Castle (Argon2id)
- **Design:** Dark Glass (Grund `#080A11`, Glas-Karten weiß 6 % + Rand 11 %, Akzent Teal `#3DD6C4`, Gewinn `#5EE6A8`, Verlust `#FF8A7A`, Schriften Space Grotesk und Inter)

## In Android Studio öffnen

1. ZIP entpacken.
2. Android Studio → **File → Open** → Ordner `MiriquidiCoin` wählen (nicht „Import“).
3. Gradle-Sync abwarten. Android Studio lädt Gradle 9.6.0 über den Wrapper nach. Falls gefragt, im SDK Manager die SDK-Plattform **API 37.2** installieren.
   Gradle JDK: Studio-eigenes JBR (17 oder neuer) genügt.
4. Lauf-Konfiguration **app** starten (Emulator oder Gerät mit Android 10+).

Beim ersten Start legt die App das Profil „Ich“ mit **Beispieldaten** an (Sparplan Pocket → BitBox seit 2023,
Coinbase-Kauf/-Verkauf, Wallet of Satoshi mit Lightning-Zahlungen). Die Kurse darin sind grobe Monatswerte, keine echten Tageskurse.

## Tests

```bash
./gradlew :core:test
```

30 Unit-Tests für FIFO-Engine, Haltefrist, Freigrenzen, Transfers, Gebühren, Regelwerk 2027, WoS-/Coinbase-Import,
Transfer-Matching, Backup-Verschlüsselung, Adressableitung (BIP84/49/44/86-Testvektoren), Esplora-Normalisierung,
Bitstamp-Kurse, Coinbase-JWT und Umklassifizieren. Das `:core`-Modul ist reines Kotlin und läuft ohne Android.

## Projektstruktur

```
core/   reines Kotlin, ohne Android
  model/     Account, TxEvent, EventType, TransferLink (Beträge in Satoshi, EUR als BigDecimal)
  engine/    FifoEngine: FIFO je Wallet, Lots, Disposals, Prüflisten-Warnungen
  tax/       TaxRuleSet je Anschaffungszeitraum (§ 23 Haltefrist, Entwurf 2027), Freigrenzen
  report/    TaxYearReport (Anlage SO), CSV je Veräußerung, PortfolioSummary
  importer/  Wallet-of-Satoshi-, Coinbase- und Pocket-CSV (Pocket-Format angenommen), TransferMatcher
  backup/    BackupCrypto (Argon2id + AES-256-GCM), BackupArchive (ZIP + Manifest mit SHA-256)
  bitcoin/   Base58Check, Bech32/Bech32m, xpub-Ableitung (P2WPKH, P2SH-P2WPKH, P2PKH, P2TR)
  sync/      EsploraWalletSync (Gap-Limit 20), BitstampPriceSource, CoinbaseClient (JWT ES256)
  net/       Http-Schnittstelle (einziger Netzwerkzugang)
  sample/    Beispieldaten
app/    Android
  data/db        Room-Entities nach Konzept (account, tx_event, transfer_link, price_point, raw_record, user_override, setting)
  data/security  KeyManager: zufälliger DB-Schlüssel je Profil, verpackt mit Keystore-AES-GCM (StrongBox, wenn vorhanden)
  data/profile   Profile (je Person eigene verschlüsselte DB-Datei)
  data/backup    Backup-Export/-Import über Dateidialog (SAF), z. B. in einen Nextcloud-Ordner
  data/repo      Brücke DB ↔ Engine, Syncs, CSV-Importe, Umklassifizieren (user_override)
  report/        PDF-Steuerreport (Android PdfDocument)
  work/          SyncWorker, BackupWorker, Scheduler (WorkManager)
  security/      AppLock (BiometricPrompt)
  data/settings  Geräteeinstellungen (Sperre, Automatik, Tor)
  ui/            Theme, Glas-Komponenten, Navigation, Screens
```

**Quellen einbinden:** Portfolio → „+ Quelle“ (oder Mehr → Quellen verwalten). Dort:
- BitBox per zpub/ypub/xpub (auch Taproot) anlegen und „Synchronisieren“ (Esplora, Standard mempool.space, eigener Server einstellbar),
- Coinbase per Read-only-API-Schlüssel (CDP, ECDSA) oder Transaktions-CSV,
- Wallet-of-Satoshi- und Pocket-CSV importieren,
- BTC/EUR-Tageskurse von Bitstamp abrufen („Kurse aktualisieren“).

Für ein echtes Profil: Mehr → Profil hinzufügen (leer, ohne Beispieldaten), Quellen einbinden, Kurse aktualisieren.

**Screens (nur Bitcoin):** Portfolio (mit BTC-Detail: FIFO-Lots je Wallet), Transaktionen (mit Prüfliste und
Transfer-Vorschlägen), G/V, Steuer (Anlage SO, CSV-Export), Mehr (Profile, Quellen, Backup, Regelwerk 2027, Datenschutz).

## Was funktioniert, was ist noch offen

| Bereich | Stand |
|---|---|
| FIFO-Engine, Steuerreport, Freigrenzen | fertig, getestet |
| BitBox/xpub-Sync über Esplora | fertig, Ableitung mit BIP-Testvektoren getestet, Netzabruf mit Testdaten |
| BTC/EUR-Tageskurse (Bitstamp) | fertig, Format mit Testdaten geprüft |
| Coinbase-API (Read-only, CDP-Schlüssel) | fertig, JWT getestet; Typ-Abbildung **Annahme**, mit echten Daten prüfen |
| Coinbase-CSV | fertig; Spaltenformat **Annahme** |
| Wallet-of-Satoshi-CSV | fertig (Format aus deinem Export), getestet |
| Pocket-CSV | Spaltenformat **Annahme**, echte Datei nötig |
| Umklassifizieren (Prüfliste) | fertig |
| PDF- und CSV-Steuerreport | fertig |
| Verschlüsselte DB je Profil, Backup `.mqcbak` | fertig (Krypto getestet) |
| Hintergrund-Sync (WorkManager, optional nur WLAN, alle Profile) | fertig, standardmäßig aus |
| Automatisches Backup in gewählten Ordner (z. B. Nextcloud), behält die letzten 5 | fertig, standardmäßig aus |
| App-Sperre (Fingerabdruck/Gesicht/Geräte-PIN), Bildschirmschutz | fertig, standardmäßig aus |
| Tor über Orbot (SOCKS 127.0.0.1:9050), .onion-Esplora möglich, Verbindungstest | fertig, standardmäßig aus |

Hinweis: In der Cloud-Umgebung war Googles Maven-Repository gesperrt. `:core` ist mit Gradle gebaut und getestet,
`:app` wurde nur gegen Platzhalter typgeprüft. Der erste vollständige Build passiert in Android Studio.

## Annahmen (bitte prüfen)

- **G1 Gebühren in BTC** sind ein eigener Abgang zum Marktwert. Bei Verkauf/Zahlung mindert ihr Wert zusätzlich den Erlös (Werbungskosten).
- **G2 Ausgang ohne Gegenstück** wird konservativ als Veräußerung zum Marktwert gewertet und landet in der Prüfliste.
- **G3** Bei verknüpftem Transfer ist „gesendet minus empfangen“ die Netzwerkgebühr.
- **G4** Bei gleichem Zeitstempel zählen Zugänge vor Abgängen.
- **Haltefrist** kalendertäglich in Europe/Berlin: Kauf 10.03.2023 → steuerfrei ab 11.03.2024.
- **Freigrenzen:** § 23 EStG 600 € bis 2023, 1.000 € ab 2024; § 22 Nr. 3 EStG 256 €. Sie gelten für alle Geschäfte des Jahres, nicht nur Bitcoin.
- **Regelwerk 2027** (Abgeltungsteuer für Anschaffungen ab 2027) ist nur ein Entwurf und standardmäßig aus (Schalter unter „Mehr“).
- **Wallet of Satoshi:** Deposit → Eingang (Transfer-Kandidat), Spend on-chain → Ausgang (Transfer-Kandidat), Spend Lightning → Zahlung.
- Transfer-Vorschläge mit gleichem Tx-Hash gelten ohne Bestätigung, alle anderen erst nach Bestätigung.
- **Wallet-Sync:** Wechselgeld an eigene Adressen ist kein Abgang; Umschichtung nur innerhalb der Wallet = Gebühr. Unbestätigte Tx werden übersprungen.
- **Kurse:** Tagesschlusskurs BTC/EUR von Bitstamp (UTC-Tag). Die Methode stetig beibehalten.
- **Automatisches Backup:** Das Backup-Passwort wird Keystore-verschlüsselt auf dem Gerät gespeichert, sonst könnte das Backup nicht unbeaufsichtigt laufen. Geht das Handy verloren, schützt weiterhin das Passwort die Dateien; notiere es separat.
- **App-Sperre** ist eine Zugangssperre der Oberfläche; die Daten sind unabhängig davon verschlüsselt. Ohne eingerichtete Displaysperre lässt sie sich nicht aktivieren.
- **Tor:** Hostnamen werden je nach Android-Netzwerkstack über den Proxy aufgelöst; für maximale Privatsphäre zusätzlich Orbot im VPN-Modus nutzen.
- **Netzwerk:** Nur auf Knopfdruck oder per aktiviertem Hintergrund-Sync. Esplora sieht einzelne Adressen (nicht die zpub), Bitstamp nur Datumsabfragen, Coinbase den Read-only-Schlüssel.
- **Abweichungen vom Konzept v0.1:** nur zwei Module (`:core`, `:app`) statt vieler, manuelle DI statt Hilt, Glas ohne echten Blur
  (Haze kann für Android 12+ ergänzt werden), Backup-Endung `.mqcbak` statt `.ctbak`.

## Änderungen

- 0.3.0: Hintergrund-Sync, automatisches Backup (z. B. Nextcloud-Ordner), App-Sperre per Biometrie/PIN, Bildschirmschutz, Tor über Orbot.
- 0.2.0: BitBox-/xpub-Sync (Esplora), Tageskurse (Bitstamp), Coinbase-API und -CSV, Umklassifizieren, PDF-Report, Fortschrittsanzeige.
- 0.1.2: Graue Neben- und Hinweistexte deutlich heller.
- 0.1.1: Helle Standard-Schriftfarbe (Text war auf transparentem Grund schwarz), neuer Screen „Quellen“ mit BitBox-zpub-Eingabe und CSV-Importen, Einstieg über Portfolio und Mehr.
- 0.1.0: Erstes Grundgerüst.

## Release-APK signieren

Android Studio → **Build → Generate Signed App Bundle / APK → APK**, eigenen Keystore anlegen und **sicher aufbewahren**
(ohne ihn sind keine Updates über die bestehende Installation möglich). Keystore-Dateien sind in `.gitignore` ausgeschlossen.

## Lizenzen

Schriften Space Grotesk und Inter: SIL Open Font License 1.1, siehe `licenses/`.
