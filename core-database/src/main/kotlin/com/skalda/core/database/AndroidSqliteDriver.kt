package com.skalda.core.database

import android.database.Cursor
import io.requery.android.database.sqlite.SQLiteDatabase
import java.io.File

class AndroidSqliteDriver(dbPath: String) : SkaldaSqlDriver {
    private val db: SQLiteDatabase

    init {
        File(dbPath).parentFile?.mkdirs()
        db = SQLiteDatabase.openOrCreateDatabase(dbPath, null)
        db.enableWriteAheadLogging()
        db.setForeignKeyConstraintsEnabled(true)
        db.rawQuery("PRAGMA busy_timeout=5000", null).use { it.moveToFirst() }
    }

    override fun exec(sql: String, args: Array<Any?>) {
        val trimmed = sql.trimStart()
        val isRowReturningPragma = trimmed.startsWith("PRAGMA", ignoreCase = true) &&
            !Regex("^PRAGMA\\s+user_version\\s*=\\s*\\d+", RegexOption.IGNORE_CASE).containsMatchIn(trimmed)
        if (isRowReturningPragma) {
            val strArgs = if (args.isEmpty()) null else Array(args.size) { i -> args[i]?.toString() }
            db.rawQuery(sql, strArgs).use { it.moveToFirst() }
            return
        }
        if (args.isEmpty()) {
            db.execSQL(sql)
        } else {
            db.execSQL(sql, args)
        }
    }

    override fun <T> query(sql: String, args: Array<Any?>, mapper: (SqlRow) -> T): List<T> {
        val strArgs = Array(args.size) { i -> args[i]?.toString() }
        val result = mutableListOf<T>()
        db.rawQuery(sql, strArgs).use { cursor ->
            val row = CursorRow(cursor)
            while (cursor.moveToNext()) {
                result.add(mapper(row))
            }
        }
        return result
    }

    override fun scalarLong(sql: String, args: Array<Any?>): Long? =
        query(sql, args) { if (it.isNull(0)) null else it.getLong(0) }.firstOrNull()

    override fun scalarString(sql: String, args: Array<Any?>): String? =
        query(sql, args) { it.getString(0) }.firstOrNull()

    override fun <T> inTransaction(block: () -> T): T {
        db.beginTransactionNonExclusive()
        return try {
            val res = block()
            db.setTransactionSuccessful()
            res
        } finally {
            db.endTransaction()
        }
    }

    override fun checkpointWalTruncate() {
        db.rawQuery("PRAGMA wal_checkpoint(TRUNCATE)", null).use { it.moveToFirst() }
    }

    override fun vacuumInto(destPath: String) {
        File(destPath).delete()
        db.execSQL("VACUUM INTO ?", arrayOf<Any?>(destPath))
    }

    override fun close() {
        db.close()
    }

    private class CursorRow(private val c: Cursor) : SqlRow {
        override fun getString(index: Int): String? = if (c.isNull(index)) null else c.getString(index)
        override fun getLong(index: Int): Long = c.getLong(index)
        override fun getDouble(index: Int): Double = c.getDouble(index)
        override fun getBlob(index: Int): ByteArray? = if (c.isNull(index)) null else c.getBlob(index)
        override fun isNull(index: Int): Boolean = c.isNull(index)
    }
}
