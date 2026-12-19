package com.minimal.pissh

import com.jcraft.jsch.ChannelSftp
import com.jcraft.jsch.ChannelShell
import com.jcraft.jsch.HostKey
import com.jcraft.jsch.HostKeyRepository
import com.jcraft.jsch.JSch
import com.jcraft.jsch.Session
import com.jcraft.jsch.SftpProgressMonitor
import com.jcraft.jsch.UIKeyboardInteractive
import com.jcraft.jsch.UserInfo
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.util.Base64
import java.util.Properties

sealed interface AuthMethod {
    data class Password(val password: String) : AuthMethod
    data class PublicKey(
        val privateKeyPem: String,
        val passphrase: String? = null
    ) : AuthMethod
}

data class HostKeyPrompt(
    val host: String,
    val port: Int,
    val keyType: String,
    val fingerprintSha256: String,
    val isMismatch: Boolean,
    val previousFingerprint: String? = null
)

data class SshConnectionConfig(
    val host: String,
    val port: Int = 22,
    val username: String = "pi",
    val authMethod: AuthMethod,
    val connectTimeoutMs: Int = 10_000,
    val initialCols: Int = 80,
    val initialRows: Int = 24,
    val initialWidthPx: Int = 0,
    val initialHeightPx: Int = 0,
    val ptyType: String = "xterm-256color",
    val serverAliveIntervalMs: Int = 30_000,
    val knownHostsFile: File? = null,
    val hostKeyVerifier: ((HostKeyPrompt) -> Boolean)? = null,
    val keyboardInteractivePrompter: ((KeyboardInteractivePrompt) -> List<String>?)? = null
)

