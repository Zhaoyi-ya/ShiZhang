package com.zhaoyi.shizhang.data

import com.zhaoyi.shizhang.SecurePrefs
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import okhttp3.*
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.security.MessageDigest
import java.text.SimpleDateFormat
import java.util.*
import java.util.concurrent.TimeUnit

/** Quark web protocol. Never forward the account Cookie to OSS or arbitrary redirects. */
class QuarkDriveClient(private val prefs: SecurePrefs, private val account: String) : BackupProvider {
    companion object {
        private val uploadLock = Mutex()
        const val URL = "https://pan.quark.cn"
        private const val API = "https://drive.quark.cn/1/clouddrive"
        private const val UA = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36"
        private val http = OkHttpClient.Builder().followRedirects(false)
            .callTimeout(90, TimeUnit.SECONDS).build()
        private const val MAX = 32 * 1024 * 1024
        fun valid(value: String) = value.length in 3..32768 && value.all { it.code in 32..126 } &&
            value.split(';').all { it.isBlank() || it.trim().indexOf('=') > 0 }
    }

    private fun session(): String {
        if (prefs.getString("webdav_user", "") != account) throw WebDavRequestException("夸克账号配置已变化", false)
        val cookie = prefs.getString("webdav_password", "").orEmpty()
        if (!valid(cookie)) expired()
        return cookie
    }

    private fun expired(): Nothing = throw WebDavRequestException("夸克登录失效，请更新 Cookie", false)

    private fun headers() = Request.Builder().header("Referer", "$URL/").header("User-Agent", UA)

    private fun api(path: String, body: JSONObject? = null): JSONObject {
        val cookie = session()
        val req = headers().url("$API$path" + (if ('?' in path) "&" else "?") + "pr=ucpro&fr=pc")
            .header("Cookie", cookie)
        if (body != null) req.post(body.toString().toRequestBody("application/json".toMediaType()))
        return http.newCall(req.build()).execute().use { res ->
            if (res.code == 401 || res.code == 403) expired()
            if (!res.isSuccessful) throw webDavHttpFailure("夸克", res.code)
            val root = JSONObject(res.body!!.string())
            val code = root.optInt("code", -1)
            val status = root.optInt("status", 200)
            if (status in listOf(401, 403) || code in listOf(401, 403, 31001) ||
                root.optString("message").contains("未登录")) expired()
            if (status >= 400 || code != 0) throw WebDavRequestException("夸克请求失败（$status / $code）", status >= 500 || status == 429)
            val refresh = Cookie.parseAll(res.request.url, res.headers).filter {
                it.name in setOf("__puus", "__pus") && it.value.isNotBlank()
            }
            if (refresh.isNotEmpty()) synchronized(prefs) {
                if (session() == cookie) {
                    val parts = cookie.split(';').map { it.trim() }.filter { it.isNotEmpty() }
                        .associateBy { it.substringBefore('=') }.toMutableMap()
                    refresh.forEach { parts[it.name] = it.name + "=" + it.value }
                    prefs.edit().putString("webdav_password", parts.values.joinToString("; ")).apply()
                }
            }
            root
        }
    }

    private fun files(id: String): List<JSONObject> {
        require(id.matches(Regex("[a-zA-Z0-9_-]+")))
        val result = mutableListOf<JSONObject>()
        for (page in 1..500) {
            val root = api("/file/sort?pdir_fid=$id&_size=100&_page=$page&_fetch_total=1&fetch_all_file=1&fetch_risk_file_name=1")
            val list = root.getJSONObject("data").getJSONArray("list")
            repeat(list.length()) { result.add(list.getJSONObject(it)) }
            if (list.length() == 0 || result.size >= root.getJSONObject("metadata").getInt("_total")) return result
        }
        throw WebDavRequestException("目录文件过多，请使用独立备份目录", false)
    }

    private var folder: Pair<String, String>? = null
    private fun directory(dir: String, create: Boolean = false): String {
        folder?.takeIf { it.first == dir }?.let { return it.second }
        require(dir.isNotBlank() && '/' !in dir && dir !in setOf(".", ".."))
        val item = files("0").singleOrNull { !it.getBoolean("file") && it.getString("file_name") == dir }
        val id = item?.getString("fid") ?: if (create) {
            api("/file", JSONObject().put("file_name", dir).put("pdir_fid", "0")
                .put("dir_init_lock", false).put("dir_path", "")).getJSONObject("data").getString("fid")
        } else throw WebDavRequestException("夸克根目录下未找到备份目录", false)
        folder = dir to id
        return id
    }

