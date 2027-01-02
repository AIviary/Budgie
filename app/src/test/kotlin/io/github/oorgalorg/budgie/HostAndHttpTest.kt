package io.github.oorgalorg.budgie

import okhttp3.Dns
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.Request
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.security.cert.CertificateException
import java.security.cert.CertificateFactory
import java.security.cert.X509Certificate
import javax.net.ssl.X509TrustManager
import kotlin.concurrent.thread

/** Host classes, the Http gate, resolved-IP checks, redirects, and user-CA scope. */
internal class HostAndHttpTest {

    private fun ip(text: String): InetAddress = InetAddress.getByName(text)

    @Test fun `typed hosts fall into loopback, LAN, or public`() {
        assertEquals(HostClass.LOOPBACK, typedHostClass("localhost"))
        assertEquals(HostClass.LOOPBACK, typedHostClass("127.0.0.1"))
        assertEquals(HostClass.LOOPBACK, typedHostClass("127.0.0.2"))
        assertEquals(HostClass.LOOPBACK, typedHostClass("::1"))
        assertEquals(HostClass.LAN, typedHostClass("pc"))
        assertEquals(HostClass.LAN, typedHostClass("nas.local"))
        assertEquals(HostClass.LAN, typedHostClass("box.ts.net"))
        assertEquals(HostClass.LAN, typedHostClass("192.168.1.10"))
        assertEquals(HostClass.LAN, typedHostClass("192."))
        assertEquals(HostClass.LAN, typedHostClass("192.168.1"))
        assertEquals(HostClass.LAN, typedHostClass("fd12::1"))
        assertEquals(HostClass.LAN, typedHostClass("fd7a:115c:a1e0::1"))
        assertEquals(HostClass.PUBLIC, typedHostClass("100.64.1.2"))
        assertEquals(HostClass.PUBLIC, typedHostClass("example.com"))
        assertEquals(HostClass.PUBLIC, typedHostClass("8.8.8.8"))
        assertEquals(HostClass.PUBLIC, typedHostClass("api.openai.com"))
    }

    @Test fun `resolved IPs decide the hop class`() {
        assertEquals(HostClass.LAN, resolvedHostClass("box.ts.net", ip("100.64.1.2")))
        assertEquals(HostClass.LAN, resolvedHostClass("box.ts.net", ip("fd7a:115c:a1e0::1")))
        assertEquals(HostClass.PUBLIC, resolvedHostClass("box.ts.net", ip("8.8.8.8")))
        assertEquals(HostClass.PUBLIC, resolvedHostClass("nas.local", ip("8.8.8.8")))
        assertEquals(HostClass.PUBLIC, resolvedHostClass("nas.local", ip("100.64.1.2")))
        assertEquals(HostClass.LAN, resolvedHostClass("nas.local", ip("192.168.1.10")))
        assertEquals(HostClass.LOOPBACK, resolvedHostClass("localhost", ip("127.0.0.1")))
        assertEquals(HostClass.PUBLIC, resolvedHostClass("100.64.1.2", ip("100.64.1.2")))
        assertEquals(HostClass.PUBLIC, resolvedHostClass("localhost", ip("8.8.8.8")))
    }

    @Test fun `malformed addresses stay refused`() {
        for (bad in listOf("https://", "http://", "ftp://example.com/v1", "my server", "http://")) {
            assertEquals(bad, R.string.not_a_valid_address, customAddressError(bad))
            assertEquals(bad, "", normalizeBaseUrl(bad))
        }
        assertTrue(redirectAllowed(
            "https://example.com/a".toHttpUrl(), "https://example.com/b".toHttpUrl(),
            HostClass.PUBLIC, HostClass.PUBLIC, custom = false,
        ))
    }

    @Test fun `redirects stay in the same class`() {
        val loop = "http://127.0.0.1/a".toHttpUrl()
        val loopHttps = "https://127.0.0.1/b".toHttpUrl()
        val lan = "http://192.168.1.10/a".toHttpUrl()
        val publicHttps = "https://example.com/a".toHttpUrl()
        val publicHttp = "http://example.com/a".toHttpUrl()
        assertTrue(redirectAllowed(loop, loopHttps, HostClass.LOOPBACK, HostClass.LOOPBACK, custom = true))
        assertTrue(redirectAllowed(lan, "http://10.0.0.2/b".toHttpUrl(), HostClass.LAN, HostClass.LAN, custom = true))
        assertTrue(redirectAllowed(publicHttps, "https://other.example/b".toHttpUrl(), HostClass.PUBLIC, HostClass.PUBLIC, custom = false))
        assertFalse(redirectAllowed(lan, publicHttps, HostClass.LAN, HostClass.PUBLIC, custom = true))
        assertFalse(redirectAllowed(loop, lan, HostClass.LOOPBACK, HostClass.LAN, custom = true))
        assertFalse(redirectAllowed(loopHttps, loop, HostClass.LOOPBACK, HostClass.LOOPBACK, custom = true))
        assertFalse(redirectAllowed(publicHttps, publicHttp, HostClass.PUBLIC, HostClass.PUBLIC, custom = false))
    }

