package com.example.mochi_pet.platform.followup

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.example.mochi_pet.core.agentlink.AgentLinkResultState
import com.example.mochi_pet.core.agentlink.pendingReport
import com.example.mochi_pet.core.channels.ConversationSource
import com.example.mochi_pet.core.channels.ConversationTaskStatus
import com.example.mochi_pet.core.channels.RoomConversationTaskStore
import com.example.mochi_pet.core.database.MochiDatabase
import com.example.mochi_pet.core.followup.Observation
import com.example.mochi_pet.core.memory.RoomAgentMemoryRepository
import com.example.mochi_pet.core.settings.ApiKeyCipher
import com.example.mochi_pet.core.settings.EncryptedSecret
import com.example.mochi_pet.platform.browser.BrowserFollowUpObserver
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class FollowUpDeviceTest {
    @Test fun followUpResultIsPendingOnceAndNotChatHistory() = runBlocking {
        val browser = BrowserFollowUpObserver({ _, _, _ -> error("Unexpected page") }, { error("Unexpected page") })
        var merged = false
        val inputs = WatchInputs(browser) { buildJsonObject { put("merged", merged) } }
        val plan = inputs.bind(Json.parseToJsonElement("""
            {"inputs":[{"name":"pr","source":"github_pr","arguments":{"owner":"demo","repo":"fixture","pull_number":1}}],
             "predicate":"current.pr.merged === true"}
        """).jsonObject) { error("Unexpected browser access") }
        assertTrue(inputs.observe(plan, null) is Observation.Progress)
        merged = true
        assertTrue(inputs.observe(plan, null) is Observation.Match)

        val context = ApplicationProvider.getApplicationContext<Context>()
        val db = Room.inMemoryDatabaseBuilder(context, MochiDatabase::class.java).build()
        try {
            val store = RoomConversationTaskStore(db, object : ApiKeyCipher {
                override fun encrypt(plaintext: String) = EncryptedSecret(plaintext.reversed(), "fixture")
                override fun decrypt(secret: EncryptedSecret) = secret.ciphertext.reversed()
            })
            val source = ConversationSource(messageId = "follow-up:fixture", replyContext = "fixture")
            val task = store.admit(plan.title, source)
            store.updateStatus(task.id, ConversationTaskStatus.RUNNING)
            store.complete(task.id, "Merged")
            assertEquals(task.id, store.admit(plan.title, source).id)
            val dao = db.conversationTaskDao()
            val report = checkNotNull(AgentLinkResultState().pendingReport(dao.pendingFollowUps().first()))
            assertEquals("Merged", report.tasks.single().result)
            val memories = RoomAgentMemoryRepository(db.agentMemoryDao())
            assertTrue(memories.observeHistory().first().isEmpty())
            dao.acknowledgeFollowUp(task.id, report.versions.single().revision)
            assertTrue(dao.pendingFollowUps().first().isEmpty())
            val failed = store.admit("Check order", ConversationSource())
            store.updateStatus(failed.id, ConversationTaskStatus.RUNNING)
            store.updateStatus(failed.id, ConversationTaskStatus.FAILED, error = "fixture")
            val history = memories.loadLocalContext("Retry", 2).recentMessages
            assertEquals(listOf("user", "assistant"), history.map { it.role })
            assertTrue(memories.loadFollowUpContext("Check order", failed.id).recentMessages.isEmpty())
        } finally {
            db.close()
        }
    }
}
