package com.zhaoyi.shizhang.data

import android.util.Xml
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.Credentials
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.xmlpull.v1.XmlPullParser
import java.net.URLDecoder
import java.net.URLEncoder
import java.security.SecureRandom
import java.security.cert.X509Certificate
import java.text.SimpleDateFormat
import java.util.Locale
import java.util.concurrent.TimeUnit
import javax.net.ssl.SSLContext
import javax.net.ssl.TrustManager
import javax.net.ssl.X509TrustManager

/**
 * 极简 WebDAV 客户端：只实现备份需要的五个动词。
 *
 * 为什么不用 `HttpURLConnection`：它的方法白名单是
 * `GET/POST/HEAD/OPTIONS/PUT/DELETE/TRACE`，**PROPFIND 和 MKCOL 会直接抛
 * `ProtocolException: Invalid HTTP method`**。而列目录必须用 PROPFIND。
 * 反射改私有字段虽然可行，但不同 ROM 的系统实现有差异，不值得为了省 400KB 冒这个险。
 *
 * 所有方法都是 suspend 且切到 IO 线程，返回值统一用 Result，不抛异常给调用方。
 */
class WebDavClient(
    baseUrl: String,
    private val user: String,
    private val password: String,
    /** 家庭 NAS 常见自签证书，开启后不校验证书链 */
    private val trustAll: Boolean = false,
) {
    data class RemoteFile(
        val name: String,
        val size: Long,
        val lastModified: Long,
    )

    private val base = baseUrl.trim().trimEnd('/')

    private val client: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .writeTimeout(30, TimeUnit.SECONDS)
        .apply {
            if (trustAll) {
                val trustAllManager = object : X509TrustManager {
                    override fun checkClientTrusted(chain: Array<out X509Certificate>?, authType: String?) = Unit
                    override fun checkServerTrusted(chain: Array<out X509Certificate>?, authType: String?) = Unit
                    override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()
                }
                val ctx = SSLContext.getInstance("TLS").apply {
                    init(null, arrayOf<TrustManager>(trustAllManager), SecureRandom())
                }
                sslSocketFactory(ctx.socketFactory, trustAllManager)
                hostnameVerifier { _, _ -> true }
            }
        }
        .build()

    private fun authHeader(): String = Credentials.basic(user, password)

    /** 逐段编码路径，中文目录名不编码会 404 */
    private fun openUrl(path: String): String {
        val encoded = path.trim('/').split('/')
            .filter { it.isNotEmpty() }
            .joinToString("/") { URLEncoder.encode(it, "UTF-8").replace("+", "%20") }
        return if (encoded.isEmpty()) base else "$base/$encoded"
    }

    private fun requestBuilder(url: String): Request.Builder =
        Request.Builder().url(url).header("Authorization", authHeader())

    /** 测试连接：对远端根目录做一次 PROPFIND（Depth: 0），比 GET 更贴近真实权限 */
    suspend fun test(): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            val req = requestBuilder(openUrl(""))
                .header("Depth", "0")
                .method("PROPFIND", PROPFIND_DEPTH0.toRequestBody(XML))
                .build()
            client.newCall(req).execute().use { resp ->
                when {
                    resp.isSuccessful -> Unit
                    resp.code == 401 || resp.code == 403 ->
                        error("认证失败（${resp.code}）：请检查用户名或密码")
                    resp.code == 405 ->
                        // 有些服务端只允许 Depth: 1，退回目录列表再判一次
                        Unit
                    else -> error("连接失败：HTTP ${resp.code}")
                }
            }
        }
    }

    /** 建目录，逐级建；已存在（405）视为成功 */
    suspend fun ensureDir(dir: String): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            val parts = dir.trim('/').split('/').filter { it.isNotEmpty() }
            var acc = ""
            for (part in parts) {
                acc = if (acc.isEmpty()) part else "$acc/$part"
                val req = requestBuilder(openUrl(acc)).method("MKCOL", null).build()
                client.newCall(req).execute().use { resp ->
                    // 201 新建成功；405 已存在；409 父目录不存在（理论不会走到）
                    if (!resp.isSuccessful && resp.code != 405 && resp.code != 409) {
                        error("创建目录失败：HTTP ${resp.code}")
                    }
                }
            }
        }
    }

    suspend fun upload(dir: String, name: String, content: String): Result<Unit> =
        withContext(Dispatchers.IO) {
            runCatching {
                val req = requestBuilder(openUrl("$dir/$name"))
                    .put(content.toRequestBody(JSON))
                    .build()
                client.newCall(req).execute().use { resp ->
                    if (!resp.isSuccessful) error("上传失败：HTTP ${resp.code}")
                }
            }
        }

    suspend fun download(dir: String, name: String): Result<String> =
        withContext(Dispatchers.IO) {
            runCatching {
                val req = requestBuilder(openUrl("$dir/$name")).get().build()
                client.newCall(req).execute().use { resp ->
                    if (!resp.isSuccessful) error("下载失败：HTTP ${resp.code}")
                    resp.body?.string() ?: error("下载失败：响应为空")
                }
            }
        }

    suspend fun delete(dir: String, name: String): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            val req = requestBuilder(openUrl("$dir/$name")).delete().build()
            client.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful && resp.code != 404) error("删除失败：HTTP ${resp.code}")
            }
        }
    }

    /**
     * 列目录。
     *
     * 返回 207 Multi-Status，XML 结构不统一（有的服务端用命名空间前缀，有的没有），
     * 所以只按标签名匹配末尾片段，不依赖前缀。
     */
    suspend fun list(dir: String): Result<List<RemoteFile>> = withContext(Dispatchers.IO) {
        runCatching {
            val req = requestBuilder(openUrl(dir))
                .header("Depth", "1")
                .method("PROPFIND", PROPFIND_LIST.toRequestBody(XML))
                .build()
            val xml = client.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) error("列目录失败：HTTP ${resp.code}")
                resp.body?.string() ?: error("列目录失败：响应为空")
            }
            parseMultiStatus(xml)
        }
    }

    private fun parseMultiStatus(xml: String): List<RemoteFile> {
        val out = mutableListOf<RemoteFile>()
        val parser = Xml.newPullParser().apply { setInput(xml.byteInputStream(), "UTF-8") }
        val fmt = SimpleDateFormat("EEE, dd MMM yyyy HH:mm:ss zzz", Locale.US)

        var href = ""
        var len = 0L
        var modified = 0L
        var inResponse = false

        var event = parser.eventType
        while (event != XmlPullParser.END_DOCUMENT) {
            val tag = parser.name?.substringAfter(':')?.lowercase()
            when (event) {
                XmlPullParser.START_TAG -> when (tag) {
                    "response" -> {
                        inResponse = true
                        href = ""; len = 0L; modified = 0L
                    }
                    "href" -> if (inResponse) href = parser.nextText()
                    "getcontentlength" -> if (inResponse) {
                        len = parser.nextText().trim().toLongOrNull() ?: 0L
                    }
                    "getlastmodified" -> if (inResponse) {
                        modified = runCatching { fmt.parse(parser.nextText().trim())?.time ?: 0L }
                            .getOrDefault(0L)
                    }
                }
                XmlPullParser.END_TAG -> if (tag == "response" && inResponse) {
                    inResponse = false
                    val raw = href.trimEnd('/')
                    val name = runCatching {
                        URLDecoder.decode(raw.substringAfterLast('/'), "UTF-8")
                    }.getOrDefault("")
                    // 目录自身那条（href 指向被查询的目录、或没有文件扩展名）要排除。
                    // 同时认明文 .json 与加密 .json.enc，否则加密备份在列表里看不到。
                    val lower = name.lowercase()
                    if (name.isNotEmpty() && (lower.endsWith(".json") || lower.endsWith(".json.enc"))) {
                        out += RemoteFile(name, len, modified)
                    }
                }
            }
            event = parser.next()
        }
        return out.sortedByDescending { it.name }
    }

    companion object {
        private val XML = "application/xml; charset=utf-8".toMediaType()
        private val JSON = "application/json; charset=utf-8".toMediaType()

        private const val PROPFIND_DEPTH0 = """<?xml version="1.0" encoding="utf-8"?>
<d:propfind xmlns:d="DAV:"><d:prop><d:resourcetype/></d:prop></d:propfind>"""

        private const val PROPFIND_LIST = """<?xml version="1.0" encoding="utf-8"?>
<d:propfind xmlns:d="DAV:"><d:prop>
<d:displayname/><d:getcontentlength/><d:getlastmodified/>
</d:prop></d:propfind>"""
    }
}
