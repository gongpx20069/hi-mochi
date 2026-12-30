package com.example.mochi_pet.platform.agentlink

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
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

    @Test fun `browser page and sensitive text are excluded before encryption and write failures propagate`() = runBlocking {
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
            reports.record("browser", "Check order", "Sign in on page with private page text", true)
            reports.record("other", "密码：不应保存", "Enter verification code 123456", false)
            assertFalse(captured.contains("private page text"))
            assertFalse(captured.contains("不应保存"))
            assertFalse(captured.contains("123456"))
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