class SshClient(
    private val ioScope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
) {
    private val sessionMutex = Mutex()
    private val writeMutex = Mutex()
    private val sftpMutex = Mutex()

    @Volatile
    private var session: Session? = null

    @Volatile
    private var pendingSession: Session? = null

    @Volatile
    private var channelShell: ChannelShell? = null

    @Volatile
    private var sftpChannel: ChannelSftp? = null

    @Volatile
    private var activeTransferChannel: ChannelSftp? = null

    @Volatile
    private var outputStream: OutputStream? = null

    private var readerJob: Job? = null

    private val _incomingBytes = MutableSharedFlow<ByteArray>(
        replay = 0,
        extraBufferCapacity = 256,
        onBufferOverflow = BufferOverflow.SUSPEND
    )
    val incomingBytes: SharedFlow<ByteArray> = _incomingBytes.asSharedFlow()

    private val _isConnected = MutableStateFlow(false)
    val isConnected: StateFlow<Boolean> = _isConnected.asStateFlow()

    private val _disconnectReason = MutableSharedFlow<String?>(
        replay = 0,
        extraBufferCapacity = 4,
        onBufferOverflow = BufferOverflow.DROP_OLDEST
    )
    val disconnectReason: SharedFlow<String?> = _disconnectReason.asSharedFlow()

    suspend fun connect(config: SshConnectionConfig): Result<Unit> = withContext(Dispatchers.IO) {
        sessionMutex.withLock {
            disconnectInternal()
            runCatching {
                configureAndroidCryptoDefaults()
                val jsch = JSch()
                jsch.removeAllIdentity()

                val sessionConfig = Properties().apply {
                    put("HashKnownHosts", "yes")
                }

                val knownHostsFile = config.knownHostsFile
                val verifier = config.hostKeyVerifier
                if (knownHostsFile != null && verifier != null) {
                    knownHostsFile.parentFile?.mkdirs()
                    if (!knownHostsFile.exists()) {
                        knownHostsFile.createNewFile()
                    }
                    jsch.setKnownHosts(knownHostsFile.absolutePath)
                    val baseRepo = jsch.hostKeyRepository
                    sessionConfig["StrictHostKeyChecking"] = "yes"
                    jsch.hostKeyRepository = object : HostKeyRepository {
                        override fun check(host: String, key: ByteArray): Int {
                            val status = baseRepo.check(host, key)
                            if (status == HostKeyRepository.OK) {
                                return HostKeyRepository.OK
                            }
                            val newHostKey = HostKey(host, key)
                            val newFingerprint = formatSha256Fingerprint(key)
                            val prevFingerprint = if (status == HostKeyRepository.CHANGED) {
                                baseRepo.getHostKey(host, newHostKey.type)
                                    ?.firstOrNull()
                                    ?.let { existing ->
                                        runCatching {
                                            formatSha256Fingerprint(Base64.getDecoder().decode(existing.key))
                                        }.getOrElse {
                                            existing.getFingerPrint(jsch)
                                        }
                                    }
                            } else {
                                null
                            }

                            val accepted = verifier.invoke(
                                HostKeyPrompt(
                                    host = config.host.trim(),
                                    port = config.port.coerceIn(1, 65535),
                                    keyType = newHostKey.type,
                                    fingerprintSha256 = newFingerprint,
                                    isMismatch = status == HostKeyRepository.CHANGED,
                                    previousFingerprint = prevFingerprint
                                )
                            )
                            return if (accepted) {
                                if (status == HostKeyRepository.CHANGED) {
                                    runCatching { baseRepo.remove(host, newHostKey.type) }
                                }
                                runCatching { baseRepo.add(newHostKey, null) }
                                HostKeyRepository.OK
                            } else {
                                status
                            }
                        }

                        override fun add(hostkey: HostKey?, userinfo: UserInfo?) {
                            baseRepo.add(hostkey, userinfo)
                        }

                        override fun remove(host: String?, type: String?) {
                            baseRepo.remove(host, type)
                        }

                        override fun remove(host: String?, type: String?, key: ByteArray?) {
                            baseRepo.remove(host, type, key)
                        }

                        override fun getKnownHostsRepositoryID(): String? = baseRepo.knownHostsRepositoryID

                        override fun getHostKey(): Array<HostKey>? = baseRepo.hostKey

                        override fun getHostKey(host: String?, type: String?): Array<HostKey>? =
                            baseRepo.getHostKey(host, type)
                    }
                } else {
                    // Allow seamless LAN IP / Tailscale MagicDNS switching when no verifier is supplied
                    sessionConfig["StrictHostKeyChecking"] = "no"
                }

                when (val auth = config.authMethod) {
                    is AuthMethod.PublicKey -> {
                        val normalizedKey = auth.privateKeyPem.trim()
                        require(normalizedKey.isNotEmpty()) { "Private key cannot be empty." }
                        val keyBytes = normalizedKey.toByteArray(Charsets.UTF_8)
                        val passphraseBytes = auth.passphrase
                            ?.takeIf { it.isNotEmpty() }
                            ?.toByteArray(Charsets.UTF_8)
                        try {
                            jsch.addIdentity("pi-ssh-key", keyBytes, null, passphraseBytes)
                        } finally {
                            keyBytes.fill(0)
                            passphraseBytes?.fill(0)
                        }
                        sessionConfig["PreferredAuthentications"] = "publickey,keyboard-interactive,password"
                    }
                    is AuthMethod.Password -> {
                        sessionConfig["PreferredAuthentications"] = "password,keyboard-interactive"
                    }
                }

                val newSession = jsch.getSession(
                    config.username.trim(),
                    config.host.trim(),
                    config.port.coerceIn(1, 65535)
                ).apply {
                    setConfig(sessionConfig)
                    if (config.authMethod is AuthMethod.Password) {
                        setPassword(config.authMethod.password)
                    }
                    setUserInfo(object : UserInfo, UIKeyboardInteractive {
                        private var autoPasswordTried = false

                        override fun getPassphrase(): String? =
                            (config.authMethod as? AuthMethod.PublicKey)?.passphrase

                        override fun getPassword(): String? =
                            (config.authMethod as? AuthMethod.Password)?.password

                        override fun promptPassword(message: String?): Boolean =
                            config.authMethod is AuthMethod.Password

                        override fun promptPassphrase(message: String?): Boolean =
                            (config.authMethod as? AuthMethod.PublicKey)?.passphrase != null

                        override fun promptYesNo(message: String?): Boolean = false

                        override fun showMessage(message: String?) = Unit

                        override fun promptKeyboardInteractive(
                            destination: String?,
                            name: String?,
                            instruction: String?,
                            prompt: Array<out String>?,
                            echo: BooleanArray?
                        ): Array<String>? {
                            if (prompt == null || prompt.isEmpty()) return emptyArray()
                            val isSingleHiddenPrompt = prompt.size == 1 && (echo == null || echo.isEmpty() || !echo[0])
                            if (config.authMethod is AuthMethod.Password && !autoPasswordTried && isSingleHiddenPrompt) {
                                autoPasswordTried = true
                                return arrayOf(config.authMethod.password)
                            }
                            val prompter = config.keyboardInteractivePrompter ?: return null
                            val fields = prompt.indices.map { idx ->
                                KeyboardInteractiveField(
                                    prompt = prompt[idx],
                                    echo = echo?.getOrNull(idx) ?: true
                                )
                            }
                            return prompter.invoke(
                                KeyboardInteractivePrompt(
                                    host = config.host.trim(),
                                    port = config.port.coerceIn(1, 65535),
                                    name = name.orEmpty(),
                                    instruction = instruction.orEmpty(),
                                    fields = fields
                                )
                            )?.toTypedArray()
                        }
                    })
                    setServerAliveInterval(config.serverAliveIntervalMs.coerceIn(5_000, 300_000))
                    setServerAliveCountMax(3)
                    timeout = config.connectTimeoutMs
                }

                pendingSession = newSession
                try {
                    newSession.connect(config.connectTimeoutMs)

                    val shell = (newSession.openChannel("shell") as ChannelShell).apply {
                        setPty(true)
                        setPtyType(config.ptyType.ifBlank { "xterm-256color" })
                        setPtySize(
                            config.initialCols.coerceAtLeast(20),
                            config.initialRows.coerceAtLeast(5),
                            config.initialWidthPx.coerceAtLeast(0),
                            config.initialHeightPx.coerceAtLeast(0)
                        )
                    }

                    val inputStream = shell.inputStream
                    val outStream = shell.outputStream

                    shell.connect(config.connectTimeoutMs)

                    session = newSession
                    channelShell = shell
                    outputStream = outStream
                    _isConnected.value = true

                    startStreamReader(inputStream)
                } finally {
                    if (pendingSession === newSession) {
                        pendingSession = null
                    }
                }
            }.onFailure {
                cleanupResources()
            }
        }
    }

    private fun startStreamReader(inputStream: InputStream) {
        readerJob = ioScope.launch {
            val buffer = ByteArray(16384)
            var errorMessage: String? = null
            try {
                while (isActive) {
                    val bytesRead = inputStream.read(buffer)
                    if (bytesRead == -1) break
                    if (bytesRead > 0) {
                        val available = runCatching { inputStream.available() }.getOrDefault(0)
                        if (available <= 0) {
                            _incomingBytes.emit(buffer.copyOfRange(0, bytesRead))
                        } else {
                            val out = java.io.ByteArrayOutputStream(bytesRead + available.coerceAtMost(49152))
                            out.write(buffer, 0, bytesRead)
                            while (out.size() < 65536) {
                                val nextAvail = runCatching { inputStream.available() }.getOrDefault(0)
                                if (nextAvail <= 0) break
                                val toRead = minOf(buffer.size, nextAvail, 65536 - out.size())
                                val extraRead = inputStream.read(buffer, 0, toRead)
                                if (extraRead <= 0) break
                                out.write(buffer, 0, extraRead)
                            }
                            _incomingBytes.emit(out.toByteArray())
                        }
                    }
                }
            } catch (e: Exception) {
                if (_isConnected.value) {
                    errorMessage = e.localizedMessage ?: "SSH stream interrupted"
                }
            } finally {
                val wasConnected = _isConnected.value
                cleanupResources()
                if (wasConnected) {
                    _disconnectReason.tryEmit(errorMessage)
                }
            }
        }
    }

    fun resizePty(cols: Int, rows: Int, widthPx: Int, heightPx: Int) {
        val safeCols = cols.coerceAtLeast(20)
        val safeRows = rows.coerceAtLeast(5)
        val safeWidth = widthPx.coerceAtLeast(0)
        val safeHeight = heightPx.coerceAtLeast(0)
        ioScope.launch {
            runCatching {
                val shell = channelShell
                if (shell != null && shell.isConnected) {
                    shell.setPtySize(safeCols, safeRows, safeWidth, safeHeight)
                }
            }
        }
    }

    suspend fun sendRaw(bytes: ByteArray): Result<Unit> = writeMutex.withLock {
        withContext(Dispatchers.IO) {
            runCatching {
                val out = outputStream ?: error("SSH stream is not connected")
                out.write(bytes)
                out.flush()
            }
        }
    }

    suspend fun sendCommand(command: String): Result<Unit> {
        val payload = if (command.endsWith("\r") || command.endsWith("\n")) {
            command
        } else {
            "$command\r"
        }
        return sendRaw(payload.toByteArray(Charsets.UTF_8))
    }

    private fun getOrOpenBrowseSftpLocked(): ChannelSftp {
        val existing = sftpChannel
        if (existing != null && existing.isConnected) return existing
        val activeSession = session?.takeIf { it.isConnected } ?: error("SSH session is not connected")
        val opened = (activeSession.openChannel("sftp") as ChannelSftp).apply {
            connect(10_000)
        }
        sftpChannel = opened
        return opened
    }

    suspend fun sftpListDirectory(path: String? = null): Result<Pair<String, List<SftpFileEntry>>> =
        sftpMutex.withLock {
            withContext(Dispatchers.IO) {
                runCatching {
                    val sftp = getOrOpenBrowseSftpLocked()
                    val targetPath = path?.trim()?.takeIf { it.isNotEmpty() } ?: sftp.pwd()
                    val normalizedDir = if (targetPath.length > 1) targetPath.trimEnd('/') else targetPath
                    val rawEntries = sftp.ls(normalizedDir)
                    val entries = buildList {
                        for (item in rawEntries) {
                            val name = item.filename ?: continue
                            if (name == "." || name == "..") continue
                            val attrs = item.attrs
                            val fullPath = if (normalizedDir == "/") "/$name" else "$normalizedDir/$name"
                            add(
                                SftpFileEntry(
                                    name = name,
                                    fullPath = fullPath,
                                    isDirectory = attrs?.isDir == true,
                                    isSymlink = attrs?.isLink == true,
                                    sizeBytes = attrs?.size ?: 0L,
                                    modifiedEpochSec = (attrs?.mTime ?: 0).toLong(),
                                    permissions = attrs?.permissionsString.orEmpty()
                                )
                            )
                        }
                    }.sortedWith(compareByDescending<SftpFileEntry> { it.isDirectory }.thenBy { it.name.lowercase() })
                    normalizedDir to entries
                }.onFailure {
                    if (sftpChannel?.isConnected != true) {
                        sftpChannel = null
                    }
                }
            }
        }

    suspend fun sftpMakeDir(remotePath: String): Result<Unit> =
        sftpMutex.withLock {
            withContext(Dispatchers.IO) {
                runCatching {
                    val sftp = getOrOpenBrowseSftpLocked()
                    sftp.mkdir(remotePath)
                }
            }
        }

    suspend fun sftpDelete(remotePath: String, isDirectory: Boolean): Result<Unit> =
        sftpMutex.withLock {
            withContext(Dispatchers.IO) {
                runCatching {
                    val sftp = getOrOpenBrowseSftpLocked()
                    if (isDirectory) {
                        sftp.rmdir(remotePath)
                    } else {
                        sftp.rm(remotePath)
                    }
                }
            }
        }

    suspend fun sftpDownload(
        remotePath: String,
        outputStream: OutputStream,
        totalBytesHint: Long,
        onProgress: (Long, Long) -> Unit
    ): Result<Long> = withContext(Dispatchers.IO) {
        val activeSession = session?.takeIf { it.isConnected }
            ?: return@withContext Result.failure(IllegalStateException("SSH session is not connected"))
        val coroutineCtx = currentCoroutineContext()
        var transferChannel: ChannelSftp? = null
        try {
            transferChannel = (activeSession.openChannel("sftp") as ChannelSftp).apply {
                connect(10_000)
            }
            activeTransferChannel = transferChannel
            var transferred = 0L
            var lastReported = -1L
            var expectedTotal = totalBytesHint.coerceAtLeast(0L)
            onProgress(0L, expectedTotal)

            val monitor = object : SftpProgressMonitor {
                override fun init(op: Int, src: String?, dest: String?, max: Long) {
                    if (max > 0L) {
                        expectedTotal = max
                    }
                    onProgress(0L, expectedTotal)
                }

                override fun count(count: Long): Boolean {
                    transferred += count
                    if (lastReported < 0L || transferred - lastReported >= 32L * 1024L) {
                        lastReported = transferred
                        onProgress(transferred, maxOf(expectedTotal, transferred))
                    }
                    return coroutineCtx.isActive
                }

                override fun end() {
                    onProgress(transferred, maxOf(expectedTotal, transferred))
                }
            }

            transferChannel.get(remotePath, outputStream, monitor)
            outputStream.flush()
            Result.success(transferred)
        } catch (e: Exception) {
            Result.failure(e)
        } finally {
            if (activeTransferChannel === transferChannel) {
                activeTransferChannel = null
            }
            runCatching { transferChannel?.disconnect() }
        }
    }

    suspend fun sftpUpload(
        inputStream: InputStream,
        remotePath: String,
        totalBytes: Long,
        onProgress: (Long, Long) -> Unit
    ): Result<Long> = withContext(Dispatchers.IO) {
        val activeSession = session?.takeIf { it.isConnected }
            ?: return@withContext Result.failure(IllegalStateException("SSH session is not connected"))
        val coroutineCtx = currentCoroutineContext()
        var transferChannel: ChannelSftp? = null
        try {
            transferChannel = (activeSession.openChannel("sftp") as ChannelSftp).apply {
                connect(10_000)
            }
            activeTransferChannel = transferChannel
            var transferred = 0L
            var lastReported = -1L
            val expectedTotal = totalBytes.coerceAtLeast(0L)
            onProgress(0L, expectedTotal)

            val monitor = object : SftpProgressMonitor {
                override fun init(op: Int, src: String?, dest: String?, max: Long) {
                    onProgress(0L, expectedTotal)
                }

                override fun count(count: Long): Boolean {
                    transferred += count
                    if (lastReported < 0L || transferred - lastReported >= 32L * 1024L) {
                        lastReported = transferred
                        onProgress(transferred, maxOf(expectedTotal, transferred))
                    }
                    return coroutineCtx.isActive
                }

                override fun end() {
                    onProgress(transferred, maxOf(expectedTotal, transferred))
                }
            }

            transferChannel.put(inputStream, remotePath, monitor, ChannelSftp.OVERWRITE)
            Result.success(transferred)
        } catch (e: Exception) {
            Result.failure(e)
        } finally {
            if (activeTransferChannel === transferChannel) {
                activeTransferChannel = null
            }
            runCatching { transferChannel?.disconnect() }
        }
    }

    fun cancelSftpTransfer() {
        val channel = activeTransferChannel
        activeTransferChannel = null
        if (channel != null) {
            ioScope.launch {
                runCatching { channel.disconnect() }
            }
        }
    }

    suspend fun startLocalPortForward(
        localPort: Int,
        remoteHost: String,
        remotePort: Int
    ): Result<Int> = withContext(Dispatchers.IO) {
        runCatching {
            val validationError = validatePortForwardRule(localPort, remoteHost, remotePort)
            require(validationError == null) { validationError.orEmpty() }
            val activeSession = session?.takeIf { it.isConnected }
                ?: error("SSH session is not connected")
            activeSession.setPortForwardingL("127.0.0.1", localPort, remoteHost.trim(), remotePort)
        }
    }

    suspend fun stopLocalPortForward(localPort: Int): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            session?.delPortForwardingL("127.0.0.1", localPort)
            Unit
        }
    }

    fun cancelPendingConnect() {
        val pending = pendingSession
        pendingSession = null
        if (pending != null) {
            ioScope.launch {
                runCatching { pending.disconnect() }
            }
        }
    }

    fun disconnect() {
        ioScope.launch {
            disconnectInternal()
        }
    }

    fun close() {
        val currentReader = readerJob
        readerJob = null
        currentReader?.cancel()
        cleanupResources()
        ioScope.cancel()
    }

    private suspend fun disconnectInternal() {
        val currentReader = readerJob
        readerJob = null
        // Close streams & sockets first so blocking inputStream.read() unblocks before cancelAndJoin()
        cleanupResources()
        currentReader?.cancelAndJoin()
    }

    private fun cleanupResources() {
        _isConnected.value = false
        runCatching { pendingSession?.disconnect() }
        pendingSession = null
        runCatching { activeTransferChannel?.disconnect() }
        activeTransferChannel = null
        runCatching { sftpChannel?.disconnect() }
        sftpChannel = null
        runCatching { outputStream?.close() }
        outputStream = null
        runCatching { channelShell?.disconnect() }
        channelShell = null
        runCatching { session?.disconnect() }
        session = null
    }

    private fun formatSha256Fingerprint(key: ByteArray): String =
        SshKeyGenerator.formatSha256Fingerprint(key)

    companion object {
        internal fun configureAndroidCryptoDefaults() {
            // Android's JCA does not expose JDK 15's java.security.spec.EdECPoint across API 26-33;
            // wire JSch's lightweight BouncyCastle EdDSA / X25519 implementations so ed25519 keys
            // and curve25519-sha256 KEX work reliably on all Android versions.
            val hasJdk15EdDsa = runCatching {
                Class.forName("java.security.spec.EdECPoint")
            }.isSuccess
            if (!hasJdk15EdDsa) {
                JSch.setConfig("keypairgen.eddsa", "com.jcraft.jsch.bc.KeyPairGenEdDSA")
                JSch.setConfig("ssh-ed25519", "com.jcraft.jsch.bc.SignatureEd25519")
                JSch.setConfig("ssh-ed448", "com.jcraft.jsch.bc.SignatureEd448")
                JSch.setConfig("xdh", "com.jcraft.jsch.bc.XDH")
            }
        }
    }
}
