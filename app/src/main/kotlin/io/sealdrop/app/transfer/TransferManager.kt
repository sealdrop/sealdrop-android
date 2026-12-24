package io.sealdrop.app.transfer

import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.provider.OpenableColumns
import androidx.core.content.FileProvider
import io.sealdrop.app.auth.BrowserAuthHelper
import io.sealdrop.app.auth.TurnstileManager
import io.sealdrop.app.auth.TurnstileUnavailableException
import io.sealdrop.app.security.VaultDropEntry
import io.sealdrop.core.api.BrowserAuthGrant
import io.sealdrop.core.api.CliConfigResponse
import io.sealdrop.core.api.CreateOpenLinkRequest
import io.sealdrop.core.api.OwnerFileEntry
import io.sealdrop.core.api.ReceiveFileInitRequest
import io.sealdrop.core.api.ReceiveInitRequest
import io.sealdrop.core.api.SealDropApiException
import io.sealdrop.core.api.SealDropClient
import io.sealdrop.core.api.SendInitRequest
import io.sealdrop.core.crypto.Base64Url
import io.sealdrop.core.crypto.CryptoEngine
import io.sealdrop.core.crypto.DownloadPlan
import io.sealdrop.core.crypto.FileMetadata
import io.sealdrop.core.crypto.HandoffCrypto
import io.sealdrop.core.crypto.P256KeyExchange
import io.sealdrop.core.crypto.PaddingLevel
import io.sealdrop.core.crypto.PassphraseCrypto
import io.sealdrop.core.crypto.SealDropLink
import io.sealdrop.core.crypto.SealDropLinks
import io.sealdrop.core.crypto.StreamingCrypto
import io.sealdrop.core.crypto.UploadPlan
import io.sealdrop.core.crypto.XWingCrypto
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.withContext
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.util.UUID
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

enum class TransferDirection { UPLOAD, DOWNLOAD }

data class TransferProgress(
    val title: String,
    val stage: String,
    val fraction: Float? = null,
    val direction: TransferDirection = TransferDirection.UPLOAD,
    val stageIndex: Int = 0,
    val detailText: String? = null,
    val startedAtMs: Long = System.currentTimeMillis(),
    val bytesTransferred: Long = 0L,
    val bytesTotal: Long = 0L,
)

enum class ProtectionMode {
    LINK_ONLY,
    PASSPHRASE,
    ACCESS_CODE,
}

data class SendOutcome(
    val fileId: String,
    val shareUrl: String,
    val deleteUrl: String?,
    val accessCode: String?,
    val expiresAt: String,
    val filename: String,
    val sizeBytes: Long,
    val expiryPreset: String,
    val protectionMode: ProtectionMode,
    val hasNote: Boolean,
)

data class SavedDownload(
    val filename: String,
    val mimeType: String,
    val sizeBytes: Long,
    val uri: Uri,
)

data class HandoffOutcome(
    val code: String,
    val expiresAt: String,
)

data class DecryptedOwnerFile(
    val entry: OwnerFileEntry,
    val fileKey: ByteArray,
    val metadata: FileMetadata,
) {
    fun clearKey() {
        fileKey.fill(0)
    }

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is DecryptedOwnerFile) return false
        return entry == other.entry &&
            fileKey.contentEquals(other.fileKey) &&
            metadata == other.metadata
    }

    override fun hashCode(): Int {
        var result = entry.hashCode()
        result = 31 * result + fileKey.contentHashCode()
        result = 31 * result + metadata.hashCode()
        return result
    }
}

data class OwnerInboxResult(
    val files: List<DecryptedOwnerFile>,
    val failedCount: Int,
)

data class PreparedSendFile(
    val displayName: String,
    val mimeType: String,
    val sizeBytes: Long,
    val tempZipFile: File? = null,
    val singleUri: Uri? = null,
)

private data class ResolvedUploadAuth(
    val turnstileToken: String? = null,
    val grant: BrowserAuthGrant? = null,
)

