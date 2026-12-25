package io.sealdrop.app.security

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import io.sealdrop.core.api.SealDropClient
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File
import java.io.FileOutputStream
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

@Serializable
data class VaultDropEntry(
    val dropId: String,
    val label: String,
    val origin: String,
    val keyExchange: String,
    val privateKeyFragment: String,
    val dropUrl: String,
    val ownerUrl: String,
    val expiryPreset: String,
    val createdAtEpochMs: Long,
)

@Serializable
data class VaultSendRecord(
    val fileId: String,
    val filename: String,
    val sizeBytes: Long,
    val expiresAt: String,
    val shareUrl: String?,
    val deleteUrl: String?,
    val isProtected: Boolean = false,
    val hasNote: Boolean = false,
    val createdAtEpochMs: Long,
)

@Serializable
data class VaultInboxEntry(
    val inboxId: String,
    val displayName: String,
    val origin: String,
    val publicKey: String,
    val fingerprint: String,
    val publicUrl: String,
    val secretKeyFragment: String,
    val ownerToken: String,
    val ownerUrl: String,
    val tier: String = "free",
    val isPaused: Boolean = false,
    val requiresPin: Boolean = false,
    val pendingFileCount: Int = 0,
    val createdAtEpochMs: Long,
)

@Serializable
data class VaultPairedTarget(
    val inboxId: String,
    val displayName: String,
    val origin: String,
    val publicKey: String,
    val fingerprint: String,
    val publicUrl: String,
    val requiresPin: Boolean = false,
    val pairedAtEpochMs: Long,
)

@Serializable
data class VaultState(
    val serverUrl: String = SealDropClient.DEFAULT_BASE_URL,
    val plusToken: String? = null,
    val plusTokenOrigin: String? = null,
    val flagSecure: Boolean = true,
    val rememberRecentSends: Boolean = true,
    val lanDiscoveryEnabled: Boolean = false,
    val drops: List<VaultDropEntry> = emptyList(),
    val recentSends: List<VaultSendRecord> = emptyList(),
    val personalInboxes: List<VaultInboxEntry> = emptyList(),
    val pairedTargets: List<VaultPairedTarget> = emptyList(),
)

interface VaultCipher {
    fun encrypt(plaintext: ByteArray): ByteArray
    fun decrypt(blob: ByteArray): ByteArray
    fun deleteKey() {}
}

class AndroidKeyStoreCipher(
    private val keyAlias: String = DEFAULT_KEY_ALIAS,
) : VaultCipher {
    private fun getOrCreateKey(): SecretKey {
        val ks = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
        val existing = ks.getKey(keyAlias, null) as? SecretKey
        if (existing != null) return existing
        val spec = KeyGenParameterSpec.Builder(
            keyAlias,
            KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT,
        )
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256)
            .setRandomizedEncryptionRequired(true)
            .build()
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEYSTORE)
            .apply { init(spec) }
            .generateKey()
    }

    override fun encrypt(plaintext: ByteArray): ByteArray {
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, getOrCreateKey())
        val iv = cipher.iv
        require(iv.size == IV_BYTES) { "unexpected GCM IV length ${iv.size}" }
        val ciphertext = cipher.doFinal(plaintext)
        return ByteArray(IV_BYTES + ciphertext.size).apply {
            iv.copyInto(this, 0)
            ciphertext.copyInto(this, IV_BYTES)
        }
    }

    override fun decrypt(blob: ByteArray): ByteArray {
        require(blob.size > IV_BYTES + GCM_TAG_BYTES) { "vault blob too short" }
        val iv = blob.copyOfRange(0, IV_BYTES)
        val ciphertext = blob.copyOfRange(IV_BYTES, blob.size)
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.DECRYPT_MODE, getOrCreateKey(), GCMParameterSpec(GCM_TAG_BITS, iv))
        return cipher.doFinal(ciphertext)
    }

    override fun deleteKey() {
        runCatching {
            val ks = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
            if (ks.containsAlias(keyAlias)) {
                ks.deleteEntry(keyAlias)
            }
        }.getOrNull()
    }

    companion object {
        private const val ANDROID_KEYSTORE = "AndroidKeyStore"
        private const val DEFAULT_KEY_ALIAS = "sealdrop_vault_v1"
        private const val TRANSFORMATION = "AES/GCM/NoPadding"
        const val IV_BYTES = 12
        const val GCM_TAG_BYTES = 16
        const val GCM_TAG_BITS = 128
    }
}