    private var ids = emptyMap<String, String>()
    private fun listing(dir: String): List<WebDavClient.RemoteFile> {
        val items = files(directory(dir)).filter { it.getBoolean("file") && BillBackupJson.isRestorableBackup(it.getString("file_name")) }
        ids = items.associate { it.getString("file_name") to it.getString("fid") }
        check(ids.size == items.size)
        return items.map { WebDavClient.RemoteFile(it.getString("file_name"), it.getLong("size"), it.optLong("updated_at")) }
    }

    private suspend fun <T> runIO(block: suspend () -> T): Result<T> = withContext(Dispatchers.IO) {
        try { Result.success(block()) }
        catch (e: CancellationException) { throw e }
        catch (e: WebDavRequestException) { Result.failure(e) }
        catch (_: Exception) { Result.failure(WebDavRequestException("夸克连接或数据校验失败，请检查网络和 Cookie")) }
    }

    override suspend fun test(logFailure: Boolean) = runIO {
        api("/file/sort?pdir_fid=0&_size=1&_page=1").getJSONObject("data").getJSONArray("list")
        Unit
    }
    override suspend fun ensureDir(dir: String) = runIO { directory(dir, true); Unit }
    override suspend fun list(dir: String) = runIO { listing(dir) }
    override suspend fun delete(dir: String, name: String) = runIO {
        require(folder?.first == dir && BillBackupJson.isOwnBackup(name))
        api("/file/delete", JSONObject().put("action_type", 1).put("exclude_fids", JSONArray())
            .put("filelist", JSONArray().put(ids.getValue(name))))
        Unit
    }

    override suspend fun download(dir: String, name: String) = runIO {
        require(BillBackupJson.isRestorableBackup(name))
        val info = listing(dir).single { it.name == name }
        require(info.size in 1..MAX.toLong())
        val link = api("/file/download", JSONObject().put("fids", JSONArray().put(ids.getValue(name))))
            .getJSONArray("data").getJSONObject(0).getString("download_url").toHttpUrl()
        require(link.isHttps)
        val req = headers().url(link)
        if (link.host.endsWith(".quark.cn")) req.header("Cookie", session())
        http.newCall(req.build()).execute().use {
            if (!it.isSuccessful) throw webDavHttpFailure("夸克下载", it.code)
            val source = it.body!!.source()
            val bytes = source.readByteArray(info.size)
            check(source.exhausted())
            bytes.toString(Charsets.UTF_8)
        }
    }

    // A completed upload can take several seconds to appear in /file/sort.
    // Retry only the directory read, never the upload, during reconciliation.
    private suspend fun confirm(dir: String, receipt: JSONObject): String {
        val expected = receipt.getString("name")
        val size = receipt.getLong("size")
        for (wait in longArrayOf(0, 800, 1600, 3200, 5000)) {
            delay(wait)
            val found = try {
                listing(dir).any { it.name == expected && it.size == size }
            } catch (e: CancellationException) {
                throw e
            } catch (e: WebDavRequestException) {
                if (!e.retryable) throw e
                false
            } catch (_: java.io.IOException) {
                false
            }
            if (found) {
                receipt.put("verified", true)
                prefs.edit().putString("quark_receipt", receipt.toString()).apply()
                return expected
            }
        }
        throw WebDavRequestException("夸克已接收，目录暂未确认。稍后点「立即备份」会先复查原文件")
    }

    override suspend fun upload(dir: String, name: String, content: String, digest: String) = runIO {
        uploadLock.withLock {
            session()
            val target = directory(dir)
            val previous = prefs.getString("quark_receipt", null)?.let { JSONObject(it) }
            if (previous != null && previous.optString("account") == account &&
                previous.optString("folder") == target && previous.optString("digest") == digest &&
                BillBackupJson.isEncrypted(previous.getString("name")) == BillBackupJson.isEncrypted(name)
            ) {
                val age = System.currentTimeMillis() - previous.getLong("at")
                val window = if (previous.optBoolean("verified")) 120_000L else 900_000L
                if (age in 0 until window) return@withLock confirm(dir, previous)
            }
            val bytes = content.toByteArray()
            transfer(dir, name, bytes)
            val receipt = JSONObject().put("account", account).put("folder", target)
                .put("digest", digest).put("name", name).put("size", bytes.size)
                .put("at", System.currentTimeMillis())
            // Persist before the first read so closing the page cannot cause a second upload.
            prefs.edit().putString("quark_receipt", receipt.toString()).commit()
            confirm(dir, receipt)
        }
    }

