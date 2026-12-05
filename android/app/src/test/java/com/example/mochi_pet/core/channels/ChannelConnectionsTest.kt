package com.example.mochi_pet.core.channels

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.preferencesOf
import androidx.datastore.preferences.core.stringPreferencesKey
import com.example.mochi_pet.core.settings.ApiKeyCipher
import com.example.mochi_pet.core.settings.EncryptedSecret
import java.util.Base64
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class ChannelConnectionsTest {
    @Test fun `credentials are encrypted and pause rename blank edits preserve authentication revision`() = runBlocking {
        val store = Store()
        val repository = DataStoreChannelConnections(store, Cipher)
        val original = repository.save(draft())
        repository.setEnabled(original.id, true)
        val changed = repository.save(draft().copy(id = original.id, name = "My chosen name", secret = ""))
        assertEquals(original.id, changed.id)
        assertTrue(changed.enabled)
        assertEquals(original.revision, changed.revision)
        assertEquals("fixture-secret", repository.credentials(original.id).secret)
        assertFalse(store.data.value.asMap().values.single().toString().contains("fixture-secret"))
        val restored = DataStoreChannelConnections(store, Cipher)
        restored.load()
        assertEquals(listOf(changed), restored.connections.value)
    }

    @Test fun `different bots are supported but duplicate receivers and account rebinding are rejected`() = runBlocking {
        val repository = DataStoreChannelConnections(Store(), Cipher)
        val first = repository.save(draft())
        repository.save(draft().copy(appId = "second-account"))
        assertEquals(2, repository.connections.value.size)
        rejects { repository.save(draft()) }
        rejects { repository.save(draft().copy(id = first.id, appId = "replacement-account")) }
        rejects { repository.save(draft().copy(id = first.id, kind = ChannelKind.DINGTALK)) }
        assertEquals("fixture-account", repository.connections.value.first().accountId)
    }

    @Test fun `owner and credential changes fence accepted tasks without changing connection identity`() = runBlocking {
        val repository = DataStoreChannelConnections(Store(), Cipher)
        val original = repository.save(draft())
        val ownerChanged = repository.save(draft().copy(id = original.id, ownerId = "other-owner"))
        assertEquals(original.revision + 1, ownerChanged.revision)
        val secretChanged = repository.save(draft().copy(id = original.id, ownerId = "other-owner",
            secret = "replacement-fixture-secret"))
        assertEquals(ownerChanged.revision + 1, secretChanged.revision)
        assertEquals(original.id, secretChanged.id)
    }

    @Test fun `owner and origins are explicit and WeChat cannot duplicate a token under another ID`() = runBlocking {
        val repository = DataStoreChannelConnections(Store(), Cipher)
        rejects { repository.save(draft().copy(ownerId = "")) }
        rejects { repository.save(draft().copy(baseUrl = "https://open.feishu.cn/")) }
        val wechat = draft().copy(kind = ChannelKind.WECHAT, secret = "", token = "fixture-token")
        val saved = repository.save(wechat)
        assertEquals(WECHAT_ORIGIN, repository.credentials(saved.id).baseUrl)
        rejects { repository.save(wechat.copy(appId = "other-account")) }
        rejects { repository.save(wechat.copy(appId = "other-account", token = "other-token",
            baseUrl = "https://ilinkai.weixin.qq.com.evil.invalid/")) }
        rejects { repository.save(wechat.copy(id = saved.id, baseUrl = "https://ilinkai.weixin.qq.com/private")) }
        repository.save(wechat.copy(id = saved.id, token = "", name = "Renamed"))
        assertEquals("fixture-token", repository.credentials(saved.id).token)
    }

    @Test fun `corrupt storage and failed writes surface without replacing existing state`() = runBlocking {
        val store = Store()
        val repository = DataStoreChannelConnections(store, Cipher)
        val saved = repository.save(draft())
        store.failWrites = true
        assertTrue(runCatching { repository.setEnabled(saved.id, true) }.isFailure)
        assertFalse(repository.connections.value.single().enabled)
        store.failWrites = false
        val corrupt = preferencesOf(stringPreferencesKey("channels.encrypted.v1") to "invalid-json")
        store.data.value = corrupt
        assertTrue(runCatching { repository.load() }.isFailure)
        assertTrue(runCatching { repository.save(draft()) }.isFailure)
        assertEquals(corrupt, store.data.value)
        assertEquals(listOf(saved), repository.connections.value)
    }

    @Test fun `serialized edits cannot lose connections and deleted identities cannot be resurrected`() = runBlocking {
        val repository = DataStoreChannelConnections(Store(), Cipher)
        val saved = (1..8).map { index ->
            async { repository.save(draft().copy(appId = "account-$index")) }
        }.awaitAll()
        assertEquals(8, repository.connections.value.size)
        repository.delete(saved.first().id)
        assertTrue(runCatching { repository.credentials(saved.first().id) }.isFailure)
        assertTrue(runCatching {
            repository.save(draft().copy(id = saved.first().id, appId = saved.first().accountId))
        }.isFailure)
        assertEquals(7, repository.connections.value.size)
    }

    private suspend fun rejects(block: suspend () -> Unit) {
        assertTrue(runCatching { block() }.exceptionOrNull() is IllegalArgumentException)
    }

    private fun draft() = ChannelDraft(
        name = "Any name", kind = ChannelKind.FEISHU, appId = "fixture-account",
        secret = "fixture-secret", ownerId = "fixture-owner",
    )

    private class Store : DataStore<Preferences> {
        override val data = MutableStateFlow(emptyPreferences())
        var failWrites = false
        override suspend fun updateData(transform: suspend (Preferences) -> Preferences): Preferences {
            check(!failWrites) { "Fixture storage failure" }
            return transform(data.value).also { data.value = it }
        }
    }

    private object Cipher : ApiKeyCipher {
        override fun encrypt(plaintext: String) =
            EncryptedSecret(Base64.getEncoder().encodeToString(plaintext.toByteArray()), "fixture-iv")
        override fun decrypt(secret: EncryptedSecret) =
            String(Base64.getDecoder().decode(secret.ciphertext))
    }
}
