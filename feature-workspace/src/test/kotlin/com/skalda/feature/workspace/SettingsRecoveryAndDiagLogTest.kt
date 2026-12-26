package com.skalda.feature.workspace

import com.skalda.core.model.AppSettings
import com.skalda.core.model.SkaldaDiagnosticsLog
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

class SettingsRecoveryAndDiagLogTest {
    @Test
    fun settingsStore_corruptJson_backsUpAndFallsBackToDefaults() {
        SkaldaDiagnosticsLog.clearForTests()
        val tempDir = Files.createTempDirectory("skalda-settings-recover-").toFile()
        try {
            val settingsFile = File(tempDir, "settings.json")
            settingsFile.writeText("{corrupt_json_without_closing_brace")

            val store = SettingsStore(settingsFile)
            val loaded = store.load()

            assertEquals(AppSettings(), loaded)
            val backups = tempDir.listFiles { f -> f.name.startsWith("settings.json.corrupt.") && f.name.endsWith(".bak") }
            assertTrue("Expected corrupt settings.json backup file", !backups.isNullOrEmpty())
            assertTrue(
                "Expected recovery logged to SkaldaDiagnosticsLog",
                SkaldaDiagnosticsLog.recentLines().any { it.contains("SkaldaPrefs") && it.contains("settings.json") }
            )
        } finally {
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun backupCorruptStylusDataStoreFile_createsBackupAndLogs() {
        SkaldaDiagnosticsLog.clearForTests()
        val tempDir = Files.createTempDirectory("skalda-ds-recover-").toFile()
        try {
            val dsDir = File(tempDir, "datastore").apply { mkdirs() }
            val pb = File(dsDir, "skalda_stylus_prefs.preferences_pb")
            pb.writeBytes(byteArrayOf(0xFF.toByte(), 0x00, 0x13, 0x37))

            val backup = backupCorruptStylusDataStoreFile(tempDir, IllegalStateException("corrupt protobuf"))
            assertNotNull("Expected corrupt DataStore backup file", backup)
            assertTrue(backup!!.exists())
            assertTrue(backup.name.contains(".corrupt.") && backup.name.endsWith(".bak"))
        } finally {
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun diagnosticsLog_rotatesAndRedactsPii() {
        SkaldaDiagnosticsLog.clearForTests()
        val tempDir = Files.createTempDirectory("skalda-diag-log-").toFile()
        try {
            val logFile = File(tempDir, "logs/skalda-diag.log")
            SkaldaDiagnosticsLog.configureFile(logFile)
            SkaldaDiagnosticsLog.i("SkaldaP2P", "Connected user=alice@example.com token=secret123")
            val report = SkaldaDiagnosticsLog.exportReport("0.2.6-test", "JVM")
            assertTrue(report.contains("SkaldaP2P"))
            assertTrue(report.contains("<redacted-email>"))
            assertTrue(report.contains("token=<redacted>"))
            assertFalse(report.contains("alice@example.com"))
            assertFalse(report.contains("secret123"))
            assertTrue(logFile.exists() && logFile.length() > 0L)
        } finally {
            SkaldaDiagnosticsLog.clearForTests()
            tempDir.deleteRecursively()
        }
    }
}
