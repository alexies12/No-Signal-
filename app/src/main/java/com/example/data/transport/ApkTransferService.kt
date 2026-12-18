package com.example.data.transport

import android.content.Context
import android.content.Intent
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.os.Build
import android.util.Log
import androidx.core.content.FileProvider
import androidx.core.content.pm.PackageInfoCompat
import com.example.data.crypto.IdentityCrypto
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.InputStream
import java.net.Inet4Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.NetworkInterface
import java.net.ServerSocket
import java.net.Socket
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.concurrent.ConcurrentHashMap

data class LocalApkInfo(
    val versionCode: Long,
    val versionName: String,
    val sizeBytes: Long,
    val sha256Hex: String,
    val isUniversal: Boolean
)

/**
 * Streams a standalone installed APK between two phones connected over Wi-Fi Direct on TCP port 8889.
 * Every transfer is gated by a short-lived single-use random token, verified against a SHA-256 hash,
 * and verified against the currently installed app's package name, version code, and signing certificate
 * before Android's package installer is ever invoked.
 */
class ApkTransferService(context: Context) {

    companion object {
        private const val TAG = "ApkTransferService"
        const val PORT = 8889
        const val MAX_APK_BYTES = 150L * 1024L * 1024L // 150 MB guard
        const val MIN_APK_BYTES = 1024L
        private const val TOKEN_TTL_MS = 5L * 60L * 1000L
        private const val MAX_ACTIVE_TOKENS = 8
        private const val MAX_CONCURRENT_STREAMS = 3
        private const val BUFFER_SIZE = 32 * 1024
        private const val CONNECT_TIMEOUT_MS = 6000
        private const val SOCKET_TIMEOUT_MS = 30_000
        private const val MAX_TOKEN_LINE_BYTES = 128
        private const val P2P_SUBNET_PREFIX = "192.168.49."
        private const val UPDATES_DIR_NAME = "updates"
        private const val STAGED_APK_NAME = "nosignal-update.apk"
        private const val STAGED_PART_NAME = "nosignal-update.apk.part"

        fun updatesDir(context: Context): File = File(context.cacheDir, UPDATES_DIR_NAME)

        fun clearStagedUpdates(context: Context) {
            try {
                val dir = updatesDir(context)
                if (dir.isDirectory) {
                    dir.listFiles()?.forEach { it.delete() }
                }
            } catch (_: Exception) {
            }
        }

        fun getCurrentVersionCode(context: Context): Long {
            val info = getInstalledPackageInfo(context, withSignatures = false) ?: return 0L
            return PackageInfoCompat.getLongVersionCode(info)
        }

        fun getCurrentVersionName(context: Context): String {
            val info = getInstalledPackageInfo(context, withSignatures = false) ?: return ""
            return info.versionName.orEmpty().trim()
        }

        fun isUniversalApk(context: Context): Boolean {
            val appInfo = context.applicationInfo
            if (!appInfo.splitPublicSourceDirs.isNullOrEmpty()) return false
            val file = File(appInfo.sourceDir)
            return file.isFile && file.canRead() && file.length() in MIN_APK_BYTES..MAX_APK_BYTES
        }

        fun canRequestPackageInstalls(context: Context): Boolean {
            return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                context.packageManager.canRequestPackageInstalls()
            } else {
                true
            }
        }

