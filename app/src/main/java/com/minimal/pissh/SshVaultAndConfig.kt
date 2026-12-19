package com.minimal.pissh

import com.jcraft.jsch.JSch
import com.jcraft.jsch.KeyPair
import com.jcraft.jsch.jbcrypt.JBCrypt
import org.bouncycastle.crypto.generators.Ed25519KeyPairGenerator
import org.bouncycastle.crypto.params.Ed25519KeyGenerationParameters
import org.bouncycastle.crypto.params.Ed25519PrivateKeyParameters
import org.bouncycastle.crypto.params.Ed25519PublicKeyParameters
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.io.File
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64
import java.util.UUID
import javax.crypto.Cipher
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec

data class KeyboardInteractiveField(
    val prompt: String,
    val echo: Boolean
)

data class KeyboardInteractivePrompt(
    val host: String,
    val port: Int,
    val name: String,
    val instruction: String,
    val fields: List<KeyboardInteractiveField>
)

data class CommandSnippet(
    val id: String,
    val name: String,
    val command: String,
    val autoExecute: Boolean = true,
    val profileId: Int? = null
)

data class StoredSshKey(
    val id: String,
    val name: String,
    val privateKey: String,
    val passphrase: String = "",
    val publicKey: String = "",
    val keyType: String = "",
    val fingerprintSha256: String = ""
)

data class PortForwardRule(
    val id: String,
    val name: String,
    val localPort: Int,
    val remoteHost: String = "127.0.0.1",
    val remotePort: Int,
    val autoStart: Boolean = true
)

data class ActivePortForward(
    val rule: PortForwardRule,
    val boundLocalPort: Int = rule.localPort,
    val isActive: Boolean = false,
    val errorMessage: String? = null
)

data class KnownHostEntry(
    val host: String,
    val isHashed: Boolean,
    val keyType: String,
    val fingerprintSha256: String,
    val rawKeyBase64: String
)

data class SftpFileEntry(
    val name: String,
    val fullPath: String,
    val isDirectory: Boolean,
    val isSymlink: Boolean,
    val sizeBytes: Long,
    val modifiedEpochSec: Long,
    val permissions: String
)

data class SftpUiState(
    val isOpen: Boolean = false,
    val currentPath: String = "",
    val entries: List<SftpFileEntry> = emptyList(),
    val showHidden: Boolean = false,
    val isLoading: Boolean = false,
    val isTransferring: Boolean = false,
    val transferLabel: String = "",
    val transferredBytes: Long = 0L,
    val totalBytes: Long = 0L,
    val errorMessage: String? = null,
    val statusMessage: String? = null
)

fun defaultStarterSnippets(): List<CommandSnippet> = listOf(
    CommandSnippet(
        id = "starter-sysinfo",
        name = "System Info",
        command = "uname -a && uptime && free -h && df -h /",
        autoExecute = true
    ),
    CommandSnippet(
        id = "starter-cputemp",
        name = "CPU Temp",
        command = "cat /sys/class/thermal/thermal_zone0/temp | awk '{printf \"%.1f°C\\n\", \$1/1000}'",
        autoExecute = true
    ),
    CommandSnippet(
        id = "starter-docker",
        name = "Docker PS",
        command = "docker ps --format 'table {{.Names}}\\t{{.Status}}\\t{{.Ports}}'",
        autoExecute = true
    ),
    CommandSnippet(
        id = "starter-tmux",
        name = "Tmux Attach",
        command = "tmux new -A -s main",
        autoExecute = true
    )
)

fun serializeSnippets(snippets: List<CommandSnippet>): String {
    val array = JSONArray()
    for (snippet in snippets) {
        val obj = JSONObject()
            .put("id", snippet.id)
            .put("name", snippet.name)
            .put("command", snippet.command)
            .put("autoExecute", snippet.autoExecute)
        if (snippet.profileId != null) {
            obj.put("profileId", snippet.profileId)
        }
        array.put(obj)
    }
    return array.toString()
}

fun deserializeSnippets(raw: String?): List<CommandSnippet> {
    if (raw.isNullOrBlank()) return emptyList()
    return runCatching {
        val array = JSONArray(raw)
        buildList {
            for (i in 0 until array.length()) {
                val obj = array.optJSONObject(i) ?: continue
                val id = obj.optString("id", "").ifBlank { UUID.randomUUID().toString() }
                val name = obj.optString("name", "").trim()
                val command = obj.optString("command", "")
                if (name.isEmpty() || command.isEmpty()) continue
                val profileId = if (obj.has("profileId") && !obj.isNull("profileId")) {
                    obj.optInt("profileId")
                } else {
                    null
                }
                add(
                    CommandSnippet(
                        id = id,
                        name = name,
                        command = command,
                        autoExecute = obj.optBoolean("autoExecute", true),
                        profileId = profileId
                    )
                )
            }
        }
    }.getOrDefault(emptyList())
}