    @Test fun `user CAs are trusted only for a local resolved address`() {
        val userCert = selfSigned()
        val user = object : X509TrustManager {
            override fun checkClientTrusted(chain: Array<X509Certificate>, authType: String) = Unit
            override fun checkServerTrusted(chain: Array<X509Certificate>, authType: String) {
                if (chain.single() != userCert) throw CertificateException("unknown")
            }
            override fun getAcceptedIssuers(): Array<X509Certificate> = arrayOf(userCert)
        }
        val system = object : X509TrustManager {
            override fun checkClientTrusted(chain: Array<X509Certificate>, authType: String) = Unit
            override fun checkServerTrusted(chain: Array<X509Certificate>, authType: String) {
                throw CertificateException("system only")
            }
            override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()
        }
        val trust = LocalTrustManager(system, user, Dns.SYSTEM)
        trust.checkServerTrusted(arrayOf(userCert), "RSA", PeerSocket(ip("127.0.0.1")))
        trust.checkServerTrusted(arrayOf(userCert), "RSA", PeerSocket(ip("192.168.1.10")))
        try {
            trust.checkServerTrusted(arrayOf(userCert), "RSA", PeerSocket(ip("8.8.8.8")))
            fail("public peer must not trust a user CA")
        } catch (_: CertificateException) {
        }
        try {
            trust.checkServerTrusted(arrayOf(userCert), "RSA", PeerSocket(ip("100.64.1.2")))
            fail("typed CGNAT must not trust a user CA")
        } catch (_: CertificateException) {
        }
        try {
            trust.checkServerTrusted(emptyArray(), "RSA")
            fail("an empty chain must be refused")
        } catch (_: CertificateException) {
        }
    }

    @Test fun `a LAN-style name that resolves to a public IP is refused for HTTP`() {
        val dns = Dns { hostname ->
            when (hostname) {
                "nas.local" -> listOf(ip("8.8.8.8"))
                "box.ts.net" -> listOf(ip("100.64.1.2"))
                "funnel.ts.net" -> listOf(ip("8.8.8.8"))
                "cgnat.example" -> listOf(ip("100.64.1.2"))
                else -> Dns.SYSTEM.lookup(hostname)
            }
        }
        val client = buildHttpClient(dns)
        val custom = Request.Builder().url("http://nas.local/v1/models").tag(CustomServer::class.java, CustomServer).build()
        try {
            client.newCall(custom).execute()
            fail("public resolution must refuse HTTP")
        } catch (e: Exception) {
            assertTrue(e.message.orEmpty(), e.message.orEmpty().contains("public address") || e.message.orEmpty().contains("CLEARTEXT"))
        }
        assertEquals(HostClass.LAN, resolvedHostClass("box.ts.net", dns.lookup("box.ts.net").single()))
        assertEquals(HostClass.PUBLIC, resolvedHostClass("funnel.ts.net", dns.lookup("funnel.ts.net").single()))
        assertEquals(HostClass.PUBLIC, resolvedHostClass("cgnat.example", dns.lookup("cgnat.example").single()))
    }

    @Test fun `Http refuses http for downloads, updates, and built-in providers`() {
        val client = buildHttpClient()
        for (url in listOf(
            "http://127.0.0.1:9/model.bin",
            "http://api.github.com/repos/AIviary/Budgie/releases",
            "http://api.openai.com/v1/models",
        )) {
            try {
                client.newCall(Request.Builder().url(url).build()).execute()
                fail(url)
            } catch (e: Exception) {
                assertTrue(url + " " + e.message, e.message.orEmpty().contains("CLEARTEXT") || e.message.orEmpty().contains("plain http"))
            }
        }
    }

