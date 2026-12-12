package com.wearbtproxy.app.proxy

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.InputStream

class HttpProxyParserTest {

    @Test
    fun readHttpHead_handlesSplitHeaderAndPreservesTrailingBytes() {
        val part1 = "CONNECT clients3.google.com:443 HTTP/1.1\r\nHost: clients3.google".toByteArray(Charsets.ISO_8859_1)
        val part2 = ".com:443\r\nUser-Agent: Test\r\n".toByteArray(Charsets.ISO_8859_1)
        val part3 = "\r\nTRAILING_TLS_BYTES".toByteArray(Charsets.ISO_8859_1)

        val chunkedStream = object : InputStream() {
            private val chunks = listOf(part1, part2, part3)
            private var chunkIdx = 0
            private var offset = 0

            override fun read(): Int {
                val b = ByteArray(1)
                val n = read(b, 0, 1)
                return if (n == -1) -1 else b[0].toInt() and 0xFF
            }

            override fun read(b: ByteArray, off: Int, len: Int): Int {
                if (chunkIdx >= chunks.size) return -1
                val cur = chunks[chunkIdx]
                val avail = cur.size - offset
                val toCopy = avail.coerceAtMost(len)
                System.arraycopy(cur, offset, b, off, toCopy)
                offset += toCopy
                if (offset >= cur.size) {
                    chunkIdx++
                    offset = 0
                }
                return toCopy
            }
        }

        val result = HttpProxyParser.readHttpHead(chunkedStream)
        assertNotNull(result)
        val headerStr = result!!.headerBytes.toString(Charsets.ISO_8859_1)
        assertEquals(
            "CONNECT clients3.google.com:443 HTTP/1.1\r\nHost: clients3.google.com:443\r\nUser-Agent: Test",
            headerStr
        )
        assertArrayEquals("TRAILING_TLS_BYTES".toByteArray(Charsets.ISO_8859_1), result.trailingBytes)
    }

    @Test
    fun readHttpHead_returnsNullOnPrematureEof() {
        val stream = ByteArrayInputStream("GET http://example.com HTTP/1.1\r\n".toByteArray())
        assertNull(HttpProxyParser.readHttpHead(stream))
    }

    @Test
    fun parseRequestHead_parsesConnectIpv4AndIpv6() {
        val reqV4 = "CONNECT gemini.google.com:443 HTTP/1.1\r\nHost: gemini.google.com:443".toByteArray()
        val parsedV4 = HttpProxyParser.parseRequestHead(reqV4)
        assertTrue(parsedV4 is HttpProxyParser.ParsedProxyRequest.Connect)
        parsedV4 as HttpProxyParser.ParsedProxyRequest.Connect
        assertEquals("gemini.google.com", parsedV4.host)
        assertEquals(443, parsedV4.port)

        val reqV6 = "CONNECT [2001:4860:4860::8888]:443 HTTP/1.1".toByteArray()
        val parsedV6 = HttpProxyParser.parseRequestHead(reqV6)
        assertTrue(parsedV6 is HttpProxyParser.ParsedProxyRequest.Connect)
        parsedV6 as HttpProxyParser.ParsedProxyRequest.Connect
        assertEquals("2001:4860:4860::8888", parsedV6.host)
        assertEquals(443, parsedV6.port)
    }

    @Test
    fun parseRequestHead_rewritesPlainHttpAndStripsProxyHeaders() {
        val raw = (
            "GET http://connectivitycheck.gstatic.com/generate_204?x=1 HTTP/1.1\r\n" +
                "Host: connectivitycheck.gstatic.com\r\n" +
                "Proxy-Connection: keep-alive\r\n" +
                "Proxy-Authorization: Basic abc\r\n" +
                "User-Agent: WatchTest"
            ).toByteArray(Charsets.ISO_8859_1)

        val parsed = HttpProxyParser.parseRequestHead(raw)
        assertTrue(parsed is HttpProxyParser.ParsedProxyRequest.PlainHttp)
        parsed as HttpProxyParser.ParsedProxyRequest.PlainHttp
        assertEquals("connectivitycheck.gstatic.com", parsed.host)
        assertEquals(80, parsed.port)

        val rewritten = parsed.rawHeaderBytes.toString(Charsets.ISO_8859_1)
        assertTrue(rewritten.startsWith("GET /generate_204?x=1 HTTP/1.1\r\n"))
        assertTrue(!rewritten.contains("Proxy-Connection", ignoreCase = true))
        assertTrue(!rewritten.contains("Proxy-Authorization", ignoreCase = true))
        assertTrue(rewritten.contains("User-Agent: WatchTest\r\n"))
    }

    @Test
    fun parseRequestHead_blocksLoopbackRecursion() {
        val loopReq = "CONNECT 127.0.0.1:8899 HTTP/1.1".toByteArray()
        val parsed = HttpProxyParser.parseRequestHead(loopReq)
        assertTrue(parsed is HttpProxyParser.ParsedProxyRequest.Invalid)
    }
}
