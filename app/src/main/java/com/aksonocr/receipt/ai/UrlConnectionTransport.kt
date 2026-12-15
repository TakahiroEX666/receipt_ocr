package com.aksonocr.receipt.ai

import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

/** Blocking HTTP transport over HttpURLConnection — called from a background dispatcher. */
class UrlConnectionTransport : HttpTransport {

    override fun post(
        url: String,
        headers: Map<String, String>,
        body: String,
        timeoutMs: Int,
    ): HttpResponse {
        val connection = (URL(url).openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            connectTimeout = timeoutMs
            readTimeout = timeoutMs
            doOutput = true
            setRequestProperty("Accept", "application/json")
            for ((name, value) in headers) setRequestProperty(name, value)
        }
        try {
            connection.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
            val code = connection.responseCode
            val stream = if (code in 200..299) connection.inputStream else connection.errorStream
            val text = stream?.use { String(it.readBytes(), Charsets.UTF_8) } ?: ""
            return HttpResponse(code, text)
        } catch (error: IOException) {
            throw IOException(error.message ?: error.javaClass.simpleName, error)
        } finally {
            connection.disconnect()
        }
    }
}
