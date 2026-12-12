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
        val appContext = context.applicationContext
        if (!ProxyState.snapshot.value.isRunning) {
            val msg = appContext.getString(R.string.wear_err_start_first, ProxyConfig.LOCAL_PORT)
            ProxyState.setCheckMessage(msg, ok = false, upstreamInternetError = false)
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
                val msg = appContext.getString(R.string.wear_test_ok, elapsedMs, code)
                ProxyState.setCheckMessage(msg, ok = true, upstreamInternetError = false)
                TestResult(ok = true, latencyMs = elapsedMs, message = msg, details = "HTTPS $code")
            } else {
                val msg = appContext.getString(R.string.wear_test_http_err, code, elapsedMs)
                ProxyState.setCheckMessage(msg, ok = false, upstreamInternetError = true)
                TestResult(ok = false, latencyMs = elapsedMs, message = msg, details = "HTTP $code")
            }
        } catch (e: Exception) {
            val raw = e.message.orEmpty()
            var upstreamErr = true
            val friendly = when {
                e is ConnectException || raw.contains("ECONNREFUSED", ignoreCase = true) -> {
                    upstreamErr = false
                    appContext.getString(R.string.wear_err_start_first, ProxyConfig.LOCAL_PORT)
                }
                raw.contains("502") ->
                    appContext.getString(R.string.wear_err_502)
                e is SocketTimeoutException ->
                    appContext.getString(R.string.wear_err_timeout)
                raw.contains("closed", ignoreCase = true) || raw.contains("EOF", ignoreCase = true) ->
                    appContext.getString(R.string.wear_err_closed)
                else ->
                    appContext.getString(R.string.wear_err_generic, raw.ifBlank { e.javaClass.simpleName })
            }
            ProxyState.setCheckMessage(friendly, ok = false, upstreamInternetError = upstreamErr)
            TestResult(ok = false, latencyMs = 0L, message = friendly, details = friendly)
        } finally {
            runCatching { connection?.disconnect() }
        }
    }
}
