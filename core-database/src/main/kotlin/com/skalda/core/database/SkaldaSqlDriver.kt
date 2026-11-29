package com.skalda.core.database

import java.io.Closeable

interface SqlRow {
    fun getString(index: Int): String?
    fun getLong(index: Int): Long
    fun getDouble(index: Int): Double
    fun getBlob(index: Int): ByteArray?
    fun isNull(index: Int): Boolean
}

interface SkaldaSqlDriver : Closeable {
    fun exec(sql: String, args: Array<Any?> = emptyArray())
    fun <T> query(sql: String, args: Array<Any?> = emptyArray(), mapper: (SqlRow) -> T): List<T>
    fun scalarLong(sql: String, args: Array<Any?> = emptyArray()): Long?
    fun scalarString(sql: String, args: Array<Any?> = emptyArray()): String?
    fun <T> inTransaction(block: () -> T): T
    fun checkpointWalTruncate()
    fun vacuumInto(destPath: String)
}
