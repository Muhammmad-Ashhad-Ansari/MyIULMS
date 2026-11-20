package com.example.myiulms

import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.IOException
import java.util.concurrent.TimeUnit

/**
 * Ek-shot check: WebView ke cookies OkHttp se asal mein accept hote hain?
 *
 * cf_clearance sirf User-Agent par nahi, client IP par bhi bound hoti hai.
 * Campus Wi-Fi par proxy ke kai egress addresses ho sakte hain — WebView ki
 * request ek address se jati hai aur OkHttp ki doosre se, to WebView ke andar
 * challenge khatam hone ka matlab yeh nahi ke jar wali clearance chalegi.
 * Sheet band karne aur fail hota retry shuru karne se pehle yehi probe farq
 * dikhata hai.
 */
internal object PortalReadiness {

    private val client = OkHttpClient.Builder()
        .connectTimeout(8, TimeUnit.SECONDS)
        .readTimeout(8, TimeUnit.SECONDS)
        .callTimeout(10, TimeUnit.SECONDS)
        .build()

    /**
     * GET / with [cookieHeader] — true sirf jab response asal portal ki ho aur
     * challenge na ho. Network failure par false. IO thread par call karo.
     */
    fun isReady(cookieHeader: String?): Boolean {
        if (cookieHeader.isNullOrBlank()) return false
        val request = Request.Builder()
            .url("$BASE/")
            .header("Cookie", cookieHeader)
            .get()
            .build()
        return try {
            client.newCall(withPortalHeaders(request)).execute().use { response ->
                isPortalResponseReady(
                    response.code,
                    response.headers,
                    response.body?.string().orEmpty()
                )
            }
        } catch (_: IOException) {
            false
        }
    }
}
