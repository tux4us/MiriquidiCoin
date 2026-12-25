package io.github.tux4us.miriquidicoin.data.db

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey
import kotlinx.serialization.Serializable

/*
 * Tabellen nach Architekturkonzept v0.1. Gesichert (Backup) werden nur Stamm-, Roh- und Korrekturdaten;
 * Lots und Disposals berechnet die Engine aus :core jederzeit neu.
 * Beträge: Satoshi als Long, EUR als String (BigDecimal), nie Double.
 */

@Serializable
@Entity(tableName = "account")
data class AccountEntity(
    @PrimaryKey val id: String,
    val label: String,
    val type: String,
    val source: String,
    val xpub: String? = null,
)

@Serializable
@Entity(tableName = "tx_event", indices = [Index("accountId"), Index("timestampMs"), Index(value = ["externalId"], unique = true)])
data class TxEventEntity(
    @PrimaryKey val id: String,
    val accountId: String,
    val timestampMs: Long,
    val type: String,
    val amountSats: Long,
    val eurValue: String? = null,
    val feeSats: Long = 0,
    val feeEur: String = "0",
    val network: String,
    val txHash: String? = null,
    val externalId: String? = null,
    val note: String? = null,
)

@Serializable
@Entity(tableName = "transfer_link", primaryKeys = ["outEventId", "inEventId"])
data class TransferLinkEntity(
    val outEventId: String,
    val inEventId: String,
    val confidence: Double,
    val confirmedByUser: Boolean,
)

@Serializable
@Entity(tableName = "price_point")
data class PricePointEntity(
    /** ISO-Datum yyyy-MM-dd (Europe/Berlin). */
    @PrimaryKey val date: String,
    val eurPerBtc: String,
    val source: String,
)

@Serializable
@Entity(tableName = "raw_record", indices = [Index("accountId")])
data class RawRecordEntity(
    @PrimaryKey val id: String,
    val accountId: String,
    val source: String,
    val payload: String,
    val fetchedAtMs: Long,
)

@Serializable
@Entity(tableName = "user_override", indices = [Index("eventId")])
data class UserOverrideEntity(
    @PrimaryKey val id: String,
    val eventId: String,
    val field: String,
    val newValue: String,
    val reason: String,
    val createdAtMs: Long,
)

@Serializable
@Entity(tableName = "setting")
data class SettingEntity(
    @PrimaryKey val key: String,
    val value: String,
)

/**
 * Sync-Metadaten je Zeile (seit Schema 2): Versionsstempel (HLC), Tombstone und Fingerabdruck des Inhalts.
 * Gerätelokal, nicht im Backup. Damit erkennt die Nextcloud-Synchronisation Änderungen, ohne dass jeder
 * Schreibzugriff der App angepasst werden muss.
 */
@Entity(tableName = "sync_meta", primaryKeys = ["tbl", "rowKey"])
data class SyncMetaEntity(
    val tbl: String,
    val rowKey: String,
    val hlc: String,
    val deleted: Boolean,
    val hash: String,
)
