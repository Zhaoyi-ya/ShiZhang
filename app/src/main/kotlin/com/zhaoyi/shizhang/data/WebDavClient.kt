package com.zhaoyi.shizhang.data

import android.util.Xml
import com.zhaoyi.shizhang.island.AppLog
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.Credentials
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.xmlpull.v1.XmlPullParser
import java.net.URLDecoder
import java.io.IOException
import java.net.ConnectException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.security.SecureRandom
import java.security.cert.X509Certificate
import java.text.SimpleDateFormat
import java.util.Locale
import java.util.concurrent.TimeUnit
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLException
import javax.net.ssl.TrustManager
import javax.net.ssl.X509TrustManager

enum class WebDavUploadMode {
    STANDARD,
    OPENLIST_STREAM;

    companion object {
        fun fromPreference(value: String?): WebDavUploadMode = entries.firstOrNull { it.name == value } ?: STANDARD
    }
}

internal class WebDavRequestException(
    message: String,
    val retryable: Boolean = true,
    val statusCode: Int? = null,
) : IOException(message)

internal fun webDavHttpFailure(operation: String, code: Int, protocol: String = "HTTP"): WebDavRequestException {
    val hint = when (code) {
        401 -> "，请检查账号和密码"
        403 -> "，请检查账号对目标目录的权限"
        404 -> "，请检查服务器地址或远端目录"
        405, 501 -> "，请检查服务器接口是否支持当前操作"
        409 -> "，请检查备份目录是否存在"
        412 -> "，目标文件已存在，请重新备份"
        429 -> "，服务器暂时限制了请求频率"
        else -> ""
    }
    return WebDavRequestException(
        "$operation 失败（$protocol $code）$hint",
        retryable = code == 429 || (code >= 500 && code != 501),
        statusCode = code,
    )
}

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
    private val uploadMode: WebDavUploadMode = WebDavUploadMode.STANDARD,
) : BackupProvider {
    data class RemoteFile(
        val name: String,
        val size: Long,
        val lastModified: Long,
    )

    private val base = baseUrl.trim().toHttpUrlOrNull()

    private val client: OkHttpClient by lazy {
        OkHttpClient.Builder()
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
    }

    private val openList by lazy {
        validateAddress(base, uploadMode)?.let { throw WebDavRequestException(it, retryable = false) }
        OpenListStreamUploader(requireNotNull(base), user, password, client)
    }

    private fun pathParts(path: String): List<String> = path.split('/').filter(String::isNotEmpty).also { parts ->
        if (parts.any { it == "." || it == ".." }) throw WebDavRequestException("远端目录不能包含 . 或 ..")
    }

    private fun openUrl(path: List<String>): HttpUrl {
        val endpoint = base ?: throw WebDavRequestException("请输入以 http:// 或 https:// 开头的服务器地址")
        return endpoint.newBuilder().apply { path.forEach { addPathSegment(it) } }.build()
    }

    private fun requestBuilder(url: HttpUrl): Request.Builder = Request.Builder().url(url)
        .header("Authorization", Credentials.basic(user, password, if (uploadMode == WebDavUploadMode.OPENLIST_STREAM) Charsets.UTF_8 else Charsets.ISO_8859_1))

    override suspend fun test(logFailure: Boolean): Result<Unit> = operation("连接检查", logFailure) {
        validateAddress(base, uploadMode)?.let { throw WebDavRequestException(it, retryable = false) }
        if (!directoryExists(emptyList())) throw webDavHttpFailure("检查目录", 404)
    }

    override suspend fun ensureDir(dir: String): Result<Unit> = operation("备份目录") {
        val parts = pathParts(dir)
        if (parts.isEmpty() || directoryExists(parts)) return@operation
        for (size in 1..parts.size) {
            val path = parts.take(size)
            if (size != parts.size && directoryExists(path)) continue
            if (uploadMode == WebDavUploadMode.OPENLIST_STREAM) {
                try {
                    openList.createDirectory(path)
                } catch (error: WebDavRequestException) {
                    if (runCatching { directoryExists(path) }.getOrNull() != true) throw error
                }
            } else {
                val request = requestBuilder(openUrl(path)).method("MKCOL", null).build()
                val code = client.newCall(request).execute().use { response ->
                    if (response.request.method != "MKCOL") throw WebDavRequestException("创建目录请求被重定向，请填写最终的 WebDAV 地址")
                    if (response.isSuccessful) 201 else response.code
                }
                if (code != 201 && !((code == 405 || code == 409) && directoryExists(path))) {
                    throw webDavHttpFailure("创建目录", code)
                }
            }
        }
    }

    override suspend fun upload(dir: String, name: String, content: String, digest: String): Result<String> = operation("上传") {
        val path = pathParts(dir) + name
        if (uploadMode == WebDavUploadMode.OPENLIST_STREAM) {
            openList.upload(path, content)
        } else {
            val request = requestBuilder(openUrl(path))
                .header("If-None-Match", "*")
                .put(content.toRequestBody(JSON))
                .build()
            client.newCall(request).execute().use { response ->
                if (response.request.method != "PUT") throw WebDavRequestException("上传请求被服务器重定向，请填写最终的 WebDAV 地址")
                if (!response.isSuccessful) throw webDavHttpFailure("WebDAV 上传", response.code)
            }
        }
        name
    }

    override suspend fun download(dir: String, name: String): Result<String> = operation("下载") {
        val request = requestBuilder(openUrl(pathParts(dir) + name)).get().build()
        client.newCall(request).execute().use { response ->
            if (!response.isSuccessful) throw webDavHttpFailure("下载", response.code)
            response.body?.string() ?: throw WebDavRequestException("下载失败：服务器响应为空")
        }
    }

    override suspend fun delete(dir: String, name: String): Result<Unit> = operation("清理旧备份") {
        val request = requestBuilder(openUrl(pathParts(dir) + name)).delete().build()
        client.newCall(request).execute().use { response ->
            if (!response.isSuccessful && response.code != 404) throw webDavHttpFailure("清理旧备份", response.code)
        }
    }

    override suspend fun list(dir: String): Result<List<RemoteFile>> = operation("列目录") {
        val (code, xml) = propFind(openUrl(pathParts(dir)), "1", PROPFIND_LIST)
        if (code !in 200..299) throw webDavHttpFailure("列目录", code)
        parseMultiStatus(xml)
    }

    private fun directoryExists(path: List<String>): Boolean {
        var url = openUrl(path)
        var (code, xml) = propFind(url, "0", PROPFIND_DEPTH0)
        if ((code == 404 || code == 405) && !url.encodedPath.endsWith('/')) {
            url = url.newBuilder().addPathSegment("").build()
            val retry = propFind(url, "0", PROPFIND_DEPTH0)
            code = retry.first
            xml = retry.second
        }
        if (code == 405 || code == 501) {
            val retry = propFind(url, "1", PROPFIND_DEPTH0)
            code = retry.first
            xml = retry.second
        }
        if (code == 404) return false
        if (code !in 200..299) throw webDavHttpFailure("检查目录", code)
        davParser(xml)
        return true
    }

    private fun propFind(url: HttpUrl, depth: String, document: String): Pair<Int, String> {
        val request = requestBuilder(url).header("Depth", depth)
            .method("PROPFIND", document.toRequestBody(XML)).build()
        return client.newCall(request).execute().use { response ->
            response.code to if (response.isSuccessful) response.body?.string().orEmpty() else ""
        }
    }

    private fun davParser(xml: String): XmlPullParser {
        val parser = Xml.newPullParser()
        try {
            parser.setInput(xml.reader())
            parser.nextTag()
        } catch (_: org.xmlpull.v1.XmlPullParserException) {
            throw WebDavRequestException("服务器未返回 WebDAV 响应，请确认地址指向 WebDAV 接口", retryable = false)
        }
        if (parser.name?.substringAfter(':') != "multistatus") {
            throw WebDavRequestException("服务器未返回 WebDAV 响应，请确认地址指向 WebDAV 接口", retryable = false)
        }
        return parser
    }

    private suspend fun <T> operation(label: String, logFailure: Boolean = true, block: () -> T): Result<T> =
        withContext(Dispatchers.IO) {
            try {
                Result.success(block())
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                val failure = when (error) {
                    is WebDavRequestException -> error
                    is SSLException -> WebDavRequestException("TLS 连接失败，请检查服务器证书和 HTTPS 地址")
                    is SocketTimeoutException -> WebDavRequestException("连接服务器超时")
                    is UnknownHostException -> WebDavRequestException("无法解析服务器地址")
                    is ConnectException -> WebDavRequestException("无法连接服务器，请检查端口和网络")
                    else -> WebDavRequestException("$label 失败（${error.javaClass.simpleName}）")
                }
                if (logFailure) AppLog.e("WebDAV", "${uploadMode.name} $label：${failure.message}")
                Result.failure(failure)
            }
        }

    private fun parseMultiStatus(xml: String): List<RemoteFile> {
        val out = mutableListOf<RemoteFile>()
        val parser = davParser(xml)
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
        fun validateAddress(address: String, mode: WebDavUploadMode): String? =
            validateAddress(address.trim().toHttpUrlOrNull(), mode)

        private fun validateAddress(address: HttpUrl?, mode: WebDavUploadMode): String? = when {
            address == null -> "请输入以 http:// 或 https:// 开头的服务器地址"
            mode == WebDavUploadMode.OPENLIST_STREAM && "dav" !in address.pathSegments ->
                "OpenList Stream 需要填写包含 /dav/ 的 WebDAV 地址"
            else -> null
        }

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
