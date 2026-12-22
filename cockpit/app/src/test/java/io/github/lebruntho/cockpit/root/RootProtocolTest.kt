package io.github.lebruntho.cockpit.root

import org.junit.Assert.*
import org.junit.Test
import java.io.BufferedReader
import java.io.IOException
import java.io.InputStreamReader
import java.io.StringReader
import java.net.ServerSocket
import kotlin.concurrent.thread

class PackagePolicyTest {
    @Test fun `applis ordinaires et CarPlay autorises`() {
        for (p in listOf("com.google.android.youtube", "app.revanced.android.youtube", "app.revanced.android.gms", "com.facebook.orca", "com.android.settings", "co.screenmate.carplay",
            "org.jellyfin.mobile", "io.github.lebruntho.cockpitx", "co.screenmatex.app", "com.android.systemui.plugin"))
            assertTrue(p, PackagePolicy.allowedInPane(p))
    }

    @Test fun `Cockpit, systeme et applis du constructeur exclus`() {
        for (p in listOf("io.github.lebruntho.cockpit", "com.android.systemui", "com.android.launcher3",
            "co.screenmate.fpd", "co.screenmate.settings", "co.screenmate.miscutils", "co.screenmate.carplay.extra",
            "co.screenmate", "co.teslogic", "co.teslogic.server", " co.screenmate.fpd ", ""))
            assertFalse(p, PackagePolicy.allowedInPane(p))
    }
}

class LineIOTest {
    private fun r(s: String) = BufferedReader(StringReader(s))

    @Test fun `lignes simples et fin de flux`() {
        val rd = r("PING\nVD_INFO\r\n\nfin")
        assertEquals("PING", LineIO.readLine(rd))
        assertEquals("VD_INFO", LineIO.readLine(rd))
        assertEquals("", LineIO.readLine(rd))
        assertEquals("fin", LineIO.readLine(rd))
        assertNull(LineIO.readLine(rd))
    }

    @Test fun `1024 caracteres acceptes, 1025 refuses`() {
        assertEquals(1024, LineIO.readLine(r("a".repeat(1024) + "\n"))!!.length)
        try { LineIO.readLine(r("a".repeat(1025) + "\n")); fail() } catch (_: LineIO.LineTooLong) {}
        try { LineIO.readLine(r("a".repeat(100_000))); fail("sans fin de ligne") } catch (_: LineIO.LineTooLong) {}
    }
}

class AuthTest {
    private val token = "ab".repeat(32)

    @Test fun `preuves deterministes, distinctes et liees aux deux nonces`() {
        val a = Auth.nonce(); val s = Auth.nonce()
        assertTrue(Auth.isNonce(a)); assertNotEquals(a, s)
        assertEquals(64, Auth.serverProof(token, a, s).length)
        assertEquals(Auth.serverProof(token, a, s), Auth.serverProof(token, a, s))
        assertNotEquals("étiquettes S / C", Auth.serverProof(token, a, s), Auth.clientProof(token, a, s))
        assertNotEquals(Auth.clientProof(token, a, s), Auth.clientProof(token, s, a))
        assertNotEquals(Auth.clientProof(token, a, s), Auth.clientProof(token, a, Auth.nonce()))
        assertNotEquals(Auth.clientProof(token, a, s), Auth.clientProof("cd".repeat(32), a, s))
        assertFalse(Auth.isNonce("xyz")); assertFalse(Auth.isNonce(a.uppercase() + "0"))
    }

    @Test fun `valeur de reference HMAC-SHA256`() {
        // RFC 4231, cas 2 : clé « Jefe », message « what do ya want for nothing? ».
        val mac = javax.crypto.Mac.getInstance("HmacSHA256")
        mac.init(javax.crypto.spec.SecretKeySpec("Jefe".toByteArray(), "HmacSHA256"))
        val ref = mac.doFinal("what do ya want for nothing?".toByteArray()).joinToString("") { "%02x".format(it) }
        assertEquals("5bdcc146bf60754e6a042426089575c75a003f089d2739839dec58b964ec3843", ref)
    }

    /** Faux assistant minimal (même poignée de main que HelperServer) ; renvoie les lignes vues sur le fil. */
    private fun fakeServer(serverToken: String, seen: MutableList<String>, replyTo: (String) -> String): ServerSocket {
        val ss = ServerSocket(0, 4, Protocol.LOOPBACK)
        thread(isDaemon = true) {
            runCatching {
                ss.accept().use { s ->
                    val rd = BufferedReader(InputStreamReader(s.getInputStream()))
                    val w = s.getOutputStream().bufferedWriter()
                    fun send(l: String) { seen += "S $l"; w.write(l + "\n"); w.flush() }
                    fun recv(): String? = LineIO.readLine(rd)?.also { seen += "C $it" }
                    val nonceA = recv()!!.removePrefix("HELLO ")
                    val nonceS = Auth.nonce()
                    send("CHAL $nonceS ${Auth.serverProof(serverToken, nonceA, nonceS)}")
                    val proof = recv() ?: return@use
                    if (proof != "AUTH ${Auth.clientProof(serverToken, nonceA, nonceS)}") { send("ERR authentification refusée"); return@use }
                    send("OK cockpit-helper 2")
                    while (true) { val l = recv() ?: break; send(replyTo(l)) }
                }
            }
        }
        return ss
    }

    @Test fun `poignee de main complete - le jeton ne circule jamais`() {
        val seen = java.util.concurrent.CopyOnWriteArrayList<String>()
        fakeServer(token, seen) { if (it == "PING") "OK pong" else "ERR inconnu" }.use { ss ->
            HelperClient(token, ss.localPort).use { c ->
                c.connect(2000)
                assertTrue(c.connected)
                assertEquals("pong", c.request("PING"))
                try { c.request("ZZZ"); fail() } catch (e: HelperException) { assertEquals("inconnu", e.message) }
            }
        }
        assertTrue(seen.size >= 4)
        assertTrue("jeton absent du fil", seen.none { it.contains(token) })
    }

    @Test fun `faux assistant refuse - il ne connait pas le jeton`() {
        val seen = java.util.concurrent.CopyOnWriteArrayList<String>()
        fakeServer("ef".repeat(32), seen) { "OK" }.use { ss ->
            val c = HelperClient(token, ss.localPort)
            try { c.connect(2000); fail() } catch (_: HelperException) {}
            assertFalse(c.connected)
        }
        Thread.sleep(50)
        assertTrue("le client n'envoie pas sa preuve à un assistant non prouvé", seen.none { it.startsWith("C AUTH") })
    }

    @Test fun `personne a l ecoute - ConnectException`() {
        val port = ServerSocket(0, 1, Protocol.LOOPBACK).use { it.localPort }
        try { HelperClient(token, port).connect(500); fail() } catch (_: java.net.ConnectException) {} catch (e: IOException) { fail("attendu ConnectException : $e") }
    }
}
