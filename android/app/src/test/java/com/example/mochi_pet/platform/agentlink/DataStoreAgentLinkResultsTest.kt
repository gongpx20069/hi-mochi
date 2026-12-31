package com.example.mochi_pet.platform.agentlink

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import com.example.mochi_pet.core.agentlink.AgentLinkResultState
import com.example.mochi_pet.core.agentlink.AgentLinkResultVersion
import com.example.mochi_pet.core.agentlink.followed
import com.example.mochi_pet.core.agentlink.pendingReport
import com.example.mochi_pet.core.agentlink.receipt
import com.example.mochi_pet.core.settings.ApiKeyCipher
import com.example.mochi_pet.core.settings.EncryptedSecret
import com.example.mochi_pet.platform.followup.AssistanceTimeoutReports
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import android.app.Application

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class DataStoreAgentLinkResultsTest {
    @get:Rule val directory = TemporaryFolder()
    private val cipher = object : ApiKeyCipher {
        override fun encrypt(plaintext: String) = EncryptedSecret(plaintext.reversed(), "test")
        override fun decrypt(secret: EncryptedSecret) = secret.ciphertext.reversed()
    }

    @Test fun `timeout reports survive recreation and only exact local revisions are removed`() = runBlocking {
        val file = File(directory.root, "reports.preferences_pb")
        val firstJob = SupervisorJob()
        try {
            val store = PreferenceDataStoreFactory.create(scope = CoroutineScope(Dispatchers.IO + firstJob)) { file }
            val reports = AssistanceTimeoutReports(store, cipher) { 42L }
            reports.record("local", "Plan a trip", "Which city?", false)
            val first = reports.pending.first().single().version
            reports.record("local", "Plan a trip", "Which dates?", false)
            reports.record("local", "Plan a trip", "Which dates?", false)
            reports.acknowledge(listOf(first))
            DataStoreAgentLinkResults(store, cipher).clear()
            assertFalse(file.readText().contains("Which dates?"))
        } finally {
            firstJob.cancelAndJoin()
        }
        val job = SupervisorJob()
        try {
            val store = PreferenceDataStoreFactory.create(scope = CoroutineScope(Dispatchers.IO + job)) { file }
            val reports = AssistanceTimeoutReports(store, cipher)
            val report = checkNotNull(AgentLinkResultState().pendingReport(reports.pending.first()))
            assertEquals("Plan a trip", report.tasks.single().title)
            assertTrue(report.contextData().contains("Which dates?"))
            reports.acknowledge(report.versions)
            assertTrue(AssistanceTimeoutReports(store, cipher).pending.first().isEmpty())
        } finally {
            job.cancelAndJoin()
        }
    }

    @Test fun `sensitive browser text and choices are excluded before encryption and write failures propagate`() = runBlocking {
        val job = SupervisorJob()
        try {
            val store = PreferenceDataStoreFactory.create(scope = CoroutineScope(Dispatchers.IO + job)) {
                File(directory.root, "privacy.preferences_pb")
            }
            val captured = StringBuilder()
            val reports = AssistanceTimeoutReports(store, object : ApiKeyCipher by cipher {
                override fun encrypt(plaintext: String): EncryptedSecret {
                    captured.append(plaintext)
                    return cipher.encrypt(plaintext)
                }
            })
            reports.record("browser", "Check order", "Sign in with password: private page text", true)
            reports.record("other", "密码：不应保存", "Enter verification code 123456", false, listOf("password: excluded choice"))
            assertFalse(captured.contains("private page text"))
            assertFalse(captured.contains("不应保存"))
            assertFalse(captured.contains("123456"))
            assertFalse(captured.contains("excluded choice"))
            val pending = reports.pending.first()
            assertEquals(2, pending.size)
            assertTrue(pending.any { it.title == "Check order" && it.result.contains("sign-in") })
            val broken = AssistanceTimeoutReports(store, object : ApiKeyCipher by cipher {
                override fun encrypt(plaintext: String): EncryptedSecret = error("Unavailable")
            })
            try {
                broken.record("another", "Choose a route", "Which route?", false)
                fail("Expected a failed write")
            } catch (failure: IllegalStateException) {
                assertEquals("Unavailable", failure.message)
            }

            assertEquals(pending, reports.pending.first())
        } finally {
            job.cancelAndJoin()
        }
    }

    @Test fun `reports preserve the complete query and displayed question and choices across reads`() = runBlocking {
        val job = SupervisorJob()
        try {
            val store = PreferenceDataStoreFactory.create(scope = CoroutineScope(Dispatchers.IO + job)) {
                File(directory.root, "choices.preferences_pb")
            }
            val reports = AssistanceTimeoutReports(store, cipher) { 42L }
            val query = "Plan a trip with quiet stops and good food. ".repeat(3)
            val question = "Which of these places would you prefer for the first stop?\n".repeat(4)
            reports.record("local", query, question, false, listOf("London", "Paris"))
            val first = reports.pending.first().single()
            assertEquals(query, first.title)
            assertEquals("$question\n- London\n- Paris", first.result)
            assertEquals("request_user_assistance_expired", first.source)
            reports.record("local", query, question, false, listOf("London", "Berlin"))
            reports.acknowledge(listOf(first.version))
            val restored = AssistanceTimeoutReports(store, cipher).pending.first().single()
            assertEquals("$question\n- London\n- Berlin", restored.result)
            assertEquals(43L, restored.revision)
            reports.acknowledge(listOf(restored.version))
            assertTrue(reports.pending.first().isEmpty())
        } finally {
            job.cancelAndJoin()
        }
    }

    @Test fun `legacy encrypted reports remain readable and acknowledgeable with their original key and revision`() = runBlocking {
        val job = SupervisorJob()
        try {
            val store = PreferenceDataStoreFactory.create(scope = CoroutineScope(Dispatchers.IO + job)) {
                File(directory.root, "legacy.preferences_pb")
            }
            val legacy = """[{"key":"assistance_timeout:old","title":"Plan a trip","result":"User assistance timed out. Unresolved: Which city?","updatedAt":42}]"""
            store.edit { it[stringPreferencesKey("encrypted_assistance_timeouts")] = Json.encodeToString(cipher.encrypt(legacy)) }
            val reports = AssistanceTimeoutReports(store, cipher)
            val pending = reports.pending.first().single()
            assertEquals("request_user_assistance_expired", pending.source)
            assertEquals("assistance_timeout:old", pending.key)
            assertEquals(42L, pending.revision)
            reports.acknowledge(listOf(pending.version))
            assertTrue(reports.pending.first().isEmpty())
        } finally {
            job.cancelAndJoin()
        }
    }

    @Test fun `receipts and separate acknowledgements survive recreation without plaintext`() = runBlocking {
        val file = File(directory.root, "results.preferences_pb")
        val task = followed()
        var job = SupervisorJob()
        var repository = DataStoreAgentLinkResults(
            PreferenceDataStoreFactory.create(scope = CoroutineScope(Dispatchers.IO + job)) { file }, cipher,
        )
        repository.follow(task)
        repository.receive(task.key, receipt())
        repository.acknowledge(listOf(AgentLinkResultVersion(task.key, 1)), viewed = true, announced = false)
        assertFalse(repository.state.value.tasks.single().unread)
        assertTrue(repository.state.value.tasks.single().pendingAnnouncement)
        assertFalse(file.readText().contains("Remote answer"))
        job.cancelAndJoin()
        job = SupervisorJob()
        repository = DataStoreAgentLinkResults(
            PreferenceDataStoreFactory.create(scope = CoroutineScope(Dispatchers.IO + job)) { file }, cipher,
        )
        try {
            repository.load()
            assertFalse(repository.state.value.tasks.single().unread)
            assertTrue(repository.state.value.tasks.single().pendingAnnouncement)
            repository.receive(task.key, receipt().copy(revision = 2, state = "failed"))
            repository.acknowledge(listOf(AgentLinkResultVersion(task.key, 1)), viewed = true, announced = true)
            assertTrue(repository.state.value.tasks.single().unread)
            repository.receive(task.key, receipt())
            assertEquals(2, repository.state.value.tasks.single().receipt!!.revision)
            repository.acknowledge(listOf(AgentLinkResultVersion(task.key, 2)), viewed = true, announced = true)
            assertFalse(repository.state.value.tasks.single().pendingAnnouncement)
            repository.clear()
            repository.receive(task.key, receipt().copy(revision = 3))
            assertTrue(repository.state.value.tasks.isEmpty())
        } finally {
            job.cancelAndJoin()
        }
    }
}