class TransferManager(
    private val appContext: Context,
    private val turnstileManager: TurnstileManager,
) {
    private val transferScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val transferMutex = Mutex()

    private val _activeTransfer = MutableStateFlow<TransferProgress?>(null)
    val activeTransfer: StateFlow<TransferProgress?> = _activeTransfer.asStateFlow()

    @Volatile
    private var currentJob: Job? = null

    @Volatile
    private var activeClient: SealDropClient? = null

    fun cancelCurrentTransfer() {
        turnstileManager.cancel()
        activeClient?.cancelAll()
        currentJob?.cancel()
    }

    private suspend fun resolveUploadAuthorization(
        client: SealDropClient,
        origin: String,
        sizeBytes: Long,
        expiryPreset: String,
        plusToken: String?,
        config: CliConfigResponse,
        onBrowserWaiting: () -> Unit,
    ): ResolvedUploadAuth {
        if (!config.uploadAuthorizationRequired) return ResolvedUploadAuth()
        if (origin.trimEnd('/').equals(SealDropClient.DEFAULT_BASE_URL, ignoreCase = true)) {
            return try {
                val token = turnstileManager.obtainToken(origin = origin)
                ResolvedUploadAuth(turnstileToken = token)
            } catch (_: TurnstileUnavailableException) {
                val grant = BrowserAuthHelper.authorizeInBrowser(
                    client = client,
                    context = appContext,
                    sizeBytes = sizeBytes,
                    expiryPreset = expiryPreset,
                    plusToken = plusToken,
                    prefetchedConfig = config,
                    onWaiting = { onBrowserWaiting() },
                )
                ResolvedUploadAuth(grant = grant)
            }
        }
        val grant = BrowserAuthHelper.authorizeInBrowser(
            client = client,
            context = appContext,
            sizeBytes = sizeBytes,
            expiryPreset = expiryPreset,
            plusToken = plusToken,
            prefetchedConfig = config,
            onWaiting = { onBrowserWaiting() },
        )
        return ResolvedUploadAuth(grant = grant)
    }

    private suspend fun <T> runTracked(
        client: SealDropClient,
        title: String,
        initialStage: String,
        direction: TransferDirection = TransferDirection.UPLOAD,
        bytesTotal: Long = 0L,
        block: suspend (startedAtMs: Long) -> T,
    ): T {
        if (!transferMutex.tryLock()) {
            throw IllegalStateException("Another transfer is already in progress.")
        }
        val startedAtMs = System.currentTimeMillis()
        activeClient = client
        _activeTransfer.value = TransferProgress(
            title = title,
            stage = initialStage,
            fraction = null,
            direction = direction,
            stageIndex = 0,
            startedAtMs = startedAtMs,
            bytesTotal = bytesTotal,
        )
        TransferForegroundService.start(appContext)
        val deferred = transferScope.async(start = CoroutineStart.LAZY) {
            try {
                block(startedAtMs)
            } finally {
                val myJob = currentCoroutineContext()[Job]
                if (currentJob === myJob) {
                    currentJob = null
                    activeClient = null
                    _activeTransfer.value = null
                }
                if (transferMutex.isLocked) {
                    runCatching { transferMutex.unlock() }
                }
            }
        }
        currentJob = deferred
        deferred.start()
        return deferred.await()
    }

    private fun updateProgress(
        title: String,
        stage: String,
        fraction: Float?,
        direction: TransferDirection = TransferDirection.UPLOAD,
        stageIndex: Int = 0,
        detailText: String? = null,
        startedAtMs: Long = System.currentTimeMillis(),
        bytesTransferred: Long = 0L,
        bytesTotal: Long = 0L,
    ) {
        _activeTransfer.value = TransferProgress(
            title = title,
            stage = stage,
            fraction = fraction,
            direction = direction,
            stageIndex = stageIndex,
            detailText = detailText,
            startedAtMs = startedAtMs,
            bytesTransferred = bytesTransferred,
            bytesTotal = bytesTotal,
        )
    }

    private fun secretTempRoot(): File = File(appContext.cacheDir, SECRET_TMP_DIR)

    fun isInternalSecretTempFile(uri: Uri): File? {
        if (uri.scheme != "file") return null
        val path = uri.path ?: return null
        return runCatching {
            val rootCanonical = secretTempRoot().canonicalPath + File.separator
            val candidate = File(path).canonicalFile
            if (candidate.path.startsWith(rootCanonical) && candidate.isFile) candidate else null
        }.getOrNull()
    }

    fun cleanupSecretTempUris(uris: Collection<Uri>) {
        uris.forEach { uri ->
            val file = isInternalSecretTempFile(uri) ?: return@forEach
            runCatching {
                if (file.length() in 1L..MAX_WIPE_BYTES) {
                    FileOutputStream(file).use { out ->
                        out.write(ByteArray(file.length().toInt()))
                        out.fd.sync()
                    }
                }
            }
            val parent = file.parentFile
            runCatching { file.delete() }
            if (parent != null && parent.canonicalPath != secretTempRoot().canonicalPath) {
                runCatching {
                    if (parent.list()?.isEmpty() == true) parent.delete()
                }
            }
        }
    }

    fun cleanupStaleCacheFiles() {
        runCatching {
            val secretDir = secretTempRoot()
            if (secretDir.exists()) secretDir.deleteRecursively()
        }
        runCatching {
            appContext.cacheDir.listFiles()?.forEach { file ->
                if (!file.isFile) return@forEach
                val name = file.name
                val stale = (name.startsWith("part_") && name.endsWith(".enc")) ||
                    (name.startsWith("rdrop_") && name.endsWith(".enc")) ||
                    (name.startsWith("sealdrop_bundle_") && name.endsWith(".zip")) ||
                    (name.startsWith("dl_") && name.endsWith(".part")) ||
                    (name.startsWith("owner_") && name.endsWith(".part"))
                if (stale) file.delete()
            }
        }
    }

    fun inspectFileName(uri: Uri): Pair<String, Long> {
        isInternalSecretTempFile(uri)?.let { file ->
            return file.name to file.length()
        }
        var name = "file"
        var size = -1L
        runCatching {
            appContext.contentResolver.query(
                uri,
                arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE),
                null,
                null,
                null,
            )?.use { cursor ->
                if (cursor.moveToFirst()) {
                    val nameIdx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    val sizeIdx = cursor.getColumnIndex(OpenableColumns.SIZE)
                    if (nameIdx >= 0 && !cursor.isNull(nameIdx)) name = cursor.getString(nameIdx)
                    if (sizeIdx >= 0 && !cursor.isNull(sizeIdx)) size = cursor.getLong(sizeIdx)
                }
            }
        }
        return name to size
    }

    suspend fun createTempSecretTextFile(rawFilename: String, content: String): Uri = withContext(Dispatchers.IO) {
        val cleaned = content.trimEnd()
        require(cleaned.isNotEmpty()) { "Enter some text to encrypt." }
        val base = rawFilename.trim().ifEmpty { "secret-note.txt" }
        val withExt = if ('.' in base) base else "$base.txt"
        val dir = File(secretTempRoot(), UUID.randomUUID().toString()).apply { mkdirs() }
        val file = File(dir, sanitizeFilename(withExt))
        file.writeText(content, Charsets.UTF_8)
        Uri.fromFile(file)
    }

    private fun openUriStream(uri: Uri): InputStream? {
        isInternalSecretTempFile(uri)?.let { return FileInputStream(it) }
        return appContext.contentResolver.openInputStream(uri)
    }

    private fun ensureSufficientCacheSpace(requiredBytes: Long) {
        val usable = appContext.cacheDir.usableSpace
        if (usable > 0L && requiredBytes > 0L && usable < requiredBytes + STORAGE_HEADROOM_BYTES) {
            throw IllegalStateException("Not enough free storage space for this file.")
        }
    }

    private suspend fun retryPartUpload(block: () -> Unit) {
        var attempt = 0
        while (true) {
            currentCoroutineContext().ensureActive()
            try {
                block()
                return
            } catch (err: CancellationException) {
                throw err
            } catch (err: IOException) {
                if (++attempt >= MAX_UPLOAD_RETRIES) throw err
                delay(1_000L * attempt)
            } catch (err: SealDropApiException) {
                if (err.statusCode !in 500..599 || ++attempt >= MAX_UPLOAD_RETRIES) throw err
                delay(1_000L * attempt)
            }
        }
    }

    private suspend fun prepareInput(
        uris: List<Uri>,
        title: String,
        startedAtMs: Long,
    ): PreparedSendFile = withContext(Dispatchers.IO) {
        require(uris.isNotEmpty()) { "Select at least one file." }
        if (uris.size == 1) {
            val uri = uris.first()
            val (name, reportedSize) = inspectFileName(uri)
            val mime = if (isInternalSecretTempFile(uri) != null) {
                "text/plain"
            } else {
                appContext.contentResolver.getType(uri) ?: "application/octet-stream"
            }
            val exactSize = if (reportedSize > 0L) {
                reportedSize
            } else {
                var count = 0L
                val buf = ByteArray(64 * 1024)
                openUriStream(uri)?.use { stream ->
                    while (true) {
                        currentCoroutineContext().ensureActive()
                        val n = stream.read(buf)
                        if (n < 0) break
                        count += n
                    }
                } ?: throw IllegalStateException("Unable to read selected file.")
                count
            }
            require(exactSize > 0L) { "Empty files are not supported." }
            return@withContext PreparedSendFile(name, mime, exactSize, singleUri = uri)
        }

        val estimatedTotal = uris.sumOf { inspectFileName(it).second.coerceAtLeast(0L) }
        ensureSufficientCacheSpace(estimatedTotal)

        updateProgress(
            title = title,
            stage = "Bundling ${uris.size} files into ZIP…",
            fraction = null,
            stageIndex = 0,
            startedAtMs = startedAtMs,
        )
        val zipFile = File(appContext.cacheDir, "sealdrop_bundle_${System.currentTimeMillis()}.zip")
        try {
            val usedNames = mutableSetOf<String>()
            ZipOutputStream(BufferedOutputStream(FileOutputStream(zipFile))).use { zos ->
                val buf = ByteArray(64 * 1024)
                for (uri in uris) {
                    currentCoroutineContext().ensureActive()
                    val (rawName, _) = inspectFileName(uri)
                    val safeName = deduplicateZipName(sanitizeFilename(rawName), usedNames)
                    zos.putNextEntry(ZipEntry(safeName))
                    openUriStream(uri)?.use { input ->
                        while (true) {
                            currentCoroutineContext().ensureActive()
                            val n = input.read(buf)
                            if (n < 0) break
                            zos.write(buf, 0, n)
                        }
                    } ?: throw IllegalStateException("Unable to read $rawName.")
                    zos.closeEntry()
                }
            }
            PreparedSendFile(
                displayName = "sealdrop-files-${uris.size}.zip",
                mimeType = "application/zip",
                sizeBytes = zipFile.length(),
                tempZipFile = zipFile,
            )
        } catch (err: Throwable) {
            zipFile.delete()
            throw err
        }
    }

    private fun openPreparedStream(prepared: PreparedSendFile): InputStream =
        prepared.tempZipFile?.let { FileInputStream(it) }
            ?: openUriStream(requireNotNull(prepared.singleUri))
            ?: throw IllegalStateException("Unable to open selected file.")

    suspend fun sendFiles(
        client: SealDropClient,
        origin: String,
        uris: List<Uri>,
        expiryPreset: String,
        paddingLevel: PaddingLevel,
        protectionMode: ProtectionMode,
        passphrase: String,
        preGeneratedAccessCode: String? = null,
        note: String,
        wantDeleteLink: Boolean,
        plusToken: String?,
    ): SendOutcome = runTracked(client, "Encrypting & Sending", "Preparing file…") { startedAtMs ->
        if (protectionMode == ProtectionMode.PASSPHRASE) {
            require(passphrase.length >= 8) { "Passphrase must be at least 8 characters." }
        }
        val prepared = prepareInput(uris, "Encrypting & Sending", startedAtMs)
        val fileKey = CryptoEngine.generateFileKey()
        var succeeded = false
        try {
            // Check server config and size limit BEFORE spending time hashing a huge file
            val config = withContext(Dispatchers.IO) { client.getCliConfig(plusToken) }
            if (prepared.sizeBytes > config.maxFileSizeBytes) {
                throw IllegalStateException(
                    if (config.plusActive) {
                        "File exceeds the maximum SealDrop Plus upload size."
                    } else {
                        "File exceeds the free tier upload limit."
                    },
                )
            }

            val metadataIv = CryptoEngine.generateIv()
            val fileIv = CryptoEngine.generateIv()
            val plan = UploadPlan.create(prepared.sizeBytes, paddingLevel)
            val callerJob = currentCoroutineContext()[Job]
            val checkCancel = {
                if (callerJob != null && !callerJob.isActive) throw CancellationException()
            }

            updateProgress(
                title = prepared.displayName,
                stage = "Verifying connection…",
                fraction = null,
                stageIndex = 1,
                detailText = "Human check",
                startedAtMs = startedAtMs,
                bytesTotal = prepared.sizeBytes,
            )
            val uploadAuth = resolveUploadAuthorization(
                client = client,
                origin = origin,
                sizeBytes = prepared.sizeBytes,
                expiryPreset = expiryPreset,
                plusToken = plusToken,
                config = config,
                onBrowserWaiting = {
                    updateProgress(
                        title = prepared.displayName,
                        stage = "Waiting for browser verification…",
                        fraction = null,
                        stageIndex = 1,
                        detailText = "Human check",
                        startedAtMs = startedAtMs,
                        bytesTotal = prepared.sizeBytes,
                    )
                },
            )

            updateProgress(
                title = prepared.displayName,
                stage = "Computing integrity hash…",
                fraction = 0.04f,
                stageIndex = 0,
                detailText = "Chained SHA-256",
                startedAtMs = startedAtMs,
                bytesTotal = prepared.sizeBytes,
            )
            val sha256 = withContext(Dispatchers.IO) {
                openPreparedStream(prepared).use { stream ->
                    StreamingCrypto.computeChainedSha256(
                        stream,
                        prepared.sizeBytes,
                        plan.chunkSizeBytes,
                        checkCancelled = checkCancel,
                    )
                }
            }

            val cleanNote = note.trim().takeIf { it.isNotEmpty() }
            val meta = FileMetadata(
                filename = prepared.displayName,
                mimeType = prepared.mimeType,
                sizeBytes = prepared.sizeBytes,
                storageFormat = "stream-v1",
                chunkSizeBytes = plan.chunkSizeBytes,
                chunkCount = plan.chunkCount,
                padded = true,
                paddedSizeBytes = plan.paddedSizeBytes,
                note = cleanNote,
                sha256 = sha256,
            )
            val encMeta = withContext(Dispatchers.Default) {
                CryptoEngine.encryptMetadata(meta, fileKey, metadataIv)
            }

            updateProgress(
                title = prepared.displayName,
                stage = "Encrypting & uploading…",
                fraction = 0.05f,
                stageIndex = 2,
                detailText = "Part 0 / ${plan.partCount}",
                startedAtMs = startedAtMs,
                bytesTotal = prepared.sizeBytes,
            )
            val initResp = withContext(Dispatchers.IO) {
                client.initSend(
                    body = SendInitRequest(
                        sizeBytes = prepared.sizeBytes,
                        expiryPreset = expiryPreset,
                        encryptedMetadata = Base64Url.encode(encMeta),
                        metadataIv = Base64Url.encode(metadataIv),
                        fileIv = Base64Url.encode(fileIv),
                        chunkCount = plan.chunkCount,
                        wantDeleteLink = wantDeleteLink,
                        turnstileToken = uploadAuth.turnstileToken,
                    ),
                    authGrant = uploadAuth.grant,
                    plusToken = plusToken,
                )
            }

            withContext(Dispatchers.IO) {
                openPreparedStream(prepared).use { stream ->
                    for (partIndex in 0 until plan.partCount) {
                        currentCoroutineContext().ensureActive()
                        val partFile = File(appContext.cacheDir, "part_${initResp.fileId}_$partIndex.enc")
                        try {
                            val pctBefore = 0.05f + 0.85f * (partIndex.toFloat() / plan.partCount.toFloat())
                            updateProgress(
                                title = prepared.displayName,
                                stage = "Encrypting & uploading…",
                                fraction = pctBefore,
                                stageIndex = 2,
                                detailText = "Part ${partIndex + 1} / ${plan.partCount}",
                                startedAtMs = startedAtMs,
                                bytesTransferred = (prepared.sizeBytes * partIndex) / plan.partCount,
                                bytesTotal = prepared.sizeBytes,
                            )
                            FileOutputStream(partFile).use { out ->
                                StreamingCrypto.encryptChunkRange(
                                    input = stream,
                                    output = out,
                                    plan = plan,
                                    chunkRange = plan.chunkRange(partIndex),
                                    key = fileKey,
                                    baseIv = fileIv,
                                    checkCancelled = checkCancel,
                                )
                            }
                            currentCoroutineContext().ensureActive()
                            retryPartUpload { client.uploadSendPart(initResp.fileId, partIndex, partFile) }
                            val pctAfter = 0.05f + 0.85f * ((partIndex + 1).toFloat() / plan.partCount.toFloat())
                            updateProgress(
                                title = prepared.displayName,
                                stage = "Uploading ciphertext…",
                                fraction = pctAfter,
                                stageIndex = 2,
                                detailText = "Part ${partIndex + 1} / ${plan.partCount}",
                                startedAtMs = startedAtMs,
                                bytesTransferred = (prepared.sizeBytes * (partIndex + 1)) / plan.partCount,
                                bytesTotal = prepared.sizeBytes,
                            )
                        } finally {
                            partFile.delete()
                        }
                    }
                }
                updateProgress(
                    title = prepared.displayName,
                    stage = "Sealing transfer…",
                    fraction = 0.96f,
                    stageIndex = 3,
                    detailText = "Finalizing",
                    startedAtMs = startedAtMs,
                    bytesTransferred = prepared.sizeBytes,
                    bytesTotal = prepared.sizeBytes,
                )
                client.completeSend(initResp.fileId)
            }

            // Run expensive PBKDF2 key wrapping off the Main thread
            var generatedAccessCode: String? = null
            val shareUrl = withContext(Dispatchers.Default) {
                when (protectionMode) {
                    ProtectionMode.LINK_ONLY -> SealDropLinks.buildSendLink(initResp.fileId, fileKey, origin)
                    ProtectionMode.PASSPHRASE -> {
                        val wrapped = PassphraseCrypto.wrapKeyWithPassphrase(fileKey, passphrase)
                        SealDropLinks.buildPassphraseLink(initResp.fileId, wrapped, origin)
                    }
                    ProtectionMode.ACCESS_CODE -> {
                        val code = preGeneratedAccessCode?.trim()?.takeIf { it.isNotEmpty() }
                            ?: PassphraseCrypto.generateAccessCode()
                        generatedAccessCode = code
                        val wrapped = PassphraseCrypto.wrapKeyWithAccessCode(fileKey, code)
                        SealDropLinks.buildAccessCodeLink(initResp.fileId, wrapped, origin)
                    }
                }
            }
            val deleteUrl = initResp.deleteToken?.let {
                SealDropLinks.buildDeleteLink(initResp.fileId, it, origin)
            }
            succeeded = true
            SendOutcome(
                fileId = initResp.fileId,
                shareUrl = shareUrl,
                deleteUrl = deleteUrl,
                accessCode = generatedAccessCode,
                expiresAt = initResp.expiresAt,
                filename = prepared.displayName,
                sizeBytes = prepared.sizeBytes,
                expiryPreset = expiryPreset,
                protectionMode = protectionMode,
                hasNote = cleanNote != null,
            )
        } finally {
            fileKey.fill(0)
            prepared.tempZipFile?.delete()
            if (succeeded) {
                cleanupSecretTempUris(uris)
            }
        }
    }

    suspend fun createReceiveDrop(
        client: SealDropClient,
        origin: String,
        label: String,
        expiryPreset: String,
        plusToken: String?,
    ): VaultDropEntry = runTracked(client, "Creating Receive Drop", "Generating X-Wing keys…") { startedAtMs ->
        val keyPair = withContext(Dispatchers.Default) { XWingCrypto.generateOwnerKeyPair() }
        val config = withContext(Dispatchers.IO) { client.getCliConfig(plusToken) }
        updateProgress(
            title = "Creating Receive Drop",
            stage = "Verifying connection…",
            fraction = null,
            stageIndex = 1,
            detailText = "Human check",
            startedAtMs = startedAtMs,
        )
        val uploadAuth = resolveUploadAuthorization(
            client = client,
            origin = origin,
            sizeBytes = 1L,
            expiryPreset = "receive",
            plusToken = plusToken,
            config = config,
            onBrowserWaiting = {
                updateProgress(
                    title = "Creating Receive Drop",
                    stage = "Waiting for browser verification…",
                    fraction = null,
                    stageIndex = 1,
                    detailText = "Human check",
                    startedAtMs = startedAtMs,
                )
            },
        )
        updateProgress(
            title = "Creating Receive Drop",
            stage = "Sealing post-quantum drop…",
            fraction = 0.85f,
            stageIndex = 3,
            detailText = "X-Wing PQ",
            startedAtMs = startedAtMs,
        )
        val resp = withContext(Dispatchers.IO) {
            client.initReceive(
                body = ReceiveInitRequest(
                    publicKey = keyPair.publicKey,
                    keyExchange = XWingCrypto.IDENTIFIER,
                    expiryPreset = expiryPreset,
                    turnstileToken = uploadAuth.turnstileToken,
                ),
                authGrant = uploadAuth.grant,
                plusToken = plusToken,
            )
        }
        val cleanLabel = label.trim().ifEmpty { "Drop ${resp.dropId.take(6)}" }
        VaultDropEntry(
            dropId = resp.dropId,
            label = cleanLabel,
            origin = origin.trimEnd('/'),
            keyExchange = XWingCrypto.IDENTIFIER,
            privateKeyFragment = keyPair.privateKeyFragment,
            dropUrl = SealDropLinks.buildDropLink(resp.dropId, origin),
            ownerUrl = SealDropLinks.buildOwnerLink(resp.dropId, keyPair.privateKeyFragment, origin),
            expiryPreset = expiryPreset,
            createdAtEpochMs = System.currentTimeMillis(),
        )
    }

    suspend fun uploadToReceiveDrop(
        client: SealDropClient,
        dropId: String,
        uris: List<Uri>,
        note: String,
        plusToken: String?,
    ): String = runTracked(client, "Uploading to Drop", "Checking drop session…") { startedAtMs ->
        val session = withContext(Dispatchers.IO) { client.getReceiveSession(dropId) }
        check(session.isOpen) { "This receive drop is closed or expired." }

        val prepared = prepareInput(uris, "Uploading to Drop", startedAtMs)
        val fileKey = CryptoEngine.generateFileKey()
        val callerJob = currentCoroutineContext()[Job]
        val checkCancel = {
            if (callerJob != null && !callerJob.isActive) throw CancellationException()
        }
        var succeeded = false
        try {
            val metadataIv = CryptoEngine.generateIv()
            val fileIv = CryptoEngine.generateIv()
            val plan = UploadPlan.create(prepared.sizeBytes, PaddingLevel.STANDARD)

            updateProgress(
                title = prepared.displayName,
                stage = "Computing integrity hash…",
                fraction = 0.05f,
                stageIndex = 0,
                detailText = "Chained SHA-256",
                startedAtMs = startedAtMs,
                bytesTotal = prepared.sizeBytes,
            )
            val sha256 = withContext(Dispatchers.IO) {
                openPreparedStream(prepared).use { stream ->
                    StreamingCrypto.computeChainedSha256(
                        stream,
                        prepared.sizeBytes,
                        plan.chunkSizeBytes,
                        checkCancelled = checkCancel,
                    )
                }
            }

            val meta = FileMetadata(
                filename = prepared.displayName,
                mimeType = prepared.mimeType,
                sizeBytes = prepared.sizeBytes,
                storageFormat = "stream-v1",
                chunkSizeBytes = plan.chunkSizeBytes,
                chunkCount = plan.chunkCount,
                padded = true,
                note = note.trim().takeIf { it.isNotEmpty() },
                sha256 = sha256,
            )
            val encMeta = withContext(Dispatchers.Default) {
                CryptoEngine.encryptMetadata(meta, fileKey, metadataIv)
            }

            updateProgress(
                title = prepared.displayName,
                stage = "Wrapping file key…",
                fraction = 0.12f,
                stageIndex = 1,
                detailText = session.keyExchange,
                startedAtMs = startedAtMs,
                bytesTotal = prepared.sizeBytes,
            )
            val initReq = withContext(Dispatchers.Default) {
                when (session.keyExchange) {
                    XWingCrypto.IDENTIFIER -> {
                        val wrapped = XWingCrypto.wrapFileKey(fileKey, session.publicKey, dropId)
                        ReceiveFileInitRequest(
                            sizeBytes = prepared.sizeBytes,
                            encryptedMetadata = Base64Url.encode(encMeta),
                            metadataIv = Base64Url.encode(metadataIv),
                            fileIv = Base64Url.encode(fileIv),
                            chunkCount = plan.chunkCount,
                            keyExchange = XWingCrypto.IDENTIFIER,
                            wrappedFileKey = wrapped.wrappedKey,
                            kemCiphertext = wrapped.kemCiphertext,
                            wrappedKeyIv = wrapped.wrappedKeyIv,
                        )
                    }
                    P256KeyExchange.IDENTIFIER -> {
                        val wrapped = P256KeyExchange.wrapFileKey(fileKey, session.publicKey)
                        ReceiveFileInitRequest(
                            sizeBytes = prepared.sizeBytes,
                            encryptedMetadata = Base64Url.encode(encMeta),
                            metadataIv = Base64Url.encode(metadataIv),
                            fileIv = Base64Url.encode(fileIv),
                            chunkCount = plan.chunkCount,
                            keyExchange = P256KeyExchange.IDENTIFIER,
                            wrappedFileKey = wrapped.wrappedKey,
                            ephemeralPublicKey = wrapped.ephemeralPublicKey,
                            wrappedKeyIv = wrapped.wrappedKeyIv,
                        )
                    }
                    else -> error("Unsupported drop key exchange: ${session.keyExchange}")
                }
            }

            val initResp = withContext(Dispatchers.IO) {
                client.initReceiveFile(dropId, initReq, plusToken)
            }

            withContext(Dispatchers.IO) {
                openPreparedStream(prepared).use { stream ->
                    for (partIndex in 0 until plan.partCount) {
                        currentCoroutineContext().ensureActive()
                        val partFile = File(appContext.cacheDir, "rdrop_${initResp.receivedFileId}_$partIndex.enc")
                        try {
                            val pct = 0.15f + 0.78f * (partIndex.toFloat() / plan.partCount.toFloat())
                            updateProgress(
                                title = prepared.displayName,
                                stage = "Encrypting & uploading…",
                                fraction = pct,
                                stageIndex = 2,
                                detailText = "Part ${partIndex + 1} / ${plan.partCount}",
                                startedAtMs = startedAtMs,
                                bytesTransferred = (prepared.sizeBytes * partIndex) / plan.partCount,
                                bytesTotal = prepared.sizeBytes,
                            )
                            FileOutputStream(partFile).use { out ->
                                StreamingCrypto.encryptChunkRange(
                                    input = stream,
                                    output = out,
                                    plan = plan,
                                    chunkRange = plan.chunkRange(partIndex),
                                    key = fileKey,
                                    baseIv = fileIv,
                                    checkCancelled = checkCancel,
                                )
                            }
                            currentCoroutineContext().ensureActive()
                            retryPartUpload {
                                client.uploadReceivePart(dropId, initResp.receivedFileId, partIndex, partFile)
                            }
                        } finally {
                            partFile.delete()
                        }
                    }
                }
                updateProgress(
                    title = prepared.displayName,
                    stage = "Sealing drop upload…",
                    fraction = 0.96f,
                    stageIndex = 3,
                    detailText = "Finalizing",
                    startedAtMs = startedAtMs,
                    bytesTransferred = prepared.sizeBytes,
                    bytesTotal = prepared.sizeBytes,
                )
                client.completeReceiveFile(dropId, initResp.receivedFileId)
            }
            succeeded = true
            prepared.displayName
        } finally {
            fileKey.fill(0)
            prepared.tempZipFile?.delete()
            if (succeeded) {
                cleanupSecretTempUris(uris)
            }
        }
    }

    suspend fun loadOwnerInbox(
        client: SealDropClient,
        dropId: String,
        privateKeyFragment: String,
    ): OwnerInboxResult = withContext(Dispatchers.IO) {
        val resp = client.getOwnerFiles(dropId)
        val decrypted = mutableListOf<DecryptedOwnerFile>()
        var failed = 0
        resp.files.forEach { entry ->
            var fileKey: ByteArray? = null
            try {
                fileKey = when (entry.keyExchange) {
                    XWingCrypto.IDENTIFIER -> XWingCrypto.unwrapFileKey(
                        wrappedKey = entry.wrappedFileKey,
                        kemCiphertext = requireNotNull(entry.kemCiphertext) { "Missing X-Wing ciphertext." },
                        wrappedKeyIv = entry.wrappedKeyIv,
                        ownerPrivateKeyFragment = privateKeyFragment,
                        dropId = dropId,
                    )
                    P256KeyExchange.IDENTIFIER -> P256KeyExchange.unwrapFileKey(
                        wrappedKey = entry.wrappedFileKey,
                        ephemeralPublicKey = requireNotNull(entry.ephemeralPublicKey) { "Missing ephemeral key." },
                        wrappedKeyIv = entry.wrappedKeyIv,
                        ownerPrivateKeyFragment = privateKeyFragment,
                    )
                    else -> error("Unsupported key exchange: ${entry.keyExchange}")
                }
                val meta = CryptoEngine.decryptMetadata(
                    Base64Url.decode(entry.encryptedMetadata),
                    fileKey,
                    Base64Url.decode(entry.metadataIv),
                )
                decrypted.add(DecryptedOwnerFile(entry, fileKey, meta))
            } catch (_: Throwable) {
                fileKey?.fill(0)
                failed++
            }
        }
        OwnerInboxResult(files = decrypted, failedCount = failed)
    }

    suspend fun downloadSendFile(
        client: SealDropClient,
        link: SealDropLink.Send,
        fileKey: ByteArray,
        metadata: FileMetadata,
        fileIvB64: String,
    ): SavedDownload = runTracked(
        client = client,
        title = metadata.filename,
        initialStage = "Connecting…",
        direction = TransferDirection.DOWNLOAD,
        bytesTotal = metadata.sizeBytes,
    ) { startedAtMs ->
        ensureSufficientCacheSpace(metadata.sizeBytes)
        val tempFile = File(appContext.cacheDir, "dl_${link.fileId}_${System.currentTimeMillis()}.part")
        val callerJob = currentCoroutineContext()[Job]
        val checkCancel = {
            if (callerJob != null && !callerJob.isActive) throw CancellationException()
        }
        try {
            val plan = DownloadPlan.fromMetadata(metadata)
            val baseIv = Base64Url.decode(fileIvB64)
            withContext(Dispatchers.IO) {
                client.downloadSendBlob(link.fileId) { stream ->
                    FileOutputStream(tempFile).use { out ->
                        StreamingCrypto.decryptStream(
                            input = stream,
                            output = out,
                            plan = plan,
                            key = fileKey,
                            baseIv = baseIv,
                            expectedSha256 = metadata.sha256,
                            onProgress = { written ->
                                val pct = (written.toFloat() / metadata.sizeBytes.coerceAtLeast(1L).toFloat())
                                    .coerceIn(0f, 1f)
                                updateProgress(
                                    title = metadata.filename,
                                    stage = "Downloading & decrypting…",
                                    fraction = pct,
                                    direction = TransferDirection.DOWNLOAD,
                                    stageIndex = if (pct < 0.5f) 1 else 2,
                                    startedAtMs = startedAtMs,
                                    bytesTransferred = written,
                                    bytesTotal = metadata.sizeBytes,
                                )
                            },
                            checkCancelled = checkCancel,
                        )
                    }
                }
            }
            updateProgress(
                title = metadata.filename,
                stage = "Verifying integrity…",
                fraction = 0.98f,
                direction = TransferDirection.DOWNLOAD,
                stageIndex = 3,
                detailText = "SHA-256 verified",
                startedAtMs = startedAtMs,
                bytesTransferred = metadata.sizeBytes,
                bytesTotal = metadata.sizeBytes,
            )
            commitToDownloads(tempFile, sanitizeFilename(metadata.filename), sanitizeMimeType(metadata.mimeType))
        } finally {
            tempFile.delete()
        }
    }

    suspend fun downloadOwnerFile(
        client: SealDropClient,
        dropId: String,
        ownerFile: DecryptedOwnerFile,
    ): SavedDownload = runTracked(
        client = client,
        title = ownerFile.metadata.filename,
        initialStage = "Connecting…",
        direction = TransferDirection.DOWNLOAD,
        bytesTotal = ownerFile.metadata.sizeBytes,
    ) { startedAtMs ->
        ensureSufficientCacheSpace(ownerFile.metadata.sizeBytes)
        val tempFile = File(appContext.cacheDir, "owner_${ownerFile.entry.receivedFileId}_${System.currentTimeMillis()}.part")
        val callerJob = currentCoroutineContext()[Job]
        val checkCancel = {
            if (callerJob != null && !callerJob.isActive) throw CancellationException()
        }
        try {
            val plan = DownloadPlan.fromMetadata(ownerFile.metadata, ownerFile.entry.chunkCount)
            val baseIv = Base64Url.decode(ownerFile.entry.fileIv)
            withContext(Dispatchers.IO) {
                client.downloadOwnerFileBlob(dropId, ownerFile.entry.receivedFileId) { stream ->
                    FileOutputStream(tempFile).use { out ->
                        StreamingCrypto.decryptStream(
                            input = stream,
                            output = out,
                            plan = plan,
                            key = ownerFile.fileKey,
                            baseIv = baseIv,
                            expectedSha256 = ownerFile.metadata.sha256,
                            onProgress = { written ->
                                val pct = (written.toFloat() / ownerFile.metadata.sizeBytes.coerceAtLeast(1L).toFloat())
                                    .coerceIn(0f, 1f)
                                updateProgress(
                                    title = ownerFile.metadata.filename,
                                    stage = "Downloading & decrypting…",
                                    fraction = pct,
                                    direction = TransferDirection.DOWNLOAD,
                                    stageIndex = if (pct < 0.5f) 1 else 2,
                                    startedAtMs = startedAtMs,
                                    bytesTransferred = written,
                                    bytesTotal = ownerFile.metadata.sizeBytes,
                                )
                            },
                            checkCancelled = checkCancel,
                        )
                    }
                }
            }
            updateProgress(
                title = ownerFile.metadata.filename,
                stage = "Verifying integrity…",
                fraction = 0.98f,
                direction = TransferDirection.DOWNLOAD,
                stageIndex = 3,
                detailText = "SHA-256 verified",
                startedAtMs = startedAtMs,
                bytesTransferred = ownerFile.metadata.sizeBytes,
                bytesTotal = ownerFile.metadata.sizeBytes,
            )
            commitToDownloads(
                tempFile,
                sanitizeFilename(ownerFile.metadata.filename),
                sanitizeMimeType(ownerFile.metadata.mimeType),
            )
        } finally {
            tempFile.delete()
        }
    }

    private suspend fun commitToDownloads(
        verifiedFile: File,
        filename: String,
        mimeType: String,
    ): SavedDownload = withContext(Dispatchers.IO) {
        val safeMime = sanitizeMimeType(mimeType)
        val size = verifiedFile.length()

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val resolver = appContext.contentResolver
            val values = ContentValues().apply {
                put(MediaStore.Downloads.DISPLAY_NAME, filename)
                put(MediaStore.Downloads.MIME_TYPE, safeMime)
                put(MediaStore.Downloads.IS_PENDING, 1)
            }
            val uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
                ?: throw IllegalStateException("Could not create entry in Downloads.")
            try {
                resolver.openOutputStream(uri)?.use { out ->
                    FileInputStream(verifiedFile).use { input -> input.copyTo(out) }
                } ?: throw IllegalStateException("Could not write to Downloads.")
                val done = ContentValues().apply { put(MediaStore.Downloads.IS_PENDING, 0) }
                resolver.update(uri, done, null, null)
                val finalName = runCatching {
                    resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                        if (c.moveToFirst() && !c.isNull(0)) c.getString(0) else null
                    }
                }.getOrNull() ?: filename
                SavedDownload(finalName, safeMime, size, uri)
            } catch (err: Throwable) {
                runCatching { resolver.delete(uri, null, null) }
                throw err
            }
        } else {
            val dir = appContext.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS)
                ?: File(appContext.cacheDir, "downloads")
            if (!dir.exists()) dir.mkdirs()
            val target = uniqueFile(dir, filename)
            FileInputStream(verifiedFile).use { input ->
                FileOutputStream(target).use { out -> input.copyTo(out) }
            }
            val uri = FileProvider.getUriForFile(appContext, "${appContext.packageName}.fileprovider", target)
            SavedDownload(target.name, safeMime, size, uri)
        }
    }

    suspend fun createHandoffCode(client: SealDropClient, fullUrl: String): HandoffOutcome =
        withContext(Dispatchers.IO) {
            val enc = HandoffCrypto.encryptHandoffUrl(fullUrl)
            val resp = client.createOpenLink(
                CreateOpenLinkRequest(
                    encryptedPayload = enc.encryptedPayload,
                    payloadIv = enc.payloadIv,
                    kdfSalt = enc.kdfSalt,
                    kdfIterations = enc.kdfIterations,
                ),
            )
            HandoffOutcome(
                code = HandoffCrypto.formatHandoffCode(resp.handoffId, enc.secret),
                expiresAt = resp.expiresAt,
            )
        }

    suspend fun resolveHandoffCode(client: SealDropClient, rawCode: String): String =
        withContext(Dispatchers.IO) {
            val parsed = HandoffCrypto.parseHandoffCode(rawCode)
                ?: throw IllegalArgumentException("Invalid handoff code format.")
            val resp = client.getOpenLink(parsed.handoffId)
            val url = HandoffCrypto.decryptHandoffUrl(
                secret = parsed.secret,
                encryptedPayload = resp.encryptedPayload,
                payloadIv = resp.payloadIv,
                kdfSalt = resp.kdfSalt,
                kdfIterations = resp.kdfIterations,
            )
            try {
                client.consumeOpenLink(parsed.handoffId)
            } catch (_: Throwable) {
                // Best-effort consume after successful decryption.
            }
            url
        }

    private fun sanitizeMimeType(raw: String): String {
        val base = raw.substringBefore(';').trim().lowercase()
        return if (MIME_PATTERN.matches(base)) base else "application/octet-stream"
    }

    private fun sanitizeFilename(name: String): String {
        val stripped = name.substringAfterLast('/').substringAfterLast('\\')
            .replace(Regex("[\\u0000-\\u001F<>:\"|?*]"), "_")
            .trim()
            .trimStart('.')
            .trim()
        val safe = if (stripped.isEmpty() || stripped == "." || stripped == "..") "sealdrop-file" else stripped
        return if (safe.length > MAX_FILENAME_CHARS) safe.take(MAX_FILENAME_CHARS) else safe
    }

    private fun deduplicateZipName(name: String, used: MutableSet<String>): String {
        if (used.add(name)) return name
        val dot = name.lastIndexOf('.')
        val stem = if (dot > 0) name.substring(0, dot) else name
        val ext = if (dot > 0) name.substring(dot) else ""
        var idx = 1
        while (true) {
            val candidate = "$stem ($idx)$ext"
            if (used.add(candidate)) return candidate
            idx++
        }
    }

    private fun uniqueFile(dir: File, name: String): File {
        var candidate = File(dir, name)
        if (!candidate.exists()) return candidate
        val dot = name.lastIndexOf('.')
        val stem = if (dot > 0) name.substring(0, dot) else name
        val ext = if (dot > 0) name.substring(dot) else ""
        var idx = 1
        while (candidate.exists()) {
            candidate = File(dir, "$stem ($idx)$ext")
            idx++
        }
        return candidate
    }

    companion object {
        private const val SECRET_TMP_DIR = "secret_tmp"
        private const val MAX_WIPE_BYTES = 1024L * 1024L
        private const val STORAGE_HEADROOM_BYTES = 4L * 1024L * 1024L
        private const val MAX_UPLOAD_RETRIES = 3
        private const val MAX_FILENAME_CHARS = 180
        private val MIME_PATTERN = Regex("^[a-z0-9.+-]+/[a-z0-9.+-]+$")
    }
}
