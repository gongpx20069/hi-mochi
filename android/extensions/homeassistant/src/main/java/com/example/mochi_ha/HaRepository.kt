package com.example.mochi_ha

import android.Manifest
import android.app.Application
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import android.util.Log
import androidx.core.content.ContextCompat
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import java.io.File
import java.io.IOException
import java.security.GeneralSecurityException
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.SerializationException
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

class HaApplication : Application() {
    internal val repository by lazy { HaRepository(this, CoroutineScope(SupervisorJob() + Dispatchers.IO)) }
}

internal data class HaStoredState(
    val connections: List<HaConnection> = emptyList(),
    val loading: Boolean = true,
    val error: HaError? = null,
)

internal interface HaCipher {
    fun encrypt(value: String): String
    fun decrypt(value: String): String
}

internal class HaRepository(
    private val context: Context,
    scope: CoroutineScope,
    private val cipher: HaCipher = AndroidHaCipher(),
) {
    private val store = PreferenceDataStoreFactory.create(scope = scope) {
        File(context.noBackupFilesDir, "homeassistant.preferences_pb")
    }
    private val mutableState = MutableStateFlow(HaStoredState())
    val state = mutableState.asStateFlow()
    private val refreshMutex = Mutex()

    init {
        scope.launch {
            try {
                store.data.collect {
                    try {
                        mutableState.value = HaStoredState(decode(it[CONNECTIONS]), loading = false)
                    } catch (_: HaException) {
                        mutableState.value = HaStoredState(loading = false, error = HaError.STORAGE)
                        Log.w("MochiHA", "Encrypted configuration is unavailable.")
                    }
                }
            } catch (_: IOException) {
                mutableState.value = HaStoredState(loading = false, error = HaError.STORAGE)
                Log.w("MochiHA", "Configuration storage could not be read.")
            }
        }
    }

    fun lanPermissionGranted(): Boolean = Build.VERSION.SDK_INT < 37 ||
        ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_LOCAL_NETWORK) == PackageManager.PERMISSION_GRANTED

    fun accessible(): List<HaConnection> = state.value.let {
        if (it.loading || it.error != null) emptyList()
        else it.connections.filter { config -> !config.allowLan || lanPermissionGranted() }
    }

    suspend fun save(config: HaConnection, previousRevision: String?) {
        requireHa(!config.allowLan || lanPermissionGranted(), HaError.NETWORK_POLICY)
        store.edit {
            val existing = decode(it[CONNECTIONS])
            requireHa(existing.firstOrNull { entry -> entry.id == config.id }?.revision == previousRevision, HaError.CHANGED)
            val updated = existing.filterNot { entry -> entry.id == config.id } + config
            validateConnections(updated)
            it[CONNECTIONS] = cipher.encrypt(Json.encodeToString(updated))
        }
    }

    suspend fun remove(id: String, revision: String) {
        store.edit {
            val current = decode(it[CONNECTIONS])
            requireHa(current.any { entry -> entry.id == id && entry.revision == revision }, HaError.CHANGED)
            it[CONNECTIONS] = cipher.encrypt(Json.encodeToString(current.filterNot { entry -> entry.id == id }))
        }
    }

    suspend fun disconnect() { store.edit { it.remove(CONNECTIONS) } }

    suspend fun current(id: String, revision: String): HaConnection {
        val config = decode(store.data.first()[CONNECTIONS]).firstOrNull { it.id == id && it.revision == revision }
            ?: throw HaException(HaError.CHANGED)
        requireHa(!config.allowLan || lanPermissionGranted(), HaError.NETWORK_POLICY)
        return config
    }

    suspend fun authorized(id: String, revision: String): HaConnection = refreshMutex.withLock {
        val config = current(id, revision)
        if (config.expiresAt - System.currentTimeMillis() > 60_000) return@withLock config
        val refreshed = HaOAuth.refresh(config)
        save(refreshed, revision)
        current(id, revision)
    }

    private fun decode(encoded: String?): List<HaConnection> {
        if (encoded == null) return emptyList()
        try {
            return Json.decodeFromString<List<HaConnection>>(cipher.decrypt(encoded)).also(::validateConnections)
        } catch (_: SerializationException) {
            throw HaException(HaError.STORAGE)
        } catch (_: IllegalArgumentException) {
            throw HaException(HaError.STORAGE)
        }
    }

    companion object { private val CONNECTIONS = stringPreferencesKey("connections") }
}

private class AndroidHaCipher : HaCipher {
    @Synchronized
    private fun key(): SecretKey {
        val alias = "mochi_ha_connections_v1"
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        val existing = store.getKey(alias, null)
        if (existing != null) return existing as SecretKey
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").apply {
            init(KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).build())
        }.generateKey()
    }

    override fun encrypt(value: String): String {
        try {
            val cipher = Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.ENCRYPT_MODE, key()) }
            return Base64.encodeToString(cipher.iv + cipher.doFinal(value.toByteArray(Charsets.UTF_8)), Base64.NO_WRAP)
        } catch (_: GeneralSecurityException) { throw HaException(HaError.STORAGE) }
    }

    override fun decrypt(value: String): String {
        try {
            val bytes = Base64.decode(value, Base64.NO_WRAP)
            requireHa(bytes.size > 28, HaError.STORAGE)
            val cipher = Cipher.getInstance("AES/GCM/NoPadding").apply {
                init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, bytes.copyOfRange(0, 12)))
            }
            return cipher.doFinal(bytes.copyOfRange(12, bytes.size)).toString(Charsets.UTF_8)
        } catch (_: GeneralSecurityException) { throw HaException(HaError.STORAGE)
        } catch (_: IllegalArgumentException) { throw HaException(HaError.STORAGE) }
    }
}
