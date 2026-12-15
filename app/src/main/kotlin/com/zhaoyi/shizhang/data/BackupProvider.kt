package com.zhaoyi.shizhang.data

interface BackupProvider {
    suspend fun test(logFailure: Boolean = true): Result<Unit>
    suspend fun ensureDir(dir: String): Result<Unit>
    suspend fun upload(dir: String, name: String, content: String, digest: String): Result<String>
    suspend fun download(dir: String, name: String): Result<String>
    suspend fun delete(dir: String, name: String): Result<Unit>
    suspend fun list(dir: String): Result<List<WebDavClient.RemoteFile>>
}
