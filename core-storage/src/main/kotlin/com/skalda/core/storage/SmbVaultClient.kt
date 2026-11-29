package com.skalda.core.storage

import com.hierynomus.msdtyp.AccessMask
import com.hierynomus.mssmb2.SMB2CreateDisposition
import com.hierynomus.mssmb2.SMB2ShareAccess
import com.hierynomus.smbj.SMBClient
import com.hierynomus.smbj.auth.AuthenticationContext
import com.hierynomus.smbj.share.DiskShare
import java.io.File
import java.util.EnumSet

data class SmbConnectionConfig(
    val host: String,
    val shareName: String,
    val remoteSubPath: String = "",
    val domain: String = "",
    val username: String = "",
    val password: String = ""
)

data class SmbProbeResult(
    val reachable: Boolean,
    val canRead: Boolean,
    val canWrite: Boolean,
    val hasExistingVault: Boolean,
    val error: String? = null
)

/**
 * SMB2/SMB3 network share client using SMBJ (Apache-2.0) with `.skalda.lock` safety.
 */
class SmbVaultClient {
    fun probe(config: SmbConnectionConfig): SmbProbeResult {
        return try {
            SMBClient().use { client ->
                client.connect(config.host).use { conn ->
                    val auth = if (config.username.isBlank()) {
                        AuthenticationContext.anonymous()
                    } else {
                        AuthenticationContext(config.username, config.password.toCharArray(), config.domain)
                    }
                    val session = conn.authenticate(auth)
                    (session.connectShare(config.shareName) as DiskShare).use { share ->
                        val base = config.remoteSubPath.trim('/').replace('/', '\\')
                        val hasVault = share.fileExists(if (base.isEmpty()) "vault.json" else "$base\\vault.json")
                        val probeFile = if (base.isEmpty()) ".skalda_probe.tmp" else "$base\\.skalda_probe.tmp"
                        var canWrite = false
                        runCatching {
                            share.openFile(
                                probeFile,
                                EnumSet.of(AccessMask.GENERIC_WRITE),
                                null,
                                SMB2ShareAccess.ALL,
                                SMB2CreateDisposition.FILE_OVERWRITE_IF,
                                null
                            ).use { it.write("ok".toByteArray(), 0) }
                            share.rm(probeFile)
                            canWrite = true
                        }
                        SmbProbeResult(reachable = true, canRead = true, canWrite = canWrite, hasExistingVault = hasVault)
                    }
                }
            }
        } catch (e: Exception) {
            SmbProbeResult(reachable = false, canRead = false, canWrite = false, hasExistingVault = false, error = e.message)
        }
    }

    fun uploadVault(config: SmbConnectionConfig, localVaultRoot: File) {
        SMBClient().use { client ->
            client.connect(config.host).use { conn ->
                val auth = AuthenticationContext(config.username, config.password.toCharArray(), config.domain)
                val session = conn.authenticate(auth)
                (session.connectShare(config.shareName) as DiskShare).use { share ->
                    val base = config.remoteSubPath.trim('/').replace('/', '\\')
                    if (base.isNotEmpty() && !share.folderExists(base)) {
                        share.mkdir(base)
                    }
                    val lockPath = if (base.isEmpty()) ".skalda.lock" else "$base\\.skalda.lock"
                    share.openFile(
                        lockPath,
                        EnumSet.of(AccessMask.GENERIC_WRITE),
                        null,
                        SMB2ShareAccess.ALL,
                        SMB2CreateDisposition.FILE_OVERWRITE_IF,
                        null
                    ).use { it.write("locked-by-android".toByteArray(), 0) }

                    try {
                        for (name in listOf("skalda.db", "vault.json")) {
                            val localFile = File(localVaultRoot, name)
                            if (localFile.exists()) {
                                val remotePath = if (base.isEmpty()) name else "$base\\$name"
                                share.openFile(
                                    remotePath,
                                    EnumSet.of(AccessMask.GENERIC_WRITE),
                                    null,
                                    SMB2ShareAccess.ALL,
                                    SMB2CreateDisposition.FILE_OVERWRITE_IF,
                                    null
                                ).use { rf ->
                                    rf.outputStream.use { out -> localFile.inputStream().use { it.copyTo(out) } }
                                }
                            }
                        }
                    } finally {
                        runCatching { share.rm(lockPath) }
                    }
                }
            }
        }
    }
}