class KeystoreVault(
    private val vaultFile: File,
    private val cipher: VaultCipher,
) {
    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
        explicitNulls = false
    }

    private val lock = Any()
    private val _loadFailed = MutableStateFlow(false)
    val loadFailed: StateFlow<Boolean> = _loadFailed.asStateFlow()

    private val _state = MutableStateFlow(load())
    val state: StateFlow<VaultState> = _state.asStateFlow()

    fun load(): VaultState = synchronized(lock) {
        if (!vaultFile.exists()) {
            _loadFailed.value = false
            return VaultState()
        }
        var decrypted: ByteArray? = null
        return try {
            decrypted = cipher.decrypt(vaultFile.readBytes())
            val parsed = json.decodeFromString<VaultState>(decrypted.toString(Charsets.UTF_8))
            _loadFailed.value = false
            parsed
        } catch (_: Throwable) {
            _loadFailed.value = true
            VaultState()
        } finally {
            decrypted?.fill(0)
        }
    }

    fun save(next: VaultState) = synchronized(lock) {
        if (_loadFailed.value && vaultFile.exists()) {
            throw IllegalStateException("Encrypted vault could not be unlocked. Wipe vault in Settings to reset.")
        }
        val parent = vaultFile.parentFile
        if (parent != null && !parent.exists()) parent.mkdirs()
        val encoded = json.encodeToString(next).toByteArray(Charsets.UTF_8)
        try {
            val encrypted = cipher.encrypt(encoded)
            val tmp = File(vaultFile.parentFile, "${vaultFile.name}.tmp")
            FileOutputStream(tmp).use { out ->
                out.write(encrypted)
                out.fd.sync()
            }
            if (!tmp.renameTo(vaultFile)) {
                FileOutputStream(vaultFile).use { out ->
                    out.write(encrypted)
                    out.fd.sync()
                }
                tmp.delete()
            }
            _loadFailed.value = false
            _state.value = next
        } finally {
            encoded.fill(0)
        }
    }

    fun addDrop(entry: VaultDropEntry) = synchronized(lock) {
        val current = _state.value
        val updated = current.drops.filterNot { it.dropId == entry.dropId && it.origin == entry.origin }
        save(current.copy(drops = listOf(entry) + updated))
    }

    fun renameDrop(dropId: String, newLabel: String) = synchronized(lock) {
        val cleaned = newLabel.trim()
        val current = _state.value
        save(
            current.copy(
                drops = current.drops.map { drop ->
                    if (drop.dropId == dropId) {
                        drop.copy(label = cleaned.ifEmpty { "Drop ${drop.dropId.take(6)}" })
                    } else {
                        drop
                    }
                },
            ),
        )
    }

    fun removeDrop(dropId: String) = synchronized(lock) {
        val current = _state.value
        save(current.copy(drops = current.drops.filterNot { it.dropId == dropId }))
    }

    fun addSend(record: VaultSendRecord) = synchronized(lock) {
        val current = _state.value
        val updated = (listOf(record) + current.recentSends.filterNot { it.fileId == record.fileId })
            .take(MAX_RECENT_SENDS)
        save(current.copy(recentSends = updated))
    }

    fun removeSend(fileId: String) = synchronized(lock) {
        val current = _state.value
        save(current.copy(recentSends = current.recentSends.filterNot { it.fileId == fileId }))
    }

    fun updateRememberRecentSends(enabled: Boolean) = synchronized(lock) {
        val current = _state.value
        save(
            current.copy(
                rememberRecentSends = enabled,
                recentSends = if (enabled) current.recentSends else emptyList(),
            ),
        )
    }

    fun updateServerUrl(url: String) = synchronized(lock) {
        val normalized = url.trim().trimEnd('/')
        val current = _state.value
        val keepToken = current.plusToken != null &&
            (current.plusTokenOrigin ?: current.serverUrl).trimEnd('/') == normalized
        save(
            current.copy(
                serverUrl = normalized,
                plusToken = if (keepToken) current.plusToken else null,
                plusTokenOrigin = if (keepToken) normalized else null,
            ),
        )
    }

    fun updatePlusToken(token: String?, origin: String? = null) = synchronized(lock) {
        val normalized = token?.trim()?.takeIf { it.isNotEmpty() }
        val normalizedOrigin = if (normalized != null) {
            (origin ?: _state.value.serverUrl).trim().trimEnd('/')
        } else {
            null
        }
        save(_state.value.copy(plusToken = normalized, plusTokenOrigin = normalizedOrigin))
    }

    fun updateFlagSecure(enabled: Boolean) = synchronized(lock) {
        save(_state.value.copy(flagSecure = enabled))
    }

    fun setLanDiscoveryEnabled(enabled: Boolean) = synchronized(lock) {
        save(_state.value.copy(lanDiscoveryEnabled = enabled))
    }

    fun addOrUpdateInbox(entry: VaultInboxEntry) = synchronized(lock) {
        val current = _state.value
        val updated = current.personalInboxes.filterNot { it.inboxId == entry.inboxId && it.origin == entry.origin }
        save(current.copy(personalInboxes = listOf(entry) + updated))
    }

    fun updateInboxMeta(
        inboxId: String,
        displayName: String? = null,
        isPaused: Boolean? = null,
        requiresPin: Boolean? = null,
        pendingFileCount: Int? = null,
    ) = synchronized(lock) {
        val current = _state.value
        save(
            current.copy(
                personalInboxes = current.personalInboxes.map { inbox ->
                    if (inbox.inboxId == inboxId) {
                        inbox.copy(
                            displayName = displayName ?: inbox.displayName,
                            isPaused = isPaused ?: inbox.isPaused,
                            requiresPin = requiresPin ?: inbox.requiresPin,
                            pendingFileCount = pendingFileCount ?: inbox.pendingFileCount,
                        )
                    } else {
                        inbox
                    }
                },
            ),
        )
    }

    fun removeInbox(inboxId: String) = synchronized(lock) {
        val current = _state.value
        save(current.copy(personalInboxes = current.personalInboxes.filterNot { it.inboxId == inboxId }))
    }

    fun addOrUpdatePairedTarget(target: VaultPairedTarget) = synchronized(lock) {
        val current = _state.value
        val updated = current.pairedTargets.filterNot { it.inboxId == target.inboxId && it.origin == target.origin }
        save(current.copy(pairedTargets = listOf(target) + updated))
    }

    fun removePairedTarget(inboxId: String) = synchronized(lock) {
        val current = _state.value
        save(current.copy(pairedTargets = current.pairedTargets.filterNot { it.inboxId == inboxId }))
    }

    fun wipeAll() = synchronized(lock) {
        if (vaultFile.exists()) vaultFile.delete()
        val tmp = File(vaultFile.parentFile, "${vaultFile.name}.tmp")
        if (tmp.exists()) tmp.delete()
        cipher.deleteKey()
        _loadFailed.value = false
        _state.value = VaultState()
    }

    companion object {
        private const val VAULT_FILENAME = "sealdrop_vault.bin"
        private const val MAX_RECENT_SENDS = 20

        fun create(context: Context): KeystoreVault =
            KeystoreVault(
                vaultFile = File(context.filesDir, VAULT_FILENAME),
                cipher = AndroidKeyStoreCipher(),
            )
    }
}