fun serializeStoredKeys(
    keys: List<StoredSshKey>,
    encrypt: (String) -> String
): String {
    val array = JSONArray()
    for (key in keys) {
        val obj = JSONObject()
            .put("id", key.id)
            .put("name", key.name)
            .put("privateKey", encrypt(key.privateKey))
            .put("passphrase", encrypt(key.passphrase))
            .put("publicKey", key.publicKey)
            .put("keyType", key.keyType)
            .put("fingerprintSha256", key.fingerprintSha256)
        array.put(obj)
    }
    return array.toString()
}

fun deserializeStoredKeys(
    raw: String?,
    decrypt: (String) -> String
): List<StoredSshKey> {
    if (raw.isNullOrBlank()) return emptyList()
    return runCatching {
        val array = JSONArray(raw)
        buildList {
            for (i in 0 until array.length()) {
                val obj = array.optJSONObject(i) ?: continue
                val id = obj.optString("id", "").trim()
                val name = obj.optString("name", "").trim()
                val privateKey = decrypt(obj.optString("privateKey", ""))
                if (id.isEmpty() || privateKey.isBlank()) continue
                add(
                    StoredSshKey(
                        id = id,
                        name = name.ifBlank { "SSH Key" },
                        privateKey = privateKey,
                        passphrase = decrypt(obj.optString("passphrase", "")),
                        publicKey = obj.optString("publicKey", ""),
                        keyType = obj.optString("keyType", ""),
                        fingerprintSha256 = obj.optString("fingerprintSha256", "")
                    )
                )
            }
        }
    }.getOrDefault(emptyList())
}

fun serializePortForwards(rules: List<PortForwardRule>): String {
    val array = JSONArray()
    for (rule in rules) {
        array.put(
            JSONObject()
                .put("id", rule.id)
                .put("name", rule.name)
                .put("localPort", rule.localPort)
                .put("remoteHost", rule.remoteHost)
                .put("remotePort", rule.remotePort)
                .put("autoStart", rule.autoStart)
        )
    }
    return array.toString()
}

fun deserializePortForwards(raw: String?): List<PortForwardRule> {
    if (raw.isNullOrBlank()) return emptyList()
    return runCatching {
        val array = JSONArray(raw)
        buildList {
            for (i in 0 until array.length()) {
                val obj = array.optJSONObject(i) ?: continue
                val id = obj.optString("id", "").ifBlank { UUID.randomUUID().toString() }
                val localPort = obj.optInt("localPort", -1)
                val remoteHost = obj.optString("remoteHost", "127.0.0.1").trim().ifBlank { "127.0.0.1" }
                val remotePort = obj.optInt("remotePort", -1)
                if (validatePortForwardRule(localPort, remoteHost, remotePort) != null) continue
                val name = obj.optString("name", "").trim().ifBlank { ":$localPort → $remotePort" }
                add(
                    PortForwardRule(
                        id = id,
                        name = name,
                        localPort = localPort,
                        remoteHost = remoteHost,
                        remotePort = remotePort,
                        autoStart = obj.optBoolean("autoStart", true)
                    )
                )
            }
        }
    }.getOrDefault(emptyList())
}

fun validatePortForwardRule(
    localPort: Int,
    remoteHost: String,
    remotePort: Int
): String? = when {
    localPort !in 1024..65535 -> "Local port must be between 1024 and 65535 (Android restricts ports below 1024)."
    remoteHost.trim().isEmpty() -> "Remote host cannot be empty."
    remotePort !in 1..65535 -> "Remote port must be between 1 and 65535."
    else -> null
}

object SshKeyGenerator {

    data class InspectedKeyInfo(
        val keyType: String,
        val publicKey: String,
        val fingerprintSha256: String
    )

