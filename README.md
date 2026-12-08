# MiriquidiCoin

**Steuerliche Bitcoin-Portfolioverfolgung für Android, nach deutschem Recht. Local-first, ohne Server, ohne Konto.**

MiriquidiCoin sammelt deine Bitcoin-Bewegungen aus Wallets und Börsen, rechnet Gewinne und Verluste nach FIFO je Wallet
und erstellt einen Steuerreport für die Anlage SO. Alle Daten bleiben verschlüsselt auf deinem Gerät.

> ⚠️ **Keine Steuerberatung.** MiriquidiCoin ist ein privates Hilfswerkzeug. Die Berechnungen beruhen auf eigenen
> Annahmen zur Auslegung des BMF-Schreibens vom 06.03.2025 und können fehlerhaft oder unvollständig sein.
> Prüfe alle Werte selbst oder lass sie von einer Steuerberaterin oder einem Steuerberater prüfen, bevor du sie
> in deiner Steuererklärung verwendest. Es wird keine Haftung übernommen (siehe [LICENSE](LICENSE)).

- **Version:** 0.1.0 (in Entwicklung)
- **Package:** `io.github.tux4us.miriquidicoin`
- **Android:** ab Android 10 (minSdk 29), targetSdk 36, compileSdk 37.2
- **Lizenz:** GPL-3.0-or-later

## Funktionen

**Steuerberechnung (Deutschland)**
- FIFO-Verbrauchsfolge getrennt je Wallet bzw. Konto; Transfers zwischen eigenen Wallets sind steuerneutral, das Anschaffungsdatum zieht mit um
- Haltefrist nach § 23 EStG kalendertäglich (Europe/Berlin): Verkauf nach mehr als einem Jahr steuerfrei
- Freigrenzen: § 23 EStG 600 € bis 2023, 1.000 € ab 2024; § 22 Nr. 3 EStG 256 €
- Verlustverrechnung innerhalb § 23, Hinweis auf Verlustvortrag
- Regelwerk je Anschaffungszeitraum, vorbereitet für die diskutierte Reform 2027 (Abgeltungsteuer statt Haltefrist; nur Entwurf, standardmäßig aus)
- Lightning-Zahlungen und in BTC gezahlte Gebühren als Veräußerung zum Tageskurs
- Prüfliste für offene Punkte (ungedeckte Abgänge, Eingänge unklarer Herkunft, Transfer-Vorschläge) mit Umklassifizieren
- Steuerreport als PDF (Zusammenfassung Anlage SO plus Anhang je Veräußerung) und CSV

**Datenquellen (nur Bitcoin)**
- Hardware-Wallets wie BitBox per zpub/ypub/xpub (auch Taproot), watch-only. Adressen werden lokal abgeleitet und über eine Esplora-API abgefragt (Standard mempool.space, eigener Server einstellbar)
- Coinbase per Read-only-API-Schlüssel (CDP, ECDSA) oder Transaktions-CSV
- Wallet of Satoshi per CSV (On-chain und Lightning)
- Pocket per CSV (Spaltenformat noch vorläufig)
- BTC/EUR-Tageskurse von Bitstamp
- Automatische Erkennung von Transfers zwischen eigenen Konten (Tx-Hash, Betrag, Zeit)

**Sicherheit und Komfort**
- Getrennte Profile für mehrere Personen, jedes mit eigener verschlüsselter Datenbank
- Backup als passwortverschlüsselte Datei (`.mqcbak`, Argon2id + AES-256-GCM), manuell oder automatisch in einen Ordner deiner Wahl (z. B. Nextcloud)
- Hintergrund-Sync (optional, auf Wunsch nur im WLAN)
- App-Sperre per Fingerabdruck, Gesicht oder Geräte-PIN; Bildschirmschutz gegen Screenshots
- Tor über Orbot (SOCKS-Proxy), auch für .onion-Server
- Dunkles Glas-Design

## Datenschutz

- **Kein Server, kein Konto, kein Tracking, keine Analytics.** Es gibt keinen MiriquidiCoin-Server.
- Alle Daten liegen lokal in einer SQLCipher-Datenbank (AES-256). Der Schlüssel ist zufällig und durch den Android Keystore geschützt.
- Android-Cloud-Backups sind deaktiviert, damit keine unverschlüsselten Kopien das Gerät verlassen.
- Netzwerkzugriffe gibt es nur, wenn du einen Abgleich startest oder den Hintergrund-Sync einschaltest:

| Dienst | Sieht | Sieht nicht |
|---|---|---|
| Esplora-Server (mempool.space oder eigener) | einzelne abgeleitete Adressen, deine IP-Adresse | die zpub |
| Bitstamp | Datumsbereiche für Kurse, deine IP-Adresse | Adressen, Bestände |
| Coinbase | deinen Read-only-Schlüssel (kennt deine Daten ohnehin) | andere Wallets |

