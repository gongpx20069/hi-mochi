package com.example.mochi_pet.core.channels

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.stringPreferencesKey
import com.example.mochi_pet.core.settings.ApiKeyCipher
import com.example.mochi_pet.core.settings.EncryptedSecret
import java.util.UUID
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

interface ChannelConnections {
    val connections: StateFlow<List<ChannelConnection>>
    suspend fun load()
    suspend fun save(draft: ChannelDraft): ChannelConnection
    suspend fun setEnabled(id: String, enabled: Boolean)
    suspend fun delete(id: String)
    suspend fun credentials(id: String): ChannelCredentials
}

class DataStoreChannelConnections(
    private val dataStore: DataStore<Preferences>,
    private val cipher: ApiKeyCipher,
) : ChannelConnections {
    @Serializable
    private data class Entry(val connection: ChannelConnection, val credentials: ChannelCredentials)

    private val key = stringPreferencesKey("channels.encrypted.v1")
    private val mutex = Mutex()
    private val state = MutableStateFlow<List<ChannelConnection>>(emptyList())
    override val connections = state.asStateFlow()

    private fun read(preferences: Preferences): List<Entry> {
        val value = preferences[key] ?: return emptyList()
        val encrypted = Json.decodeFromString<EncryptedSecret>(value)
        return Json.decodeFromString<List<Entry>>(cipher.decrypt(encrypted)).also { entries ->
            check(entries.map { it.connection.id }.distinct().size == entries.size) {
                "Channel storage contains duplicate IDs"
            }
        }
    }

    override suspend fun load() = mutex.withLock {
        state.value = read(dataStore.data.first()).map { it.connection }
    }

    private suspend fun update(transform: (List<Entry>) -> List<Entry>) {
        var saved = emptyList<Entry>()
        dataStore.updateData { preferences ->
            saved = transform(read(preferences))
            preferences.toMutablePreferences().apply {
                this[key] = Json.encodeToString(cipher.encrypt(Json.encodeToString(saved)))
            }
        }
        state.value = saved.map { it.connection }
    }

    override suspend fun save(draft: ChannelDraft): ChannelConnection = mutex.withLock {
        var result: ChannelConnection? = null
        update { entries ->
            val old = draft.id?.let { id ->
                entries.singleOrNull { it.connection.id == id }
                    ?: error("Channel no longer exists")
            }
            val name = draft.name.trim()
            val appId = draft.appId.trim()
            val ownerId = draft.ownerId.trim()
            require(name.isNotBlank() && name.length <= 100) { "Enter a channel name (up to 100 characters)" }
            require(appId.isNotBlank() && appId.length <= 256) { "Enter the bot account ID" }
            require(ownerId.isNotBlank() && ownerId.length <= 256) { "An explicit owner ID is required" }
            require(old == null || (
                old.connection.kind == draft.kind && old.connection.accountId == appId
                )) { "Create a new connection to change the bot account" }
            val secret = draft.secret.ifBlank { old?.credentials?.secret.orEmpty() }
            val token = draft.token.ifBlank { old?.credentials?.token.orEmpty() }
            require(secret.length <= 8192 && token.length <= 8192) { "Credential is too large" }
            val baseUrl = when (draft.kind) {
                ChannelKind.WECHAT -> {
                    require(token.isNotBlank()) { "WeChat requires an official iLink bot token" }
                    officialWeChatOrigin(draft.baseUrl.ifBlank { old?.credentials?.baseUrl.orEmpty() })
                }
                else -> {
                    require(draft.baseUrl.isBlank()) { "This platform uses a fixed official endpoint" }
                    require(secret.isNotBlank()) { "Enter the app secret" }
                    ""
                }
            }
            require(entries.none {
                it.connection.id != old?.connection?.id && it.connection.kind == draft.kind &&
                    (it.connection.accountId == appId ||
                        (draft.kind == ChannelKind.WECHAT && it.credentials.token == token))
            }) { "This bot already has a connection" }
            val credentials = ChannelCredentials(appId, secret, token, baseUrl)
            val authChanged = old == null || old.credentials != credentials || old.connection.ownerId != ownerId
            val connection = ChannelConnection(
                id = old?.connection?.id ?: UUID.randomUUID().toString(),
                name = name, kind = draft.kind, accountId = appId, ownerId = ownerId,
                enabled = old?.connection?.enabled ?: false,
                revision = if (authChanged) nextRevision(old?.connection?.revision ?: 0) else checkNotNull(old).connection.revision,
            )
            result = connection
            entries.filterNot { it.connection.id == connection.id } +
                Entry(connection, credentials)
        }
        checkNotNull(result)
    }

    override suspend fun setEnabled(id: String, enabled: Boolean) = mutex.withLock {
        update { entries ->
            check(entries.any { it.connection.id == id }) { "Channel no longer exists" }
            entries.map {
                if (it.connection.id != id || it.connection.enabled == enabled) it else
                    it.copy(connection = it.connection.copy(
                        enabled = enabled,
                    ))
            }
        }
    }

    override suspend fun delete(id: String) = mutex.withLock {
        update { entries -> entries.filterNot { it.connection.id == id } }
    }

    override suspend fun credentials(id: String): ChannelCredentials = mutex.withLock {
        read(dataStore.data.first()).singleOrNull { it.connection.id == id }?.credentials
            ?: error("Channel no longer exists")
    }

    private fun nextRevision(value: Long): Long {
        check(value in 0 until Long.MAX_VALUE) { "Channel revision exhausted" }
        return value + 1
    }
}
