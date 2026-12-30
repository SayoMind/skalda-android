package com.skalda.feature.workspace

import com.skalda.core.model.SessionState
import kotlinx.serialization.json.Json
import java.io.File

class SessionStateStore(private val sessionFile: File) {
    private val json = Json { ignoreUnknownKeys = true; prettyPrint = true }

    fun load(vaultId: String): SessionState {
        if (!sessionFile.exists()) return SessionState(vaultId = vaultId)
        return runCatching {
            json.decodeFromString<SessionState>(sessionFile.readText())
        }.getOrElse { SessionState(vaultId = vaultId) }
    }

    fun save(state: SessionState) {
        sessionFile.parentFile?.mkdirs()
        val tmp = File(sessionFile.parentFile, "${sessionFile.name}.tmp")
        tmp.writeText(json.encodeToString(state))
        java.nio.file.Files.move(tmp.toPath(), sessionFile.toPath(), java.nio.file.StandardCopyOption.ATOMIC_MOVE, java.nio.file.StandardCopyOption.REPLACE_EXISTING)
    }
}
