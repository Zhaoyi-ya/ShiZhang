package com.zhaoyi.shizhang.data

import okhttp3.HttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.net.URLEncoder
import java.nio.charset.StandardCharsets

/** OpenList 网页上传使用的 Stream 接口。目录及文件路径相对于当前账号的根目录。 */
internal class OpenListStreamUploader(
    webDavUrl: HttpUrl,
    private val user: String,
    private val password: String,
    client: OkHttpClient,
) {
    private val client = client.newBuilder().followRedirects(false).build()
    private val davIndex = webDavUrl.pathSegments.indexOf("dav")
    private val webDavPath = webDavUrl.pathSegments.drop(davIndex + 1).filter(String::isNotEmpty)
    private val apiBase = webDavUrl.newBuilder()
        .encodedPath("/" + webDavUrl.encodedPathSegments.take(davIndex).joinToString("/"))
        .query(null)
        .fragment(null)
        .build()
    private var token: String? = null

    fun createDirectory(path: List<String>) {
        val body = JSONObject().put("path", filePath(path)).toString().toRequestBody(Json)
        authorizedCall("OpenList 创建目录") { accessToken ->
            request("fs/mkdir").header("Authorization", accessToken).post(body).build()
        }
    }

    fun upload(path: List<String>, content: String) {
        val encoded = URLEncoder.encode(filePath(path), StandardCharsets.UTF_8.name()).replace("+", "%20")
        val body = content.toByteArray(Charsets.UTF_8).toRequestBody(Binary)
        authorizedCall("OpenList Stream 上传") { accessToken ->
            request("fs/put")
                .header("Authorization", accessToken)
                .header("File-Path", encoded)
                .header("As-Task", "false")
                .header("Overwrite", "false")
                // 不发送 X-File-* 哈希头，与网页关闭「尝试秒传」时的请求一致。
                .put(body)
                .build()
        }
    }

    private fun authorizedCall(operation: String, request: (String) -> Request) {
        val currentToken = accessToken()
        try {
            call(operation, request(currentToken))
        } catch (error: WebDavRequestException) {
            if (error.statusCode != 401) throw error
            token = null
            call(operation, request(accessToken()))
        }
    }

    private fun accessToken(): String {
        token?.let { return it }
        val body = JSONObject().put("username", user).put("password", password).toString().toRequestBody(Json)
        return call("OpenList 登录", request("auth/login").post(body).build())
            .optJSONObject("data")?.optString("token")?.takeIf(String::isNotBlank)
            ?.also { token = it }
            ?: throw WebDavRequestException("OpenList 登录未返回令牌")
    }

    private fun filePath(path: List<String>): String = "/" + (webDavPath + path).joinToString("/")

    private fun request(path: String): Request.Builder = Request.Builder()
        .url(apiBase.newBuilder().addPathSegments("api/$path").build())

    private fun call(operation: String, request: Request): JSONObject = client.newCall(request).execute().use { response ->
        if (!response.isSuccessful) throw webDavHttpFailure(operation, response.code)
        val json = try {
            JSONObject(response.body?.string().orEmpty())
        } catch (_: org.json.JSONException) {
            throw WebDavRequestException("$operation：服务器未返回 OpenList API 响应")
        }
        val code = json.optInt("code", -1)
        if (code != 200) {
            if (request.url.encodedPath.endsWith("/auth/login") && code == 402) {
                throw WebDavRequestException("OpenList 登录需要二次验证（API 402），请为备份配置可直接登录的专用账号")
            }
            throw webDavHttpFailure(operation, code, "API")
        }
        json
    }

    private companion object {
        val Json = "application/json; charset=utf-8".toMediaType()
        val Binary = "application/octet-stream".toMediaType()
    }
}