    fun formatSha256Fingerprint(keyBlob: ByteArray): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(keyBlob)
        return "SHA256:" + Base64.getEncoder().withoutPadding().encodeToString(digest)
    }

    fun generateEd25519Key(
        name: String,
        passphrase: String = "",
        comment: String = "pissh@android"
    ): Result<StoredSshKey> = runCatching {
        SshClient.configureAndroidCryptoDefaults()
        val random = SecureRandom()
        val generator = Ed25519KeyPairGenerator()
        generator.init(Ed25519KeyGenerationParameters(random))
        val pair = generator.generateKeyPair()
        val privateParams = pair.private as Ed25519PrivateKeyParameters
        val publicParams = pair.public as Ed25519PublicKeyParameters

        val seed32 = privateParams.encoded
        val pub32 = publicParams.encoded
        val priv64 = ByteArray(64)
        System.arraycopy(seed32, 0, priv64, 0, 32)
        System.arraycopy(pub32, 0, priv64, 32, 32)

        val safeComment = comment.trim().ifBlank { "pissh@android" }
        val passBytes = passphrase.takeIf { it.isNotEmpty() }?.toByteArray(Charsets.UTF_8)
        var derivedKeyIv: ByteArray? = null
        var privateSection: ByteArray? = null
        try {
            val pubBlob = ByteArrayOutputStream().use { bos ->
                DataOutputStream(bos).use { dos ->
                    dos.writeSshString("ssh-ed25519".toByteArray(Charsets.UTF_8))
                    dos.writeSshString(pub32)
                }
                bos.toByteArray()
            }

            val fingerprint = formatSha256Fingerprint(pubBlob)
            val publicKeyLine = "ssh-ed25519 ${Base64.getEncoder().encodeToString(pubBlob)} $safeComment"

            val isEncrypted = passBytes != null
            val cipherName = if (isEncrypted) "aes256-ctr" else "none"
            val kdfName = if (isEncrypted) "bcrypt" else "none"
            val blockSize = if (isEncrypted) 16 else 8

            val kdfOptions = if (isEncrypted) {
                val salt = ByteArray(16).also { random.nextBytes(it) }
                val rounds = 16
                val bcrypt = JBCrypt()
                bcrypt.init(salt, rounds)
                derivedKeyIv = bcrypt.getKey(passBytes!!, 48) // 32-byte key + 16-byte IV
                ByteArrayOutputStream().use { bos ->
                    DataOutputStream(bos).use { dos ->
                        dos.writeSshString(salt)
                        dos.writeInt(rounds)
                    }
                    bos.toByteArray()
                }
            } else {
                ByteArray(0)
            }

            val checkInt = random.nextInt()
            privateSection = ByteArrayOutputStream().use { bos ->
                DataOutputStream(bos).use { dos ->
                    dos.writeInt(checkInt)
                    dos.writeInt(checkInt)
                    dos.writeSshString("ssh-ed25519".toByteArray(Charsets.UTF_8))
                    dos.writeSshString(pub32)
                    dos.writeSshString(priv64)
                    dos.writeSshString(safeComment.toByteArray(Charsets.UTF_8))
                    val remainder = bos.size() % blockSize
                    if (remainder != 0) {
                        val padLen = blockSize - remainder
                        for (i in 1..padLen) {
                            dos.writeByte(i)
                        }
                    }
                }
                bos.toByteArray()
            }

            val encryptedSection = if (isEncrypted) {
                val keyBytes = derivedKeyIv!!.copyOfRange(0, 32)
                val ivBytes = derivedKeyIv.copyOfRange(32, 48)
                try {
                    val cipher = Cipher.getInstance("AES/CTR/NoPadding")
                    cipher.init(
                        Cipher.ENCRYPT_MODE,
                        SecretKeySpec(keyBytes, "AES"),
                        IvParameterSpec(ivBytes)
                    )
                    cipher.doFinal(privateSection)
                } finally {
                    keyBytes.fill(0)
                    ivBytes.fill(0)
                }
            } else {
                privateSection
            }

            val fullBlob = ByteArrayOutputStream().use { bos ->
                DataOutputStream(bos).use { dos ->
                    dos.write("openssh-key-v1\u0000".toByteArray(Charsets.US_ASCII))
                    dos.writeSshString(cipherName.toByteArray(Charsets.US_ASCII))
                    dos.writeSshString(kdfName.toByteArray(Charsets.US_ASCII))
                    dos.writeSshString(kdfOptions)
                    dos.writeInt(1)
                    dos.writeSshString(pubBlob)
                    dos.writeSshString(encryptedSection)
                }
                bos.toByteArray()
            }

            val b64 = Base64.getEncoder().encodeToString(fullBlob)
            val privateKeyPem = buildString {
                appendLine("-----BEGIN OPENSSH PRIVATE KEY-----")
                var pos = 0
                while (pos < b64.length) {
                    val end = (pos + 70).coerceAtMost(b64.length)
                    appendLine(b64.substring(pos, end))
                    pos = end
                }
                append("-----END OPENSSH PRIVATE KEY-----\n")
            }

            StoredSshKey(
                id = UUID.randomUUID().toString(),
                name = name.trim().ifBlank { "Ed25519 Key" },
                privateKey = privateKeyPem,
                passphrase = passphrase,
                publicKey = publicKeyLine,
                keyType = "ssh-ed25519",
                fingerprintSha256 = fingerprint
            )
        } finally {
            seed32.fill(0)
            priv64.fill(0)
            passBytes?.fill(0)
            derivedKeyIv?.fill(0)
            privateSection?.fill(0)
        }
    }

    private fun DataOutputStream.writeSshString(bytes: ByteArray) {
        writeInt(bytes.size)
        write(bytes)
    }

    fun inspectPrivateKey(
        privateKeyPem: String,
        passphrase: String? = null
    ): Result<InspectedKeyInfo> = runCatching {
        SshClient.configureAndroidCryptoDefaults()
        val normalized = privateKeyPem.trim()
        require(normalized.isNotEmpty()) { "Private key cannot be empty." }
        val keyBytes = normalized.toByteArray(Charsets.UTF_8)
        val passBytes = passphrase?.takeIf { it.isNotEmpty() }?.toByteArray(Charsets.UTF_8)
        var keyPair: KeyPair? = null
        try {
            keyPair = KeyPair.load(JSch(), keyBytes, null)
            if (keyPair.isEncrypted && passBytes != null) {
                val decrypted = keyPair.decrypt(passBytes)
                require(decrypted) { "Incorrect passphrase for encrypted private key." }
            }
            val keyType = runCatching { keyPair.keyTypeString }.getOrNull().orEmpty().ifBlank {
                when (keyPair.keyType) {
                    KeyPair.ED25519 -> "ssh-ed25519"
                    KeyPair.ED448 -> "ssh-ed448"
                    KeyPair.RSA -> "ssh-rsa"
                    KeyPair.ECDSA -> "ecdsa"
                    KeyPair.DSA -> "ssh-dss"
                    else -> "ssh-key"
                }
            }
            val blob = runCatching { keyPair.publicKeyBlob }.getOrNull()
            val fingerprint = if (blob != null && blob.isNotEmpty()) {
                formatSha256Fingerprint(blob)
            } else {
                ""
            }
            val publicKey = if (blob != null && blob.isNotEmpty()) {
                val pubOut = ByteArrayOutputStream()
                runCatching { keyPair.writePublicKey(pubOut, keyPair.publicKeyComment ?: "pissh@android") }
                pubOut.toString(Charsets.UTF_8.name()).trim()
            } else {
                ""
            }
            InspectedKeyInfo(
                keyType = keyType,
                publicKey = publicKey,
                fingerprintSha256 = fingerprint
            )
        } finally {
            keyBytes.fill(0)
            passBytes?.fill(0)
            keyPair?.dispose()
        }
    }
}