    @Test fun `Http allows custom http only when the resolved address is loopback or LAN`() {
        serve("HTTP/1.1 200 OK\r\nContent-Length: 2\r\nConnection: close\r\n\r\nok").use { server ->
            val client = buildHttpClient()
            val ok = Request.Builder()
                .url("http://127.0.0.1:${server.localPort}/v1/models")
                .tag(CustomServer::class.java, CustomServer)
                .build()
            client.newCall(ok).execute().use { assertEquals(200, it.code) }
        }
        val dns = Dns { listOf(ip("8.8.8.8")) }
        val client = buildHttpClient(dns)
        try {
            client.newCall(
                Request.Builder().url("http://nas.local/v1").tag(CustomServer::class.java, CustomServer).build(),
            ).execute()
            fail("LAN name on a public IP")
        } catch (e: Exception) {
            assertNotNull(e.message)
        }
    }

    @Test fun `a redirect hop uses the resolved IP of the next name`() {
        val dns = Dns { hostname ->
            if (hostname == "nas.local") listOf(ip("8.8.8.8")) else Dns.SYSTEM.lookup(hostname)
        }
        serve(
            "HTTP/1.1 302 Found\r\nLocation: http://nas.local/stolen\r\nContent-Length: 0\r\nConnection: close\r\n\r\n",
        ).use { server ->
            val client = buildHttpClient(dns)
            val request = Request.Builder()
                .url("http://127.0.0.1:${server.localPort}/v1")
                .tag(CustomServer::class.java, CustomServer)
                .build()
            try {
                client.newCall(request).execute()
                fail("redirect to a public resolution")
            } catch (e: Exception) {
                assertTrue(e.message.orEmpty(), e.message.orEmpty().isNotBlank())
            }
        }
    }

    @Test fun `looksLikeLocalNetwork stays true for LAN-style names and false for loopback`() {
        for (local in listOf("https://pc/v1", "https://nas.local/v1", "https://nas.lan/v1", "https://box.home/v1",
            "https://box.home.arpa/v1", "https://svc.internal/v1", "https://box.ts.net/v1")) {
            assertTrue(local, looksLikeLocalNetwork(local))
        }
        assertFalse(looksLikeLocalNetwork("https://localhost:8000/v1"))
        assertFalse(looksLikeLocalNetwork("https://127.0.0.1:8000/v1"))
    }

    @Test fun `LAN http warning is only for a LAN-style http address`() {
        assertEquals(LAN_HTTP_WARNING, lanHttpWarning("http://pc:8000"))
        assertNull(lanHttpWarning("http://127.0.0.1:8000"))
        assertNull(lanHttpWarning("https://pc:8000"))
        assertNull(lanHttpWarning("http://example.com"))
    }

    @Test fun `LAN http warning stays while an IP address is still being typed`() {
        for (partial in listOf("http://192", "http://192.", "http://192.168", "http://192.168.", "http://192.168.1", "http://10.", "http://172.16")) {
            assertEquals(partial, LAN_HTTP_WARNING, lanHttpWarning(partial))
        }
        assertEquals(LAN_HTTP_WARNING, lanHttpWarning("http://192.168.1.10"))
        assertNull(lanHttpWarning("http://8.8.8.8"))
    }

    private class PeerSocket(private val peer: InetAddress) : Socket() {
        override fun getInetAddress(): InetAddress = peer
    }

    private fun serve(response: String): ServerSocket {
        val server = ServerSocket(0)
        thread(isDaemon = true) {
            try {
                server.accept().use { socket ->
                    val input = socket.getInputStream().bufferedReader()
                    while (input.readLine().orEmpty().isNotEmpty()) { /* headers */ }
                    socket.getOutputStream().apply { write(response.toByteArray()); flush() }
                }
            } catch (_: Exception) {
            }
        }
        return server
    }

    private fun selfSigned(): X509Certificate {
        val dir = kotlin.io.path.createTempDirectory("budgie-ca").toFile()
        try {
            val key = dir.resolve("key.pem")
            val cert = dir.resolve("cert.pem")
            val proc = ProcessBuilder(
                "openssl", "req", "-x509", "-newkey", "rsa:2048", "-keyout", key.path, "-out", cert.path,
                "-days", "1", "-nodes", "-subj", "/CN=budgie-test",
            ).redirectErrorStream(true).start()
            val out = proc.inputStream.bufferedReader().readText()
            assertEquals(out, 0, proc.waitFor())
            return cert.inputStream().use { CertificateFactory.getInstance("X.509").generateCertificate(it) as X509Certificate }
        } finally {
            dir.deleteRecursively()
        }
    }
}
