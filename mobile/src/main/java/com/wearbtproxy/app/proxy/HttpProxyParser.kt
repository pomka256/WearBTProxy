package com.wearbtproxy.app.proxy

import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.net.URI

internal object HttpProxyParser {
    private const val MAX_HTTP_HEADER_BYTES = 64 * 1024
    private const val WATCH_PROXY_PORT = 8899

    data class HttpHeadReadResult(
        val headerBytes: ByteArray,
        val trailingBytes: ByteArray
    )

    sealed class ParsedProxyRequest {
        data class Connect(
            val host: String,
            val port: Int
        ) : ParsedProxyRequest()

        data class PlainHttp(
            val host: String,
            val port: Int,
            val rawHeaderBytes: ByteArray
        ) : ParsedProxyRequest()

        data class Invalid(val reason: String) : ParsedProxyRequest()
    }

    fun readHttpHead(input: InputStream): HttpHeadReadResult? {
        val accumulator = ByteArrayOutputStream(2048)
        val buf = ByteArray(2048)
        var matchedState = 0 // Tracks \r\n\r\n across chunk boundaries without copying accumulator

        while (accumulator.size() < MAX_HTTP_HEADER_BYTES) {
            val maxRead = (MAX_HTTP_HEADER_BYTES - accumulator.size()).coerceAtMost(buf.size)
            val read = input.read(buf, 0, maxRead)
            if (read == -1) return null
            if (read <= 0) continue

            for (i in 0 until read) {
                val b = buf[i]
                matchedState = when (matchedState) {
                    0 -> if (b == '\r'.code.toByte()) 1 else 0
                    1 -> if (b == '\n'.code.toByte()) 2 else if (b == '\r'.code.toByte()) 1 else 0
                    2 -> if (b == '\r'.code.toByte()) 3 else 0
                    3 -> if (b == '\n'.code.toByte()) 4 else if (b == '\r'.code.toByte()) 1 else 0
                    else -> 0
                }

                if (matchedState == 4) {
                    accumulator.write(buf, 0, i + 1)
                    val all = accumulator.toByteArray()
                    val headerLen = (all.size - 4).coerceAtLeast(0)
                    val headerBytes = all.copyOfRange(0, headerLen)
                    val trailingStart = i + 1
                    val trailingBytes = if (trailingStart < read) {
                        buf.copyOfRange(trailingStart, read)
                    } else {
                        ByteArray(0)
                    }
                    return HttpHeadReadResult(headerBytes, trailingBytes)
                }
            }
            accumulator.write(buf, 0, read)
        }
        return null
    }

    fun parseRequestHead(headerBytes: ByteArray): ParsedProxyRequest {
        val headerText = headerBytes.toString(Charsets.ISO_8859_1)
        val lines = headerText.split("\r\n")
        val requestLine = lines.firstOrNull()?.trim().orEmpty()
        val requestParts = requestLine.split(' ')
        if (requestParts.size < 3) {
            return ParsedProxyRequest.Invalid("Unsupported request line")
        }

        val method = requestParts[0].uppercase()
        val target = requestParts[1]
        val version = requestParts[2]
        val headers = lines.drop(1).filter { it.isNotEmpty() }

        return if (method == "CONNECT") {
            val hostPort = parseHostPort(target, defaultPort = 443)
                ?: return ParsedProxyRequest.Invalid("Invalid CONNECT target: $target")
            if (isWatchLoopbackLoop(hostPort.first, hostPort.second)) {
                return ParsedProxyRequest.Invalid("Loopback proxy recursion blocked")
            }
            ParsedProxyRequest.Connect(hostPort.first, hostPort.second)
        } else {
            rewritePlainHttpRequest(method, target, version, headers)
        }
    }

    private fun rewritePlainHttpRequest(
        method: String,
        target: String,
        version: String,
        headers: List<String>
    ): ParsedProxyRequest {
        val host: String
        val port: Int
        val originPath: String

        if (target.startsWith("http://", ignoreCase = true) ||
            target.startsWith("https://", ignoreCase = true)
        ) {
            val uri = runCatching { URI(target) }.getOrNull()
                ?: return ParsedProxyRequest.Invalid("Invalid URI: $target")
            host = uri.host ?: return ParsedProxyRequest.Invalid("Missing host in URI")
            port = if (uri.port > 0) uri.port else if (uri.scheme.equals("https", true)) 443 else 80
            val rawPath = uri.rawPath?.takeIf { it.isNotEmpty() } ?: "/"
            val rawQuery = uri.rawQuery?.let { "?$it" }.orEmpty()
            originPath = "$rawPath$rawQuery"
        } else {
            val hostHeader = headers.firstOrNull {
                it.startsWith("host:", ignoreCase = true)
            }?.substringAfter(':')?.trim()
            val parsed = hostHeader?.let { parseHostPort(it, defaultPort = 80) }
                ?: return ParsedProxyRequest.Invalid("Missing Host header")
            host = parsed.first
            port = parsed.second
            originPath = if (target.startsWith("/")) target else "/$target"
        }

        if (isWatchLoopbackLoop(host, port)) {
            return ParsedProxyRequest.Invalid("Loopback proxy recursion blocked")
        }

        val sb = StringBuilder(256)
        sb.append(method).append(' ').append(originPath).append(' ').append(version).append("\r\n")
        var hasHostHeader = false
        for (line in headers) {
            val lower = line.lowercase()
            if (lower.startsWith("proxy-connection:") || lower.startsWith("proxy-authorization:")) {
                continue
            }
            if (lower.startsWith("host:")) {
                hasHostHeader = true
            }
            sb.append(line).append("\r\n")
        }
        if (!hasHostHeader) {
            val formattedHost = if (host.contains(':') && !host.startsWith("[")) "[$host]" else host
            sb.append("Host: ").append(formattedHost)
            if (port != 80) sb.append(':').append(port)
            sb.append("\r\n")
        }
        sb.append("\r\n")

        return ParsedProxyRequest.PlainHttp(
            host = host,
            port = port,
            rawHeaderBytes = sb.toString().toByteArray(Charsets.ISO_8859_1)
        )
    }

    fun parseHostPort(authority: String, defaultPort: Int): Pair<String, Int>? {
        val trimmed = authority.trim()
        if (trimmed.isEmpty()) return null
        return if (trimmed.startsWith("[")) {
            val closeIdx = trimmed.indexOf(']')
            if (closeIdx <= 1) return null
            val host = trimmed.substring(1, closeIdx)
            val rest = trimmed.substring(closeIdx + 1)
            val port = if (rest.startsWith(":")) {
                rest.substring(1).toIntOrNull()?.takeIf { it in 1..65535 } ?: return null
            } else {
                defaultPort
            }
            host to port
        } else {
            val firstColon = trimmed.indexOf(':')
            val lastColon = trimmed.lastIndexOf(':')
            if (firstColon != lastColon) {
                // Unbracketed IPv6 literal
                trimmed to defaultPort
            } else if (lastColon > 0) {
                val host = trimmed.substring(0, lastColon)
                val port = trimmed.substring(lastColon + 1).toIntOrNull()?.takeIf { it in 1..65535 } ?: return null
                host to port
            } else {
                trimmed to defaultPort
            }
        }
    }

    private fun isWatchLoopbackLoop(host: String, port: Int): Boolean {
        val norm = host.lowercase()
        return port == WATCH_PROXY_PORT && (norm == "127.0.0.1" || norm == "localhost" || norm == "::1")
    }
}