object KnownHostsStore {

    fun listKnownHosts(file: File): List<KnownHostEntry> {
        if (!file.exists() || file.length() == 0L) return emptyList()
        return runCatching {
            val jsch = JSch()
            jsch.setKnownHosts(file.absolutePath)
            val entries = jsch.hostKeyRepository.hostKey ?: return@runCatching emptyList()
            entries.map { hk ->
                val rawBase64 = hk.key.orEmpty()
                val fingerprint = runCatching {
                    SshKeyGenerator.formatSha256Fingerprint(Base64.getDecoder().decode(rawBase64))
                }.getOrElse {
                    hk.getFingerPrint(jsch).orEmpty()
                }
                val hostStr = hk.host.orEmpty()
                KnownHostEntry(
                    host = hostStr,
                    isHashed = hostStr.startsWith("|1|"),
                    keyType = hk.type.orEmpty(),
                    fingerprintSha256 = fingerprint,
                    rawKeyBase64 = rawBase64
                )
            }
        }.getOrDefault(emptyList())
    }

    fun removeKnownHost(file: File, entry: KnownHostEntry): Boolean {
        if (!file.exists()) return false
        return runCatching {
            val jsch = JSch()
            jsch.setKnownHosts(file.absolutePath)
            val keyBytes = Base64.getDecoder().decode(entry.rawKeyBase64)
            jsch.hostKeyRepository.remove(entry.host, entry.keyType, keyBytes)
            true
        }.getOrDefault(false)
    }

    fun clearKnownHosts(file: File): Boolean = runCatching {
        if (file.exists()) {
            file.writeText("")
        }
        true
    }.getOrDefault(false)
}