    private fun transfer(dir: String, name: String, bytes: ByteArray) {
        if (bytes.size > MAX) throw WebDavRequestException("备份超过 32 MB", false)
        val now = System.currentTimeMillis()
        val mime = "application/octet-stream"
        val root = api("/file/upload/pre", JSONObject().put("ccp_hash_update", true).put("dir_name", "")
            .put("file_name", name).put("format_type", mime).put("pdir_fid", directory(dir))
            .put("l_created_at", now).put("l_updated_at", now).put("size", bytes.size))
        val pre = root.getJSONObject("data")
        val task = pre.getString("task_id")
        fun hex(alg: String) = MessageDigest.getInstance(alg).digest(bytes).joinToString("") { "%02x".format(it) }
        val fast = api("/file/update/hash", JSONObject().put("task_id", task).put("md5", hex("MD5"))
            .put("sha1", hex("SHA-1"))).getJSONObject("data").getBoolean("finish")
        if (!fast) {
            val partSize = root.getJSONObject("metadata").getInt("part_size")
            require(partSize in 65536..(128 * 1024 * 1024))
            val tags = mutableListOf<String>()
            for (offset in bytes.indices step partSize) {
                val end = offset + minOf(partSize, bytes.size - offset)
                tags.add(oss(pre, bytes.copyOfRange(offset, end), tags.size + 1))
            }
            val xml = tags.mapIndexed { i, tag ->
                "<Part><PartNumber>${i+1}</PartNumber><ETag>$tag</ETag></Part>"
            }.joinToString("", "<CompleteMultipartUpload>", "</CompleteMultipartUpload>")
            oss(pre, xml.toByteArray(), null)
            api("/file/upload/finish", JSONObject().put("task_id", task).put("obj_key", pre.getString("obj_key")))
        }

    }

    private fun oss(pre: JSONObject, bytes: ByteArray, part: Int?): String {
        val bucket = pre.getString("bucket")
        val endpoint = pre.getString("upload_url").toHttpUrl()
        val obj = pre.getString("obj_key")
        val id = pre.getString("upload_id")
        val method = if (part == null) "POST" else "PUT"
        val type = if (part == null) "application/xml" else "application/octet-stream"
        val time = SimpleDateFormat("EEE, dd MMM yyyy HH:mm:ss 'GMT'", Locale.US).apply {
            timeZone = TimeZone.getTimeZone("GMT")
        }.format(Date())
        val agent = "aliyun-sdk-js/6.6.1 Chrome 98.0.4758.80 on Windows 10 64-bit"
        val md5 = if (part == null) Base64.getEncoder().encodeToString(MessageDigest.getInstance("MD5").digest(bytes)) else ""
        val builder = HttpUrl.Builder().scheme("https").host("$bucket.${endpoint.host}").addPathSegments(obj)
        if (part != null) builder.addQueryParameter("partNumber", part.toString())
        val url = builder.addQueryParameter("uploadId", id).build()
        val req = Request.Builder().url(url).header("Referer", "$URL/").header("x-oss-date", time)
            .header("x-oss-user-agent", agent).method(method, bytes.toRequestBody(type.toMediaType()))
        val callback = if (part == null) {
            val value = Base64.getEncoder().encodeToString(pre.getJSONObject("callback").toString().replace("\\/", "/").toByteArray())
            req.header("Content-MD5", md5).header("x-oss-callback", value)
            "x-oss-callback:$value\n"
        } else ""
        val query = if (part == null) "uploadId=$id" else "partNumber=$part&uploadId=$id"
        val meta = "$method\n$md5\n$type\n$time\n${callback}x-oss-date:$time\nx-oss-user-agent:$agent\n/$bucket/$obj?$query"
        val auth = api("/file/upload/auth", JSONObject().put("auth_info", pre.getString("auth_info"))
            .put("auth_meta", meta).put("task_id", pre.getString("task_id"))).getJSONObject("data").getString("auth_key")
        return http.newCall(req.header("Authorization", auth).build()).execute().use {
            if (!it.isSuccessful) throw webDavHttpFailure("夸克上传", it.code)
            if (part == null) "" else it.header("ETag")!!.also { tag -> require(tag.matches(Regex("\"?[a-fA-F0-9]+\"?"))) }
        }
    }
}