        /**
         * Launches Android's built-in system installer for a verified staged APK using FileProvider.
         * Never installs silently; the user always reviews and confirms the update.
         */
        fun launchInstaller(context: Context, apkFile: File): Boolean {
            return try {
                val expectedDir = updatesDir(context).canonicalPath + File.separator
                if (!apkFile.canonicalPath.startsWith(expectedDir) || !apkFile.isFile) return false
                val uri = FileProvider.getUriForFile(
                    context,
                    "${context.packageName}.fileprovider",
                    apkFile
                )
                val intent = Intent(Intent.ACTION_VIEW).apply {
                    setDataAndType(uri, "application/vnd.android.package-archive")
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_GRANT_READ_URI_PERMISSION)
                }
                context.startActivity(intent)
                true
            } catch (e: Exception) {
                Log.w(TAG, "Could not launch system package installer: ${e.message}")
                false
            }
        }

        fun isValidSha256Hex(value: String): Boolean {
            return value.length == 64 && value.all { it in '0'..'9' || it in 'a'..'f' }
        }

        fun isValidTokenHex(value: String): Boolean {
            return value.length in 32..64 && value.all { it in '0'..'9' || it in 'a'..'f' }
        }

        fun isAllowedPeerIp(ip: String): Boolean {
            val clean = ip.trim().substringBefore('%')
            if (clean.isBlank() || clean.startsWith("127.") || clean == "0.0.0.0") return false
            val parts = clean.split('.')
            if (parts.size != 4) return false
            return parts.all { part ->
                val num = part.toIntOrNull()
                num != null && num in 0..255
            }
        }

        fun verifyDownloadedApk(context: Context, apkFile: File): Result<Pair<Long, String>> {
            val expectedDir = updatesDir(context).canonicalPath + File.separator
            if (!apkFile.canonicalPath.startsWith(expectedDir) || !apkFile.isFile) {
                return Result.failure(IllegalArgumentException("Update file is missing."))
            }

            val installedInfo = getInstalledPackageInfo(context, withSignatures = true)
                ?: return Result.failure(IllegalStateException("Could not inspect installed app."))
            val installedVersion = PackageInfoCompat.getLongVersionCode(installedInfo)
            val installedSigners = extractSigningCertDigests(installedInfo)
            if (installedSigners.isEmpty()) {
                return Result.failure(IllegalStateException("Could not verify installed signing key."))
            }

            val archiveInfo = getArchivePackageInfo(context, apkFile.absolutePath)
                ?: return Result.failure(IllegalArgumentException("Update file is corrupted or unreadable."))

            if (archiveInfo.packageName != context.packageName) {
                return Result.failure(SecurityException("Update rejected: package ID does not match No Signal."))
            }

            val archiveVersion = PackageInfoCompat.getLongVersionCode(archiveInfo)
            if (archiveVersion <= installedVersion) {
                return Result.failure(IllegalArgumentException("Update is not newer than the installed version."))
            }

            val archiveSigners = extractSigningCertDigests(archiveInfo)
            val matches = archiveSigners.isNotEmpty() &&
                archiveSigners.size == installedSigners.size &&
                archiveSigners.all { candidate ->
                    installedSigners.any { expected -> MessageDigest.isEqual(candidate, expected) }
                }
            if (!matches) {
                return Result.failure(SecurityException("Update rejected: signing certificate does not match this app."))
            }

            val archiveVersionName = archiveInfo.versionName.orEmpty().trim().ifBlank { archiveVersion.toString() }
            return Result.success(archiveVersion to archiveVersionName)
        }

        @Suppress("DEPRECATION")
        private fun getInstalledPackageInfo(context: Context, withSignatures: Boolean): PackageInfo? {
            return try {
                val pm = context.packageManager
                if (!withSignatures) {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                        pm.getPackageInfo(context.packageName, PackageManager.PackageInfoFlags.of(0L))
                    } else {
                        pm.getPackageInfo(context.packageName, 0)
                    }
                } else {
                    when {
                        Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU -> {
                            pm.getPackageInfo(
                                context.packageName,
                                PackageManager.PackageInfoFlags.of(PackageManager.GET_SIGNING_CERTIFICATES.toLong())
                            )
                        }
                        Build.VERSION.SDK_INT >= Build.VERSION_CODES.P -> {
                            pm.getPackageInfo(context.packageName, PackageManager.GET_SIGNING_CERTIFICATES)
                        }
                        else -> {
                            pm.getPackageInfo(context.packageName, PackageManager.GET_SIGNATURES)
                        }
                    }
                }
            } catch (e: Exception) {
                Log.w(TAG, "getInstalledPackageInfo failed: ${e.message}")
                null
            }
        }

        @Suppress("DEPRECATION")
        private fun getArchivePackageInfo(context: Context, path: String): PackageInfo? {
            return try {
                val pm = context.packageManager
                when {
                    Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU -> {
                        pm.getPackageArchiveInfo(
                            path,
                            PackageManager.PackageInfoFlags.of(PackageManager.GET_SIGNING_CERTIFICATES.toLong())
                        )
                    }
                    Build.VERSION.SDK_INT >= Build.VERSION_CODES.P -> {
                        pm.getPackageArchiveInfo(path, PackageManager.GET_SIGNING_CERTIFICATES)
                    }
                    else -> {
                        pm.getPackageArchiveInfo(path, PackageManager.GET_SIGNATURES)
                    }
                }
            } catch (e: Exception) {
                Log.w(TAG, "getArchivePackageInfo failed: ${e.message}")
                null
            }
        }

        @Suppress("DEPRECATION")
        private fun extractSigningCertDigests(info: PackageInfo): List<ByteArray> {
            val signatures = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                info.signingInfo?.apkContentsSigners
            } else {
                info.signatures
            } ?: return emptyList()
            val digest = MessageDigest.getInstance("SHA-256")
            return signatures.map { sig -> digest.digest(sig.toByteArray()) }
        }
    }

    private val appContext = context.applicationContext
    private val secureRandom = SecureRandom()
    private val streamSemaphore = Semaphore(MAX_CONCURRENT_STREAMS)
    private val activeTokens = ConcurrentHashMap<String, Long>()

    @Volatile
    private var serverSocket: ServerSocket? = null
    @Volatile
    private var cachedApkInfo: LocalApkInfo? = null
    private var serverJob: Job? = null
    private var idleShutdownJob: Job? = null

    suspend fun getLocalApkInfo(): LocalApkInfo? = withContext(Dispatchers.IO) {
        cachedApkInfo?.let { return@withContext it }
        val universal = isUniversalApk(appContext)
        val versionCode = getCurrentVersionCode(appContext)
        val versionName = getCurrentVersionName(appContext)
        if (!universal || versionCode <= 0L) {
            return@withContext LocalApkInfo(versionCode, versionName, 0L, "", isUniversal = false)
        }
        val apkFile = File(appContext.applicationInfo.sourceDir)
        val size = apkFile.length()
        if (size !in MIN_APK_BYTES..MAX_APK_BYTES) return@withContext null

        val digest = MessageDigest.getInstance("SHA-256")
        val buf = ByteArray(BUFFER_SIZE)
        BufferedInputStream(FileInputStream(apkFile), BUFFER_SIZE).use { input ->
            while (true) {
                val read = input.read(buf)
                if (read == -1) break
                digest.update(buf, 0, read)
            }
        }
        val shaHex = IdentityCrypto.toHex(digest.digest()).lowercase()
        val info = LocalApkInfo(versionCode, versionName, size, shaHex, isUniversal = true)
        cachedApkInfo = info
        info
    }

    fun issueTokenAndEnsureServer(scope: CoroutineScope): String {
        pruneExpiredTokens()
        while (activeTokens.size >= MAX_ACTIVE_TOKENS) {
            val oldest = activeTokens.entries.minByOrNull { it.value }?.key ?: break
            activeTokens.remove(oldest)
        }
        val bytes = ByteArray(24) // 192-bit random token
        secureRandom.nextBytes(bytes)
        val token = IdentityCrypto.toHex(bytes).lowercase()
        activeTokens[token] = System.currentTimeMillis() + TOKEN_TTL_MS

        ensureServerRunning(scope)
        scheduleIdleShutdown(scope)
        return token
    }

    private fun ensureServerRunning(scope: CoroutineScope) {
        if (serverJob?.isActive == true) return
        serverJob = scope.launch(Dispatchers.IO) {
            val socket = try {
                ServerSocket().apply {
                    reuseAddress = true
                    bind(InetSocketAddress(PORT))
                }
            } catch (e: Exception) {
                Log.w(TAG, "Could not bind APK transfer server on port $PORT: ${e.message}")
                return@launch
            }
            serverSocket = socket
            try {
                while (isActive && !socket.isClosed) {
                    val client = try {
                        socket.accept()
                    } catch (_: Exception) {
                        if (socket.isClosed) break
                        continue
                    }
                    launch(Dispatchers.IO) {
                        streamSemaphore.withPermit {
                            handleClient(client)
                        }
                    }
                }
            } finally {
                closeServerSocket()
            }
        }
    }

    private fun scheduleIdleShutdown(scope: CoroutineScope) {
        idleShutdownJob?.cancel()
        idleShutdownJob = scope.launch(Dispatchers.IO) {
            delay(TOKEN_TTL_MS + 10_000L)
            pruneExpiredTokens()
            if (activeTokens.isEmpty()) {
                stopServer()
            }
        }
    }

    private fun handleClient(client: Socket) {
        try {
            client.soTimeout = SOCKET_TIMEOUT_MS
            val rawToken = readBoundedLine(client.getInputStream())?.trim()?.lowercase() ?: return
            if (!consumeToken(rawToken)) {
                Log.w(TAG, "Rejected APK transfer request with invalid or expired token")
                return
            }
            if (!isUniversalApk(appContext)) return
            val apkFile = File(appContext.applicationInfo.sourceDir)
            val fileSize = apkFile.length()
            if (fileSize !in MIN_APK_BYTES..MAX_APK_BYTES) return

            val out = DataOutputStream(BufferedOutputStream(client.getOutputStream(), BUFFER_SIZE))
            out.writeLong(fileSize)
            val buf = ByteArray(BUFFER_SIZE)
            BufferedInputStream(FileInputStream(apkFile), BUFFER_SIZE).use { input ->
                var remaining = fileSize
                while (remaining > 0L) {
                    val toRead = minOf(buf.size.toLong(), remaining).toInt()
                    val read = input.read(buf, 0, toRead)
                    if (read == -1) break
                    out.write(buf, 0, read)
                    remaining -= read
                }
            }
            out.flush()
        } catch (e: Exception) {
            Log.w(TAG, "APK upload interrupted: ${e.message}")
        } finally {
            try {
                client.close()
            } catch (_: Exception) {
            }
        }
    }

    private fun consumeToken(candidate: String): Boolean {
        if (!isValidTokenHex(candidate)) return false
        pruneExpiredTokens()
        val candidateBytes = candidate.toByteArray(Charsets.UTF_8)
        var matchedKey: String? = null
        for (key in activeTokens.keys) {
            if (MessageDigest.isEqual(key.toByteArray(Charsets.UTF_8), candidateBytes)) {
                matchedKey = key
            }
        }
        if (matchedKey == null) return false
        val expiry = activeTokens.remove(matchedKey) ?: return false
        return expiry >= System.currentTimeMillis()
    }

    private fun pruneExpiredTokens() {
        val now = System.currentTimeMillis()
        activeTokens.entries.removeIf { it.value < now }
    }

    fun stopServer() {
        idleShutdownJob?.cancel()
        idleShutdownJob = null
        activeTokens.clear()
        serverJob?.cancel()
        serverJob = null
        closeServerSocket()
    }

    private fun closeServerSocket() {
        try {
            serverSocket?.close()
        } catch (_: Exception) {
        }
        serverSocket = null
    }

    suspend fun downloadAndVerifyApk(
        peerIp: String,
        token: String,
        expectedSizeBytes: Long,
        expectedSha256Hex: String,
        onProgress: (bytesRead: Long, totalBytes: Long) -> Unit
    ): Result<Pair<File, Pair<Long, String>>> = withContext(Dispatchers.IO) {
        val cleanIp = peerIp.trim().substringBefore('%')
        if (!isAllowedPeerIp(cleanIp)) {
            return@withContext Result.failure(IllegalArgumentException("Peer address is not reachable."))
        }
        if (!isValidTokenHex(token) || !isValidSha256Hex(expectedSha256Hex)) {
            return@withContext Result.failure(IllegalArgumentException("Invalid update offer parameters."))
        }
        if (expectedSizeBytes !in MIN_APK_BYTES..MAX_APK_BYTES) {
            return@withContext Result.failure(IllegalArgumentException("Update file size is outside safe limits."))
        }

        val dir = updatesDir(appContext)
        if (!dir.exists()) dir.mkdirs()
        val partFile = File(dir, STAGED_PART_NAME)
        val finalFile = File(dir, STAGED_APK_NAME)
        partFile.delete()

        var socket: Socket? = null
        try {
            socket = connectWithP2pFallback(cleanIp)
                ?: return@withContext Result.failure(IllegalStateException("Could not connect to peer to download update."))
            socket.soTimeout = SOCKET_TIMEOUT_MS

            val out = socket.getOutputStream()
            out.write("$token\n".toByteArray(Charsets.UTF_8))
            out.flush()

            val dataIn = DataInputStream(BufferedInputStream(socket.getInputStream(), BUFFER_SIZE))
            val streamSize = dataIn.readLong()
            if (streamSize != expectedSizeBytes || streamSize !in MIN_APK_BYTES..MAX_APK_BYTES) {
                return@withContext Result.failure(SecurityException("Update rejected: unexpected file size."))
            }

            val digest = MessageDigest.getInstance("SHA-256")
            val buf = ByteArray(BUFFER_SIZE)
            var totalRead = 0L
            var lastReportMs = 0L

            BufferedOutputStream(FileOutputStream(partFile), BUFFER_SIZE).use { fileOut ->
                while (totalRead < streamSize) {
                    if (!isActive) {
                        partFile.delete()
                        return@withContext Result.failure(IllegalStateException("Download cancelled."))
                    }
                    val toRead = minOf(buf.size.toLong(), streamSize - totalRead).toInt()
                    val read = dataIn.read(buf, 0, toRead)
                    if (read == -1) break
                    fileOut.write(buf, 0, read)
                    digest.update(buf, 0, read)
                    totalRead += read

                    val now = System.currentTimeMillis()
                    if (now - lastReportMs >= 100L || totalRead == streamSize) {
                        lastReportMs = now
                        onProgress(totalRead, streamSize)
                    }
                }
                fileOut.flush()
            }

            if (totalRead != streamSize) {
                partFile.delete()
                return@withContext Result.failure(IllegalStateException("Download ended early. Stay close and try again."))
            }

            val actualDigest = digest.digest()
            val expectedDigest = IdentityCrypto.fromHex(expectedSha256Hex)
            if (!MessageDigest.isEqual(actualDigest, expectedDigest)) {
                partFile.delete()
                return@withContext Result.failure(SecurityException("Update rejected: checksum verification failed."))
            }

            finalFile.delete()
            if (!partFile.renameTo(finalFile)) {
                partFile.delete()
                return@withContext Result.failure(IllegalStateException("Could not save verified update file."))
            }

            val verified = verifyDownloadedApk(appContext, finalFile)
            if (verified.isFailure) {
                finalFile.delete()
                return@withContext Result.failure(verified.exceptionOrNull() ?: SecurityException("Verification failed."))
            }

            Result.success(finalFile to verified.getOrThrow())
        } catch (e: Exception) {
            partFile.delete()
            Result.failure(IllegalStateException(e.message ?: "Could not finish downloading update."))
        } finally {
            try {
                socket?.close()
            } catch (_: Exception) {
            }
        }
    }

    private fun connectWithP2pFallback(hostIp: String): Socket? {
        tryConnect(hostIp, null)?.let { return it }
        if (hostIp.startsWith(P2P_SUBNET_PREFIX)) {
            val localP2p = findLocalP2pAddress()
            if (localP2p != null) {
                return tryConnect(hostIp, localP2p)
            }
        }
        return null
    }

    private fun tryConnect(hostIp: String, localBind: InetAddress?): Socket? {
        val socket = Socket()
        return try {
            if (localBind != null) {
                socket.bind(InetSocketAddress(localBind, 0))
            }
            socket.connect(InetSocketAddress(hostIp, PORT), CONNECT_TIMEOUT_MS)
            socket
        } catch (_: Exception) {
            try {
                socket.close()
            } catch (_: Exception) {
            }
            null
        }
    }

    private fun findLocalP2pAddress(): InetAddress? {
        return try {
            val interfaces = NetworkInterface.getNetworkInterfaces() ?: return null
            while (interfaces.hasMoreElements()) {
                val iface = interfaces.nextElement()
                if (!iface.isUp || iface.isLoopback) continue
                val addresses = iface.inetAddresses
                while (addresses.hasMoreElements()) {
                    val addr = addresses.nextElement()
                    if (addr is Inet4Address && addr.hostAddress?.startsWith(P2P_SUBNET_PREFIX) == true) {
                        return addr
                    }
                }
            }
            null
        } catch (_: Exception) {
            null
        }
    }

    private fun readBoundedLine(input: InputStream): String? {
        val buffer = ByteArrayOutputStream(64)
        var b = input.read()
        while (b != -1) {
            if (b == '\n'.code) break
            if (b != '\r'.code) {
                if (buffer.size() >= MAX_TOKEN_LINE_BYTES) return null
                buffer.write(b)
            }
            b = input.read()
        }
        return if (buffer.size() == 0) null else buffer.toString(Charsets.UTF_8.name())
    }
}
