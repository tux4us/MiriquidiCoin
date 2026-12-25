# MiriquidiCoin

**Steuerliche Bitcoin-Portfolioverfolgung für Android und Linux (Kubuntu), nach deutschem Recht. Local-first, ohne Server, ohne Konto.**

MiriquidiCoin sammelt deine Bitcoin-Bewegungen aus Wallets und Börsen, rechnet Gewinne und Verluste nach FIFO je Wallet
und erstellt einen Steuerreport für die Anlage SO. Alle Daten bleiben verschlüsselt auf deinem Gerät.

> ⚠️ **Keine Steuerberatung.** MiriquidiCoin ist ein privates Hilfswerkzeug. Die Berechnungen beruhen auf eigenen
> Annahmen zur Auslegung des BMF-Schreibens vom 06.03.2025 und können fehlerhaft oder unvollständig sein.
> Prüfe alle Werte selbst oder lass sie von einer Steuerberaterin oder einem Steuerberater prüfen, bevor du sie
> in deiner Steuererklärung verwendest. Es wird keine Haftung übernommen (siehe [LICENSE](LICENSE)).

- **Version:** 0.4.0 (in Entwicklung; einzige Stelle für beide Apps: `mq.versionName`/`mq.versionCode` in `gradle.properties`)
- **Package:** `io.github.tux4us.miriquidicoin`
- **Android:** ab Android 10 (minSdk 29), targetSdk 36, compileSdk 37.2
- **Desktop:** deb-Paket für Kubuntu/Ubuntu ab 24.04 (amd64), gleiche Oberfläche und Funktionen (siehe [Desktop-App](#desktop-app-kubuntu))
- **Lizenz:** GPL-3.0-or-later

## Funktionen

**Steuerberechnung (Deutschland)**
- FIFO-Verbrauchsfolge getrennt je Wallet bzw. Konto; Transfers zwischen eigenen Wallets sind steuerneutral, das Anschaffungsdatum zieht mit um
- Haltefrist nach § 23 EStG kalendertäglich (Europe/Berlin): Verkauf nach mehr als einem Jahr steuerfrei
- Freigrenzen: § 23 EStG 600 € bis 2023, 1.000 € ab 2024; § 22 Nr. 3 EStG 256 €
- Verlustverrechnung innerhalb § 23, Hinweis auf Verlustvortrag
- Regelwerk je Anschaffungszeitraum, vorbereitet für die diskutierte Reform 2027 (Abgeltungsteuer statt Haltefrist; nur Entwurf, standardmäßig aus)
- Lightning-Zahlungen und in BTC gezahlte Gebühren als Veräußerung zum Tageskurs
- Prüfliste für offene Punkte (ungedeckte Abgänge, Eingänge unklarer Herkunft, Transfer-Vorschläge) mit Umklassifizieren, Sammel-Einstufung je Konto, „Alle bestätigen“, Ablehnen und Lösen von Verknüpfungen sowie „Als geprüft markieren“ (zurücknehmbar)
- Steuerreport als PDF (Zusammenfassung Anlage SO plus Anhang je Veräußerung) und CSV

**Datenquellen (nur Bitcoin)**
- Hardware-Wallets wie BitBox per zpub/ypub/xpub (auch Taproot), watch-only. Adressen werden lokal abgeleitet und über eine Esplora-API abgefragt (Standard mempool.space, eigener Server einstellbar)
- Coinbase per Read-only-API-Schlüssel (CDP, ECDSA) oder Transaktions-CSV
- Wallet of Satoshi per CSV (On-chain und Lightning)
- Pocket per CSV (Format type/date/reference/price/cost/fee/value; Komma, Semikolon oder Tab). Auszahlungen werden mit den BitBox-Eingängen verknüpft
- BTC/EUR-Tageskurse von Bitstamp (steuerlich stetige Quelle); nur fehlende und die letzten Tage werden nachgeladen, mit Wiederholung bei Zeitüberschreitung, HTTP 429 und 5xx
- Aktueller Kurs automatisch beim Öffnen und bei Rückkehr in die App (wenn älter als 10 Minuten); fällt Bitstamp aus, ersatzweise Kraken oder Coinbase (nur Anzeigekurs). Stand und Quelle stehen unter dem Gesamtwert, Tippen aktualisiert
- Automatische Erkennung von Transfers zwischen eigenen Konten: gleicher Tx-Hash oder eindeutiger exakter Betrag (auch Betrag minus Netzwerkgebühr) innerhalb von 72 h wird sofort verknüpft; unsichere Treffer erscheinen als Vorschlag

**Portfolio-Chart (Startseite, je Profil)**
- Gesamtportfolio oder einzelne Wallets/Konten (Auswahl oberhalb des Charts)
- Zeiträume 1T, 1W, 1M, 3M, 1J, Alles; 1T mit Bitstamp-Stundenkursen (nur bei Bedarf abgerufen, nicht gespeichert, nicht steuerrelevant)
- Modi: Wert (Marktwert und FIFO-Einstandswert), G/V (unrealisiert, grün/rot um die Nulllinie), BTC (Bestand)
- Punkte für Käufe, Verkäufe/Zahlungen und unverknüpfte Ein-/Ausgänge, abschaltbar; in der Wallet-Ansicht auch Transfers zwischen eigenen Konten
- Wischen über den Chart zeigt Datum, Werte und die Ereignisse des Tages; Tippen hält den Punkt fest
- Bestand und Einstand stammen aus derselben FIFO-Engine wie der Steuerreport, Marktwert aus den gespeicherten Bitstamp-Tageskursen

**Sicherheit und Komfort**
- Getrennte Profile für mehrere Personen, jedes mit eigener verschlüsselter Datenbank
- Nextcloud-Synchronisation der Profile zwischen Geräten, Ende-zu-Ende-verschlüsselt (siehe unten)
- Backup als passwortverschlüsselte Datei (`.mqcbak`, Argon2id + AES-256-GCM), manuell oder automatisch in einen Ordner deiner Wahl (z. B. Nextcloud)
- Hintergrund-Sync (optional, auf Wunsch nur im WLAN)
- App-Sperre per Fingerabdruck, Gesicht oder Geräte-PIN; Bildschirmschutz gegen Screenshots
- Tor über Orbot (SOCKS-Proxy), auch für .onion-Server
- Dunkles Glas-Design
- Buy-Me-a-Coffee-Hinweis einmalig je neuer Version, also wenn sich versionName oder versionCode ändert (nicht bei Erstinstallation und nicht bei Neuinstallation derselben Version) und dauerhaft unter „Mehr“ → Unterstützen; der Link öffnet nur auf Tippen den Browser

## Datenschutz

- **Kein Server, kein Konto, kein Tracking, keine Analytics.** Es gibt keinen MiriquidiCoin-Server.
- Alle Daten liegen lokal in einer SQLCipher-Datenbank (AES-256). Der Schlüssel ist zufällig und durch den Android Keystore geschützt, auf dem Desktop durch KWallet.
- Android-Cloud-Backups sind deaktiviert, damit keine unverschlüsselten Kopien das Gerät verlassen.
- Netzwerkzugriffe gibt es nur, wenn du einen Abgleich startest oder den Hintergrund-Sync einschaltest:

| Dienst | Sieht | Sieht nicht |
|---|---|---|
| Esplora-Server (mempool.space oder eigener) | einzelne abgeleitete Adressen, deine IP-Adresse | die zpub |
| Bitstamp | Datumsbereiche für Kurse, deine IP-Adresse | Adressen, Bestände |
| Coinbase | deinen Read-only-Schlüssel (kennt deine Daten ohnehin) | andere Wallets |
| Deine Nextcloud (nur wenn Sync eingeschaltet) | Anzahl der Profile und Geräte (zufällige IDs), Dateigrößen, Zeitpunkte der Syncs | Namen, Beträge, Adressen, xpubs, Transaktionen |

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
  cloud/     Nextcloud-Sync: WebDAV-Client, Ende-zu-Ende-Verschlüsselung, zeilenweises Zusammenführen (HLC, Tombstones)
shared/ Gemeinsam für Android und Desktop (Compose Multiplatform, Material 3)
  commonMain/   ui/ (Theme, Screens), data/ (Room, Profile, Backup, Repository, Nextcloud-Sync), jobs/, report/ (PDF),
                platform/ (Schnittstellen für alles, was je System anders ist)
  androidMain/  Schriften, Icons, Dateiauswahl, PDF-Ausgabe für Android
  desktopMain/  verschlüsselter SQLite-Treiber (SQLCipher-Format), Dateidialoge (KDE), PDF-Ausgabe (PDFBox)
app/    Android: Activity, Keystore, App-Sperre (Biometrie), WorkManager
desktop/ Kubuntu: Fenster, KWallet, App-Passwort, systemd-Timer, deb-Paket (Vorlagen in packaging/)
```

## Nextcloud-Synchronisation

Profile lassen sich über die eigene Nextcloud zwischen mehreren Geräten abgleichen, z. B. im Haushalt. Es gibt keinen
MiriquidiCoin-Server; die App spricht direkt per WebDAV mit deiner Nextcloud.

**Sicherheit**
- Ende-zu-Ende-verschlüsselt: Jedes Profil hat ein eigenes Sync-Passwort. Daraus entsteht per Argon2id ein Schlüssel,
  mit dem alle Dateien vor dem Upload mit AES-256-GCM verschlüsselt werden. Die Nextcloud sieht nur Chiffrat und zufällige IDs.
- Anmeldung mit einem Nextcloud-**App-Passwort** (Persönliche Einstellungen → Sicherheit), nie mit dem Login-Passwort.
  App-Passwort und Sync-Schlüssel liegen Keystore-verschlüsselt auf dem Gerät.
- Nicht synchronisiert werden: Coinbase-API-Schlüssel, die Markierung „Beispieldaten“ und welches Profil „Ich“ ist.

**„Ich“ und mehrere Personen**

„Ich“ ist keine Eigenschaft eines Profils, sondern eine Einstellung des Geräts. Jedes Profil hat eine zufällige,
weltweit eindeutige Sync-ID; synchronisiert wird über diese ID. Name und „Ich“-Markierung bleiben lokal.

| | Gerät 1 (Anna) | Gerät 2 (Ben) |
|---|---|---|
| Profil Anna (Sync-ID 7f3a…) | „Ich“ | „Anna“ |
| Profil Ben (Sync-ID c21e…) | „Ben“ | „Ich“ |

So einrichten:
1. Eine Person legt in Nextcloud einen Ordner an (z. B. `MiriquidiCoin`) und teilt ihn mit der anderen Person mit Bearbeitungsrecht.
2. Auf jedem Gerät: **Mehr → Synchronisation**, eigene Nextcloud-Adresse, eigenen Benutzernamen, App-Passwort und den geteilten Ordner eintragen.
3. Gerät 1: Annas Profil wählen → **Profil hochladen**, Name „Anna“, Sync-Passwort festlegen. Gerät 2 macht dasselbe mit Bens Profil.
4. Gerät 1: **Profil von der Nextcloud holen**, Bens Sync-Passwort eingeben, „Ben“ wählen und als neues Profil anlegen
   oder mit dem schon vorhandenen lokalen Profil „Ben“ zusammenführen. Gerät 2 entsprechend mit Annas Profil.
5. Mit **Das bin ich** markiert jedes Gerät sein eigenes Profil.

Wer das Sync-Passwort eines Profils kennt, kann es lesen und ändern. Gleiches Passwort für beide Profile ist bequem;
getrennte Passwörter halten die Profile getrennt (z. B. wenn Ben Annas Daten nicht sehen soll).

**Gleichzeitige Änderungen**

Jedes Gerät schreibt nur seine eigene Datei `<Sync-ID>/state-<Geräte-ID>.mqcs` mit dem kompletten Stand des Profils;
es gibt daher keine Schreibkonflikte auf der Nextcloud. Beim Abgleich wird zeilenweise zusammengeführt: Jede Zeile
(Ereignis, Konto, Korrektur, Kurs, Einstellung) trägt einen Zeitstempel (Hybrid Logical Clock); die neuere Änderung
gewinnt, Löschungen werden als Tombstones weitergegeben. Neue Einträge auf zwei Geräten gehen nie verloren. Nur wenn
derselbe Eintrag auf zwei Geräten unterschiedlich geändert wurde, gewinnt die zuletzt synchronisierte Änderung.

Grenzen: Ändert sich das Sync-Passwort, müssen sich alle Geräte neu verbinden (noch keine Funktion zum Ändern).
Geht die Uhr eines Geräts stark vor, gewinnen dessen Änderungen. Selbstsignierte Zertifikate und `http://` werden nicht unterstützt.
Wird ein Backup in ein verbundenes Profil eingespielt, hat beim nächsten Sync der Stand der Nextcloud Vorrang; es wird nichts auf anderen Geräten gelöscht.

## Desktop-App (Kubuntu)

Installieren oder aktualisieren (löst Abhängigkeiten mit auf, ein eigenes Java ist im Paket enthalten):

```bash
sudo apt install ./miriquidicoin_0.4.0_amd64.deb
```

Entfernen mit `sudo apt remove miriquidicoin`. Deine Daten in `~/.local/share/miriquidicoin` bleiben dabei erhalten.

**Daten vom Telefon übernehmen:** auf dem Telefon das Profil unter **Mehr → Synchronisation** hochladen (falls noch nicht geschehen),
am Rechner dieselbe Nextcloud mit eigenem App-Passwort eintragen und **Profil von der Nextcloud holen** wählen.
Der Coinbase-API-Schlüssel wird nie synchronisiert und muss nur eingetragen werden, wenn auch der Rechner Coinbase abfragen soll.

**Unterschiede zu Android**
- Der Datenbankschlüssel liegt in KWallet. Beim ersten Start fragt KDE, ob die Brieftasche geöffnet werden darf.
  Ohne KWallet lässt sich ein App-Passwort festlegen; es wird dann bei jedem Start abgefragt.
- App-Sperre per Passwort statt Fingerabdruck. Einen Schutz gegen Bildschirmfotos gibt es unter Linux nicht.
- Hintergrund-Sync und automatisches Backup laufen bei geschlossenem Fenster über einen systemd-Timer des Benutzers
  (`systemctl --user status miriquidicoin.timer`). Er wird nur angelegt, wenn eine Automatik eingeschaltet ist. Beim Betrieb mit App-Passwort laufen sie nur bei offenem Fenster.
  Vor dem Deinstallieren die Automatik ausschalten, dann wird auch der Timer entfernt.
- Es läuft immer nur ein Fenster gleichzeitig.

Paket selbst bauen (JDK 17 oder neuer mit `jpackage`, dazu `fakeroot`; am besten auf der ältesten Zielversion, also 24.04):

```bash
./gradlew :desktop:run                # direkt starten
./gradlew :desktop:test               # Desktop-Tests
./gradlew :desktop:packageDeb         # Ergebnis: desktop/build/compose/binaries/main/deb/
```

Enthält das JDK kein `jpackage` (z. B. das JBR aus Android Studio), ein vollständiges angeben:
`sudo apt install openjdk-21-jdk fakeroot`, dann `./gradlew :desktop:packageDeb -Porg.gradle.java.home=/usr/lib/jvm/java-21-openjdk-amd64`.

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

**Löschen**
- Profil samt allen Werten: Profil unter **Mehr → Profile** auswählen → **Profil „…“ löschen**. Entfernt Datenbank, Schlüssel,
  Coinbase-Schlüssel und Sync-Daten auf diesem Gerät, optional auch die Sync-Datei des Geräts auf der Nextcloud.
  Das letzte verbliebene Profil lässt sich nicht löschen.
- Beispielprofil: zuerst ein eigenes Profil anlegen, dann das Beispielprofil auswählen und wie oben löschen.
- Einzelne Quelle: **Mehr → Quellen verwalten** → bei der Quelle **Quelle löschen**. Ihre Transaktionen, Rohdaten, Korrekturen
  und Transfer-Verknüpfungen werden mitgelöscht, FIFO und Steuerreport neu berechnet. Bei verbundenen Profilen geht die Löschung per Sync an die anderen Geräte.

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
- Pocket-CSV ist mit einer echten Datei geprüft (cost.amount ohne Gebühr, fee.amount als Anschaffungsnebenkosten). Coinbase-CSV und die Abbildung der Coinbase-API-Typen sind noch nicht mit echten Daten geprüft; bei Coinbase-Auszahlungen gilt: amount enthält die Netzwerkgebühr.
- Öffentliche Esplora-Server wie mempool.space begrenzen die Abfragen (HTTP 429). Die App fragt deshalb langsam ab, wiederholt mit Pause und lädt bei weiteren Syncs nur Adressen mit neuen Transaktionen. Der erste Sync einer Wallet kann einige Minuten dauern; ein eigener Esplora-Server (Quellen → Esplora-Server) umgeht die Begrenzung.
- „Unable to resolve host mempool.space“ heißt: Der Name wird nicht aufgelöst. Häufigste Ursache ist ein DNS-Blocker (Pi-hole, Blocklisten auf dem Gerät, Private DNS), der mempool.space sperrt. Abhilfe: mempool.space (und ggf. blockstream.info) dort freigeben, einen eigenen Esplora-Server eintragen oder unter Quellen einen Ausweichserver setzen.
- Nur Bitcoin, nur Privatvermögen. Kein DeFi, keine anderen Coins, kein gewerblicher Handel.

## Mitmachen

Fehlermeldungen und Vorschläge gern als Issue. Bitte keine echten Adressen, xpubs oder Transaktionsdaten in Issues posten.

## Lizenz

Copyright © 2026 tux4us

Dieses Programm ist freie Software: Du kannst es unter den Bedingungen der GNU General Public License, Version 3
oder (nach deiner Wahl) jeder späteren Version, weitergeben und/oder verändern. Es wird ohne jede Gewährleistung
bereitgestellt. Den vollständigen Text findest du in [LICENSE](LICENSE).

Enthaltene Schriften: Space Grotesk und Inter unter der SIL Open Font License 1.1 (siehe [`licenses/`](licenses/)).
Verwendete Bibliotheken behalten ihre eigenen Lizenzen (u. a. Apache 2.0 für AndroidX/Kotlin, MIT für Bouncy Castle, BSD-artig für SQLCipher; Desktop: Apache 2.0 für Compose Multiplatform, PDFBox und sqlite-jdbc, MIT für dbus-java).
