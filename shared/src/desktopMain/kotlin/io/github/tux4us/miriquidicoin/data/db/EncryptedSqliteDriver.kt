package io.github.tux4us.miriquidicoin.data.db

import androidx.room.Room
import androidx.room.immediateTransaction
import androidx.room.useWriterConnection
import androidx.sqlite.SQLITE_DATA_BLOB
import androidx.sqlite.SQLITE_DATA_FLOAT
import androidx.sqlite.SQLITE_DATA_INTEGER
import androidx.sqlite.SQLITE_DATA_NULL
import androidx.sqlite.SQLITE_DATA_TEXT
import androidx.sqlite.SQLiteConnection
import androidx.sqlite.SQLiteDriver
import androidx.sqlite.SQLiteStatement
import androidx.sqlite.throwSQLiteException
import kotlinx.coroutines.Dispatchers
import org.sqlite.SQLiteException
import org.sqlite.mc.SQLiteMCSqlCipherConfig
import java.io.File
import java.sql.Connection
import java.sql.DriverManager
import java.sql.PreparedStatement
import java.sql.ResultSet
import java.sql.Types

actual suspend fun AppDatabase.inTransaction(block: suspend () -> Unit) =
    useWriterConnection { it.immediateTransaction { block() } }

/** Verschlüsselte Datenbank auf dem Desktop (SQLCipher-4-Format wie unter Android). */
fun openDesktopDatabase(file: File, passphrase: ByteArray): AppDatabase =
    Room.databaseBuilder<AppDatabase>(file.path)
        .setDriver(EncryptedSqliteDriver(passphrase.copyOf()))
        .setQueryCoroutineContext(Dispatchers.IO)
        .build()

/** Verbindet Room mit sqlite-jdbc-crypt. [key] ist der rohe 256-Bit-Schlüssel (keine Passwortableitung nötig). */
class EncryptedSqliteDriver(key: ByteArray) : SQLiteDriver {
    private val hexKey = key.joinToString("") { "%02x".format(it) }.also { require(key.size == 32) }

    override fun open(fileName: String): SQLiteConnection {
        val config = SQLiteMCSqlCipherConfig.getV4Defaults().withHexKey(hexKey).build()
        config.setBusyTimeout(10_000)
        return translate { JdbcConnection(DriverManager.getConnection("jdbc:sqlite:$fileName", config.toProperties())) }
    }
}

/** Room erkennt z. B. Schlüsselkonflikte beim Upsert nur an der androidx-Ausnahme. */
private inline fun <T> translate(block: () -> T): T =
    try { block() } catch (e: SQLiteException) { throwSQLiteException(e.resultCode.code, e.message) }

private class JdbcConnection(private val c: Connection) : SQLiteConnection {
    /** Room steuert Transaktionen über SQL (BEGIN/COMMIT/ROLLBACK); JDBC bleibt im Autocommit-Modus. */
    var transactionOpen = false

    override fun inTransaction() = transactionOpen
    override fun prepare(sql: String): SQLiteStatement = translate { JdbcStatement(this, c.prepareStatement(sql), sql) }
    override fun close() = c.close()
}

private class JdbcStatement(private val conn: JdbcConnection, private val s: PreparedStatement, sql: String) : SQLiteStatement {
    private var rows: ResultSet? = null
    private var executed = false
    // Gleich beim Vorbereiten lesen: Nach dem Ende der Ergebnismenge liefert JDBC keine Spalten mehr
    private val columns: List<String> =
        runCatching { s.metaData.let { m -> (1..m.columnCount).map(m::getColumnName) } }.getOrDefault(emptyList())
    private val opens: Boolean
    private val closes: Boolean

    init {
        val words = sql.trim().trimEnd(';').uppercase().split(Regex("\\s+"), limit = 4)
        opens = words[0] == "BEGIN"
        closes = words[0] == "COMMIT" || words[0] == "END" || (words[0] == "ROLLBACK" && "TO" !in words)
    }

    override fun step(): Boolean = translate {
        if (!executed) {
            executed = true
            rows = if (s.execute()) s.resultSet else null
            if (opens) conn.transactionOpen = true
            if (closes) conn.transactionOpen = false
        }
        rows?.next() ?: false
    }

    override fun reset() { rows?.close(); rows = null; executed = false }
    override fun clearBindings() = s.clearParameters()
    override fun close() = s.close()

    override fun bindBlob(index: Int, value: ByteArray) = s.setBytes(index, value)
    override fun bindDouble(index: Int, value: Double) = s.setDouble(index, value)
    override fun bindLong(index: Int, value: Long) = s.setLong(index, value)
    override fun bindText(index: Int, value: String) = s.setString(index, value)
    override fun bindNull(index: Int) = s.setNull(index, Types.NULL)

    private val row get() = rows ?: error("Keine Zeile")
    override fun getBlob(index: Int): ByteArray = row.getBytes(index + 1)
    override fun getDouble(index: Int) = row.getDouble(index + 1)
    override fun getLong(index: Int) = row.getLong(index + 1)
    override fun getText(index: Int): String = row.getString(index + 1)
    override fun isNull(index: Int) = row.getObject(index + 1) == null
    override fun getColumnCount() = columns.size
    override fun getColumnName(index: Int) = columns[index]
    override fun getColumnType(index: Int) = when (row.getObject(index + 1)) {
        null -> SQLITE_DATA_NULL
        is Int, is Long -> SQLITE_DATA_INTEGER
        is Float, is Double -> SQLITE_DATA_FLOAT
        is ByteArray -> SQLITE_DATA_BLOB
        else -> SQLITE_DATA_TEXT
    }
}