Mit Tor sieht keiner dieser Dienste deine IP-Adresse. Für die meiste Privatsphäre trägst du einen eigenen mempool-Server ein.
Die App ist rein watch-only: Sie kennt keine privaten Schlüssel oder Seeds und kann kein Geld bewegen.

## Projektstruktur

```
core/   Reines Kotlin ohne Android, vollständig mit JUnit testbar
  engine/    FifoEngine: Lots, Veräußerungen, Prüflisten-Warnungen
  tax/       Regelwerke je Anschaffungszeitraum, Freigrenzen
  report/    Jahresreport (Anlage SO), CSV, Portfolio-Übersicht
  importer/  CSV-Importe (Wallet of Satoshi, Coinbase, Pocket), Transfer-Erkennung
  bitcoin/   Base58Check, Bech32/Bech32m, xpub-Ableitung (P2WPKH, P2SH-P2WPKH, P2PKH, P2TR)
  sync/      Esplora-Wallet-Sync, Bitstamp-Kurse, Coinbase-API (JWT ES256)
  backup/    Backup-Verschlüsselung und -Archiv
app/    Android (Kotlin, Jetpack Compose, Material 3)
  data/      Room + SQLCipher, Keystore, Profile, Backup, Repository
  ui/        Theme, Screens (Portfolio, Transaktionen, G/V, Steuer, Mehr, Quellen)
  work/      Hintergrund-Sync und automatisches Backup (WorkManager)
  report/    PDF-Report
  security/  App-Sperre
```

## Bauen

Voraussetzungen: aktuelles Android Studio, Android SDK Platform **API 37.2** (über den SDK Manager), JDK 17 oder neuer
(das in Android Studio enthaltene JBR genügt).

1. Repository klonen und in Android Studio mit **File → Open** öffnen.
2. Gradle-Sync abwarten (Gradle 9.6.0 kommt über den Wrapper).
3. Lauf-Konfiguration **app** auf einem Gerät oder Emulator mit Android 10+ starten.

Tests der Steuer-Engine und der Importe (laufen ohne Android):

```bash
./gradlew :core:test
```

Debug-APK von der Kommandozeile:

```bash
./gradlew :app:assembleDebug
```

Beim ersten Start legt die App ein Profil „Ich“ mit **Beispieldaten** an (die Kurse darin sind keine echten Kurse).
Für eigene Daten unter **Mehr → Profil hinzufügen** ein leeres Profil anlegen und über **Portfolio → + Quelle** Wallets und Börsen einbinden.

## Release-APK signieren

Der Release-Keystore gehört **nicht** ins Repository (`*.jks`, `*.keystore` und `keystore.properties` stehen in `.gitignore`).

- In Android Studio: **Build → Generate Signed App Bundle / APK → APK**, Keystore anlegen oder auswählen.
- Den Keystore und seine Passwörter sicher und getrennt sichern. Ohne ihn können bestehende Installationen keine Updates mehr erhalten.
- Für GitHub Releases: APK und SHA-256-Prüfsumme hochladen (`sha256sum app-release.apk`).
- Hinweis: Google verlangt ab 2027 auch für APKs außerhalb des Play Stores eine verifizierte Entwickler-Identität. Das vor dem ersten öffentlichen Release prüfen.

## Annahmen und bekannte Grenzen

- In BTC gezahlte Gebühren gelten als eigener Abgang zum Marktwert. Bei Verkauf oder Zahlung mindert ihr Wert zusätzlich den Erlös.
- Ein Abgang ohne Gegenstück in einem eigenen Konto gilt vorläufig als Veräußerung und landet in der Prüfliste.
- Freigrenzen gelten für alle privaten Veräußerungsgeschäfte bzw. sonstigen Leistungen des Jahres, nicht nur für Bitcoin.
- Die Spaltenformate der Pocket- und Coinbase-CSV sowie die Abbildung der Coinbase-API-Typen sind noch nicht mit echten Dateien geprüft.
- Nur Bitcoin, nur Privatvermögen. Kein DeFi, keine anderen Coins, kein gewerblicher Handel.

## Mitmachen

Fehlermeldungen und Vorschläge gern als Issue. Bitte keine echten Adressen, xpubs oder Transaktionsdaten in Issues posten.

## Lizenz

Copyright © 2026 tux4us

Dieses Programm ist freie Software: Du kannst es unter den Bedingungen der GNU General Public License, Version 3
oder (nach deiner Wahl) jeder späteren Version, weitergeben und/oder verändern. Es wird ohne jede Gewährleistung
bereitgestellt. Den vollständigen Text findest du in [LICENSE](LICENSE).

Enthaltene Schriften: Space Grotesk und Inter unter der SIL Open Font License 1.1 (siehe [`licenses/`](licenses/)).
Verwendete Bibliotheken behalten ihre eigenen Lizenzen (u. a. Apache 2.0 für AndroidX/Kotlin, MIT für Bouncy Castle, BSD-artig für SQLCipher).
