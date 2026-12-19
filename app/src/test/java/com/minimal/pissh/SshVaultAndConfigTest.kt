package com.minimal.pissh

import com.jcraft.jsch.HostKey
import com.jcraft.jsch.JSch
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.util.Base64

class SshVaultAndConfigTest {

    @Test
    fun `snippets serialize and deserialize round-trip including scoped and starter snippets`() {
        val starters = defaultStarterSnippets()
        assertEquals(4, starters.size)

        val custom = listOf(
            CommandSnippet("s1", "Update", "sudo apt update", autoExecute = true, profileId = null),
            CommandSnippet("s2", "Tail Logs", "journalctl -f", autoExecute = false, profileId = 2)
        )
        val json = serializeSnippets(custom)
        val parsed = deserializeSnippets(json)
        assertEquals(custom, parsed)
    }

    @Test
    fun `stored keys serialize using encrypt and decrypt hooks`() {
        val keys = listOf(
            StoredSshKey(
                id = "k1",
                name = "Homelab",
                privateKey = "PRIVATE_DATA",
                passphrase = "secret",
                publicKey = "ssh-ed25519 AAAA test",
                keyType = "ssh-ed25519",
                fingerprintSha256 = "SHA256:abc"
            )
        )
        val json = serializeStoredKeys(keys) { plain -> "ENC($plain)" }
        assertTrue(json.contains("ENC(PRIVATE_DATA)"))
        assertTrue(json.contains("ENC(secret)"))

        val loaded = deserializeStoredKeys(json) { cipher ->
            cipher.removePrefix("ENC(").removeSuffix(")")
        }
        assertEquals(keys, loaded)
    }

    @Test
    fun `port forward rules serialize round-trip and validate Android port constraints`() {
        assertNull(validatePortForwardRule(8080, "127.0.0.1", 80))
        assertNotNull(validatePortForwardRule(80, "127.0.0.1", 80))
        assertNotNull(validatePortForwardRule(70000, "127.0.0.1", 80))
        assertNotNull(validatePortForwardRule(8080, "   ", 80))
        assertNotNull(validatePortForwardRule(8080, "127.0.0.1", 0))
        assertNotNull(validatePortForwardRule(8080, "127.0.0.1", 65536))

        val rules = listOf(
            PortForwardRule("pf1", "Pi-hole", 8080, "127.0.0.1", 80, autoStart = true),
            PortForwardRule("pf2", "Grafana", 3000, "10.0.0.5", 3000, autoStart = false)
        )
        val json = serializePortForwards(rules)
        assertEquals(rules, deserializePortForwards(json))
    }

    @Test
    fun `SshKeyGenerator generates and inspects unencrypted and encrypted Ed25519 keys`() {
        val plainRes = SshKeyGenerator.generateEd25519Key(
            name = "Test Ed25519",
            passphrase = "",
            comment = "test@pissh"
        )
        assertTrue("Expected key generation success: ${plainRes.exceptionOrNull()}", plainRes.isSuccess)
        val plainKey = plainRes.getOrThrow()
        assertTrue(plainKey.privateKey.contains("PRIVATE KEY"))
        assertTrue(plainKey.publicKey.startsWith("ssh-ed25519 "))
        assertTrue(plainKey.publicKey.endsWith("test@pissh"))
        assertTrue(plainKey.fingerprintSha256.startsWith("SHA256:"))

        val inspectedPlain = SshKeyGenerator.inspectPrivateKey(plainKey.privateKey)
        assertTrue(inspectedPlain.isSuccess)
        assertEquals(plainKey.fingerprintSha256, inspectedPlain.getOrThrow().fingerprintSha256)

        val encRes = SshKeyGenerator.generateEd25519Key(
            name = "Encrypted Ed25519",
            passphrase = "correct-horse-battery-staple",
            comment = "enc@pissh"
        )
        assertTrue("Expected encrypted key generation success: ${encRes.exceptionOrNull()}", encRes.isSuccess)
        val encKey = encRes.getOrThrow()
        val inspectedEnc = SshKeyGenerator.inspectPrivateKey(encKey.privateKey, "correct-horse-battery-staple")
        assertTrue(inspectedEnc.isSuccess)
        assertEquals(encKey.fingerprintSha256, inspectedEnc.getOrThrow().fingerprintSha256)

        val wrongPass = SshKeyGenerator.inspectPrivateKey(encKey.privateKey, "wrong-passphrase")
        assertTrue(wrongPass.isFailure)
    }

    @Test
    fun `KnownHostsStore lists removes and clears entries`() {
        val tempFile = File.createTempFile("pissh_known_hosts_test", ".txt")
        try {
            tempFile.writeText("")
            val gen = SshKeyGenerator.generateEd25519Key("Host Key").getOrThrow()
            val pubKeyB64 = gen.publicKey.split(' ')[1]
            val pubKeyBytes = Base64.getDecoder().decode(pubKeyB64)

            val jsch = JSch()
            jsch.setKnownHosts(tempFile.absolutePath)
            jsch.hostKeyRepository.add(HostKey("pi.local", pubKeyBytes), null)

            val listed = KnownHostsStore.listKnownHosts(tempFile)
            assertEquals(1, listed.size)
            assertEquals("pi.local", listed[0].host)
            assertEquals(gen.fingerprintSha256, listed[0].fingerprintSha256)

            assertTrue(KnownHostsStore.removeKnownHost(tempFile, listed[0]))
            assertTrue(KnownHostsStore.listKnownHosts(tempFile).isEmpty())

            val freshJsch = JSch()
            freshJsch.setKnownHosts(tempFile.absolutePath)
            freshJsch.hostKeyRepository.add(HostKey("pi2.local", pubKeyBytes), null)
            assertEquals(1, KnownHostsStore.listKnownHosts(tempFile).size)
            assertTrue(KnownHostsStore.clearKnownHosts(tempFile))
            assertTrue(KnownHostsStore.listKnownHosts(tempFile).isEmpty())
        } finally {
            tempFile.delete()
        }
    }
}
