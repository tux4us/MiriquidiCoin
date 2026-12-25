package io.github.tux4us.miriquidicoin.data.db

import androidx.room.withTransaction

actual suspend fun AppDatabase.inTransaction(block: suspend () -> Unit) = withTransaction { block() }
