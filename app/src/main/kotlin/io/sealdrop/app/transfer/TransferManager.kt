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
import io.sealdrop.app.security.VaultDropEntry
import io.sealdrop.core.api.CreateOpenLinkRequest
import io.sealdrop.core.api.OwnerFileEntry
import io.sealdrop.core.api.ReceiveFileInitRequest
import io.sealdrop.core.api.ReceiveInitRequest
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
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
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
)

data class PreparedSendFile(
    val displayName: String,
    val mimeType: String,
    val sizeBytes: Long,
    val tempZipFile: File? = null,
    val singleUri: Uri? = null,
)

class TransferManager(private val appContext: Context) {
    private val _activeTransfer = MutableStateFlow<TransferProgress?>(null)
    val activeTransfer: StateFlow<TransferProgress?> = _activeTransfer.asStateFlow()

    @Volatile
    private var currentJob: Job? = null

    fun cancelCurrentTransfer() {
        currentJob?.cancel()
        currentJob = null
        _activeTransfer.value = null
    }

    private suspend fun <T> runTracked(
        title: String,
        initialStage: String,
        direction: TransferDirection = TransferDirection.UPLOAD,
        bytesTotal: Long = 0L,
        block: suspend (startedAtMs: Long) -> T,
    ): T {
        val startedAtMs = System.currentTimeMillis()
        currentJob = currentCoroutineContext()[Job]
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
        return try {
            block(startedAtMs)
        } catch (err: CancellationException) {
            throw err
        } finally {
            currentJob = null
            _activeTransfer.value = null
        }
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

    fun inspectFileName(uri: Uri): Pair<String, Long> {
        var name = "file"
        var size = -1L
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
        return name to size
    }

    suspend fun createTempSecretTextFile(rawFilename: String, content: String): Uri = withContext(Dispatchers.IO) {
        val cleaned = content.trimEnd()
        require(cleaned.isNotEmpty()) { "Enter some text to encrypt." }
        val base = rawFilename.trim().ifEmpty { "secret-note.txt" }
        val withExt = if ('.' in base) base else "$base.txt"
        val dir = File(appContext.cacheDir, "downloads").apply { mkdirs() }
        val file = File(dir, sanitizeFilename(withExt))
        file.writeText(content, Charsets.UTF_8)
        FileProvider.getUriForFile(appContext, "${appContext.packageName}.fileprovider", file)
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
            val mime = appContext.contentResolver.getType(uri) ?: "application/octet-stream"
            val exactSize = if (reportedSize > 0L) {
                reportedSize
            } else {
                var count = 0L
                val buf = ByteArray(64 * 1024)
                appContext.contentResolver.openInputStream(uri)?.use { stream ->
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
                    appContext.contentResolver.openInputStream(uri)?.use { input ->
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

    private fun openPreparedStream(prepared: PreparedSendFile) =
        prepared.tempZipFile?.let { FileInputStream(it) }
            ?: appContext.contentResolver.openInputStream(requireNotNull(prepared.singleUri))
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
    ): SendOutcome = runTracked("Encrypting & Sending", "Preparing file…") { startedAtMs ->
        if (protectionMode == ProtectionMode.PASSPHRASE) {
            require(passphrase.length >= 8) { "Passphrase must be at least 8 characters." }
        }
        val prepared = prepareInput(uris, "Encrypting & Sending", startedAtMs)
        val fileKey = CryptoEngine.generateFileKey()
        try {
            val metadataIv = CryptoEngine.generateIv()
            val fileIv = CryptoEngine.generateIv()
            val plan = UploadPlan.create(prepared.sizeBytes, paddingLevel)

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
                    StreamingCrypto.computeChainedSha256(stream, prepared.sizeBytes, plan.chunkSizeBytes)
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
            val encMeta = CryptoEngine.encryptMetadata(meta, fileKey, metadataIv)

            updateProgress(
                title = prepared.displayName,
                stage = "Verify in browser…",
                fraction = null,
                stageIndex = 1,
                detailText = "Human check",
                startedAtMs = startedAtMs,
                bytesTotal = prepared.sizeBytes,
            )
            val authGrant = BrowserAuthHelper.authorizeInBrowser(
                client = client,
                context = appContext,
                sizeBytes = prepared.sizeBytes,
                expiryPreset = expiryPreset,
                plusToken = plusToken,
                onWaiting = {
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
                    ),
                    authGrant = authGrant,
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
                                )
                            }
                            currentCoroutineContext().ensureActive()
                            client.uploadSendPart(initResp.fileId, partIndex, partFile)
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

            var generatedAccessCode: String? = null
            val shareUrl = when (protectionMode) {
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
            val deleteUrl = initResp.deleteToken?.let {
                SealDropLinks.buildDeleteLink(initResp.fileId, it, origin)
            }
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
        }
    }

    suspend fun createReceiveDrop(
        client: SealDropClient,
        origin: String,
        label: String,
        expiryPreset: String,
        plusToken: String?,
    ): VaultDropEntry = runTracked("Creating Receive Drop", "Generating X-Wing keys…") { startedAtMs ->
        val keyPair = XWingCrypto.generateOwnerKeyPair()
        updateProgress(
            title = "Creating Receive Drop",
            stage = "Verify in browser…",
            fraction = null,
            stageIndex = 1,
            detailText = "Human check",
            startedAtMs = startedAtMs,
        )
        val grant = BrowserAuthHelper.authorizeInBrowser(
            client = client,
            context = appContext,
            sizeBytes = 1L,
            expiryPreset = "receive",
            plusToken = plusToken,
            onWaiting = {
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
                ),
                authGrant = grant,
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
    ): String = runTracked("Uploading to Drop", "Checking drop session…") { startedAtMs ->
        val session = withContext(Dispatchers.IO) { client.getReceiveSession(dropId) }
        check(session.isOpen) { "This receive drop is closed or expired." }

        val prepared = prepareInput(uris, "Uploading to Drop", startedAtMs)
        val fileKey = CryptoEngine.generateFileKey()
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
                    StreamingCrypto.computeChainedSha256(stream, prepared.sizeBytes, plan.chunkSizeBytes)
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
            val encMeta = CryptoEngine.encryptMetadata(meta, fileKey, metadataIv)

            updateProgress(
                title = prepared.displayName,
                stage = "Wrapping file key…",
                fraction = 0.12f,
                stageIndex = 1,
                detailText = session.keyExchange,
                startedAtMs = startedAtMs,
                bytesTotal = prepared.sizeBytes,
            )
            val initReq = when (session.keyExchange) {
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
                                )
                            }
                            currentCoroutineContext().ensureActive()
                            client.uploadReceivePart(dropId, initResp.receivedFileId, partIndex, partFile)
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
            prepared.displayName
        } finally {
            fileKey.fill(0)
            prepared.tempZipFile?.delete()
        }
    }

    suspend fun loadOwnerInbox(
        client: SealDropClient,
        dropId: String,
        privateKeyFragment: String,
    ): List<DecryptedOwnerFile> = withContext(Dispatchers.IO) {
        val resp = client.getOwnerFiles(dropId)
        resp.files.map { entry ->
            val fileKey = when (entry.keyExchange) {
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
            DecryptedOwnerFile(entry, fileKey, meta)
        }
    }

    suspend fun downloadSendFile(
        client: SealDropClient,
        link: SealDropLink.Send,
        fileKey: ByteArray,
        metadata: FileMetadata,
        fileIvB64: String,
    ): SavedDownload = runTracked(
        title = metadata.filename,
        initialStage = "Connecting…",
        direction = TransferDirection.DOWNLOAD,
        bytesTotal = metadata.sizeBytes,
    ) { startedAtMs ->
        val tempFile = File(appContext.cacheDir, "dl_${link.fileId}_${System.currentTimeMillis()}.part")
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
            commitToDownloads(tempFile, sanitizeFilename(metadata.filename), metadata.mimeType)
        } finally {
            tempFile.delete()
        }
    }

    suspend fun downloadOwnerFile(
        client: SealDropClient,
        dropId: String,
        ownerFile: DecryptedOwnerFile,
    ): SavedDownload = runTracked(
        title = ownerFile.metadata.filename,
        initialStage = "Connecting…",
        direction = TransferDirection.DOWNLOAD,
        bytesTotal = ownerFile.metadata.sizeBytes,
    ) { startedAtMs ->
        val tempFile = File(appContext.cacheDir, "owner_${ownerFile.entry.receivedFileId}_${System.currentTimeMillis()}.part")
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
            commitToDownloads(tempFile, sanitizeFilename(ownerFile.metadata.filename), ownerFile.metadata.mimeType)
        } finally {
            tempFile.delete()
        }
    }

    private suspend fun commitToDownloads(
        verifiedFile: File,
        filename: String,
        mimeType: String,
    ): SavedDownload = withContext(Dispatchers.IO) {
        val safeMime = mimeType.ifBlank { "application/octet-stream" }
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
                SavedDownload(filename, safeMime, size, uri)
            } catch (err: Throwable) {
                resolver.delete(uri, null, null)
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

    private fun sanitizeFilename(name: String): String {
        val base = name.substringAfterLast('/').substringAfterLast('\\')
            .replace(Regex("[\\u0000-\\u001F<>:\"|?*]"), "_")
            .trim()
        return base.ifEmpty { "sealdrop-file" }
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
}
