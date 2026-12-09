package com.example.downtube

import okhttp3.Cookie
import okhttp3.CookieJar
import okhttp3.HttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.schabi.newpipe.extractor.downloader.Downloader
import org.schabi.newpipe.extractor.downloader.Response
import java.util.concurrent.TimeUnit

class CustomDownloader : Downloader() {

    private val cookieJar = object : CookieJar {
        private val cookies = mutableMapOf<String, MutableList<Cookie>>()

        override fun saveFromResponse(url: HttpUrl, newCookies: List<Cookie>) {
            val host = url.host
            val currentCookies = cookies[host] ?: mutableListOf()
            currentCookies.addAll(newCookies)
            cookies[host] = currentCookies
        }

        override fun loadForRequest(url: HttpUrl): List<Cookie> {
            return cookies[url.host] ?: listOf()
        }
    }

    private val client = OkHttpClient.Builder()
        .cookieJar(cookieJar)
        .readTimeout(30, TimeUnit.SECONDS)
        .connectTimeout(30, TimeUnit.SECONDS)
        .build()

    override fun execute(request: org.schabi.newpipe.extractor.downloader.Request): Response {
        val builder = Request.Builder().url(request.url())

        request.headers()?.forEach { (key, values) ->
            values.forEach { value ->
                builder.addHeader(key, value)
            }
        }

        // SOLUCIÓN AL ERROR 405:
        // 1. Obtenemos el método exacto que exige NewPipe (GET, POST, OPTIONS, etc.)
        val method = request.httpMethod()
        // 2. Obtenemos los datos (payload) si los hay
        val dataToSend = request.dataToSend()

        // 3. Asignamos correctamente el método y el cuerpo a la petición de OkHttp
        if (method.equals("GET", ignoreCase = true)) {
            builder.get()
        } else {
            // Si es POST u otro, requiere un RequestBody (aunque esté vacío)
            val requestBody = dataToSend?.toRequestBody(null) ?: ByteArray(0).toRequestBody(null)
            builder.method(method, requestBody)
        }

        val response = client.newCall(builder.build()).execute()

        return Response(
            response.code,
            response.message,
            response.headers.toMultimap(),
            response.body?.string() ?: "",
            response.request.url.toString()
        )
    }
}