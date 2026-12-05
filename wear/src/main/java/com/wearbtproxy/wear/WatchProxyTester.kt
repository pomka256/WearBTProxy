package com.wearbtproxy.wear

import android.content.Context
import android.os.SystemClock
import java.net.ConnectException
import java.net.HttpURLConnection
import java.net.InetSocketAddress
import java.net.Proxy
import java.net.SocketTimeoutException
import java.net.URL
import javax.net.ssl.HttpsURLConnection

object WatchProxyTester {
    private const val TEST_URL = "https://clients3.google.com/generate_204"
    private const val CONNECT_TIMEOUT_MS = 4_000
    private const val READ_TIMEOUT_MS = 8_000

    data class TestResult(
        val ok: Boolean,
        val latencyMs: Long,
        val message: String,
        val details: String
    ) {
        fun toWirePayload(): String {
            return if (ok) {
                "OK|$latencyMs|$details"
            } else {
                "ERR|$message"
            }
        }
    }

    fun runTest(context: Context): TestResult {
        if (!ProxyState.snapshot.value.isRunning) {
            val msg = "Сначала запустите прокси на часах (127.0.0.1:${ProxyConfig.LOCAL_PORT} не слушает)"
            ProxyState.setCheckMessage(msg, ok = false)
            return TestResult(ok = false, latencyMs = 0L, message = msg, details = msg)
        }

        val startMs = SystemClock.elapsedRealtime()
        var connection: HttpsURLConnection? = null
        return try {
            val proxy = Proxy(
                Proxy.Type.HTTP,
                InetSocketAddress(ProxyConfig.LOCAL_HOST, ProxyConfig.LOCAL_PORT)
            )
            connection = (URL(TEST_URL).openConnection(proxy) as HttpsURLConnection).apply {
                connectTimeout = CONNECT_TIMEOUT_MS
                readTimeout = READ_TIMEOUT_MS
                instanceFollowRedirects = false
                useCaches = false
                setRequestProperty("Connection", "close")
            }
            val code = connection.responseCode
            val elapsedMs = (SystemClock.elapsedRealtime() - startMs).coerceAtLeast(1L)

            if (code == HttpURLConnection.HTTP_NO_CONTENT || code in 200..299) {
                val msg = "Успешно • $elapsedMs мс (HTTPS $code)"
                ProxyState.setCheckMessage(msg, ok = true)
                TestResult(ok = true, latencyMs = elapsedMs, message = msg, details = "HTTPS $code")
            } else {
                val msg = "Ошибка HTTP $code • $elapsedMs мс"
                ProxyState.setCheckMessage(msg, ok = false)
                TestResult(ok = false, latencyMs = elapsedMs, message = msg, details = "HTTP $code")
            }
        } catch (e: Exception) {
            val raw = e.message.orEmpty()
            val friendly = when {
                e is ConnectException || raw.contains("ECONNREFUSED", ignoreCase = true) ->
                    "Сначала запустите прокси на часах (127.0.0.1:${ProxyConfig.LOCAL_PORT} не слушает)"
                raw.contains("502") ->
                    "Телефон недоступен или выключен VPN на телефоне (HTTP 502)"
                e is SocketTimeoutException ->
                    "Таймаут ответа — проверьте VPN и подключение к телефону"
                raw.contains("closed", ignoreCase = true) || raw.contains("EOF", ignoreCase = true) ->
                    "Связь оборвана — проверьте, включён ли VPN и локальный HTTP-порт на телефоне"
                else ->
                    "Ошибка моста: ${raw.ifBlank { e.javaClass.simpleName }}"
            }
            ProxyState.setCheckMessage(friendly, ok = false)
            TestResult(ok = false, latencyMs = 0L, message = friendly, details = friendly)
        } finally {
            runCatching { connection?.disconnect() }
        }
    }
}
