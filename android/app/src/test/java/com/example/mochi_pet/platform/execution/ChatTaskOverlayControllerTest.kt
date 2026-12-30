package com.example.mochi_pet.platform.execution

import android.app.Application
import android.app.KeyguardManager
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.os.PowerManager
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.mochi_pet.core.database.MochiDatabase
import com.example.mochi_pet.core.database.entity.ConversationTaskEntity
import com.example.mochi_pet.core.channels.ConversationDeliveryStatus
import com.example.mochi_pet.core.channels.ConversationTaskStatus
import com.example.mochi_pet.core.channels.ConversationTaskSummary
import com.example.mochi_pet.core.settings.AgentSettings
import com.example.mochi_pet.core.voice.VoiceRuntimeState
import com.example.mochi_pet.core.voice.SpeechPlaybackStage
import com.example.mochi_pet.feature.home.ChatPipelineStage
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onCompletion
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowLooper
import org.robolectric.shadows.ShadowSettings
import org.robolectric.util.ReflectionHelpers
import java.time.Duration

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [29, 35], application = Application::class)
class ChatTaskOverlayControllerTest {
    private val app = ApplicationProvider.getApplicationContext<Application>()
    private val windows = RecordingWindows(app.getSystemService(WindowManager::class.java))
    private val context = object : ContextWrapper(app) {
        override fun getSystemService(name: String): Any? =
            if (name == WINDOW_SERVICE) windows else super.getSystemService(name)
    }
    private val task = ConversationTaskSummary("chat", null, "", 1, ConversationTaskStatus.RUNNING,
        ConversationDeliveryStatus.NONE, null, "", 0, 0)
    private val tasks = MutableStateFlow(listOf(task))
    private val settings = MutableStateFlow(AgentSettings())

    @Before fun permissions() {
        shadowOf(app).grantPermissions("${app.packageName}.DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION")
        shadowOf(app.getSystemService(PowerManager::class.java)).setIsInteractive(true)
        shadowOf(app.getSystemService(KeyguardManager::class.java)).setKeyguardLocked(false)
        ShadowSettings.setCanDrawOverlays(true)
    }

    @Test fun `window follows visibility permissions preference lock and exclusive app control without changing tasks`() {
        controller().use { overlay ->
            overlay.setAppVisible(true)
            overlay.track(task.id)
            idle()
            assertEquals(0, windows.views.size)
            overlay.setAppVisible(false)
            idle()
            assertEquals(1, windows.views.size)
            assertEquals(WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY, windows.params!!.type)
            assertTrue(windows.params!!.flags and WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE != 0)
            overlay.setControlVisible(true)
            idle()
            assertEquals(0, windows.views.size)
            overlay.setControlVisible(false)
            idle()
            assertEquals(1, windows.views.size)
            shadowOf(app.getSystemService(KeyguardManager::class.java)).setKeyguardLocked(true)
            app.sendBroadcast(Intent(Intent.ACTION_SCREEN_OFF))
            idle()
            assertEquals(0, windows.views.size)
            shadowOf(app.getSystemService(KeyguardManager::class.java)).setKeyguardLocked(false)
            app.sendBroadcast(Intent(Intent.ACTION_USER_PRESENT))
            idle()
            assertEquals(1, windows.views.size)
            settings.value = AgentSettings(taskOverlayEnabled = false)
            idle()
            assertEquals(0, windows.views.size)
            ShadowSettings.setCanDrawOverlays(false)
            settings.value = AgentSettings()
            idle()
            assertEquals(0, windows.views.size)
            assertEquals(listOf(task), tasks.value)
        }
        assertEquals(0, windows.views.size)
    }

    @Test fun `voice input task and playback reuse one bubble and its three second hint`() {
        controller().use { overlay ->
            val voice = overlay.voiceSession()
            voice.update(VoiceRuntimeState(isListening = true))
            idle()
            val window = windows.views.single()
            assertEquals(ChatPipelineStage.LISTENING, ReflectionHelpers.callInstanceMethod<ChatPipelineStage>(overlay, "getStage"))
            assertTrue(ReflectionHelpers.callInstanceMethod<Boolean>(overlay, "getHint"))
            shadowOf(android.os.Looper.getMainLooper()).idleFor(Duration.ofSeconds(3))
            assertFalse(ReflectionHelpers.callInstanceMethod<Boolean>(overlay, "getHint"))
            voice.update(VoiceRuntimeState())
            voice.submitted(task.id)
            idle()
            assertSame(window, windows.views.single())
            assertEquals(ChatPipelineStage.THINKING, ReflectionHelpers.callInstanceMethod<ChatPipelineStage>(overlay, "getStage"))
            tasks.value = listOf(task.copy(status = ConversationTaskStatus.COMPLETED))
            voice.update(VoiceRuntimeState(playbackStage = SpeechPlaybackStage.PLAYING))
            idle()
            assertSame(window, windows.views.single())
            assertEquals(ChatPipelineStage.SPEAKING, ReflectionHelpers.callInstanceMethod<ChatPipelineStage>(overlay, "getStage"))
            shadowOf(android.os.Looper.getMainLooper()).idleFor(Duration.ofSeconds(3))
            assertFalse(ReflectionHelpers.callInstanceMethod<Boolean>(overlay, "getHint"))
            voice.close()
            idle()
            assertEquals(ConversationTaskStatus.COMPLETED,
                ReflectionHelpers.callInstanceMethod<ConversationTaskSummary>(overlay, "getSelected").status)
            assertEquals(1, windows.views.size)
        }
    }

    @Test fun `submitted voice task uses existing running versus queued selection and respects overlay gates`() {
        controller().use { overlay ->
            overlay.track(task.id)
            overlay.setAppVisible(false)
            idle()
            val voice = overlay.voiceSession()
            val queued = task.copy(id = "voice", status = ConversationTaskStatus.QUEUED, createdAt = 2)
            tasks.value = listOf(task, queued)
            voice.submitted(queued.id)
            idle()
            assertEquals(task.id, ReflectionHelpers.callInstanceMethod<ConversationTaskSummary>(overlay, "getSelected").id)
            assertEquals(1, windows.views.size)
            tasks.value = listOf(task.copy(status = ConversationTaskStatus.COMPLETED),
                queued.copy(status = ConversationTaskStatus.RUNNING))
            idle()
            assertEquals(queued.id, ReflectionHelpers.callInstanceMethod<ConversationTaskSummary>(overlay, "getSelected").id)
            shadowOf(app.getSystemService(KeyguardManager::class.java)).setKeyguardLocked(true)
            app.sendBroadcast(Intent(Intent.ACTION_SCREEN_OFF))
            idle()
            assertEquals(0, windows.views.size)
            shadowOf(app.getSystemService(KeyguardManager::class.java)).setKeyguardLocked(false)
            settings.value = AgentSettings(taskOverlayEnabled = false)
            app.sendBroadcast(Intent(Intent.ACTION_USER_PRESENT))
            idle()
            assertEquals(0, windows.views.size)
            voice.close()
            assertEquals(ConversationTaskStatus.RUNNING, tasks.value.last().status)
        }
    }

    @Test fun `failed window attachment is not retried per progress update and never cancels work`() {
        windows.reject = true
        controller().use { overlay ->
            overlay.track(task.id)
            overlay.setAppVisible(false)
            idle()
            assertEquals(1, windows.attempts)
            tasks.value = listOf(task.copy(step = "New step"))
            idle()
            assertEquals(1, windows.attempts)
            assertEquals(ConversationTaskStatus.RUNNING, tasks.value.single().status)
            windows.reject = false
            overlay.setAppVisible(true)
            idle()
            overlay.setAppVisible(false)
            idle()
            assertEquals(1, windows.views.size)
            tasks.value = listOf(task.copy(status = ConversationTaskStatus.COMPLETED))
            idle()
            assertEquals(1, windows.views.size)
            overlay.setAppVisible(true)
            idle()
            overlay.setAppVisible(false)
            idle()
            assertEquals(0, windows.views.size)
        }
    }

    @Test fun `return reuses existing chat and does not hide the running task on the next background transition`() {
        controller().use { overlay ->
            overlay.track(task.id)
            overlay.setAppVisible(false)
            idle()
            overlay.returnToChat()
            val intent = shadowOf(app).nextStartedActivity
            assertEquals(MochiForegroundService.ACTION_OPEN_CONVERSATION, intent.action)
            assertTrue(intent.flags and Intent.FLAG_ACTIVITY_CLEAR_TOP != 0)
            assertTrue(intent.flags and Intent.FLAG_ACTIVITY_SINGLE_TOP != 0)
            assertEquals(0, windows.views.size)
            overlay.setAppVisible(true)
            idle()
            overlay.setAppVisible(false)
            idle()
            assertEquals(1, windows.views.size)
            assertEquals(listOf(task), tasks.value)
        }
    }

    @Test fun `Room terminal receipts retain badges release subscriptions and never return after foreground`() = runBlocking {
        val database = Room.inMemoryDatabaseBuilder(app, MochiDatabase::class.java).build()
        try {
            val dao = database.conversationTaskDao()
            for (status in listOf(ConversationTaskStatus.COMPLETED, ConversationTaskStatus.CANCELLED)) {
                val entity = ConversationTaskEntity(
                    id = status.name, dedupeKey = null, connectionId = null, connectionName = "",
                    platform = "local", accountId = "", connectionRevision = 0, conversationId = "",
                    senderId = "", messageId = "", replyCiphertext = null, replyIv = null,
                    query = "Synthetic task", createdAt = 1, updatedAt = 1, status = "RUNNING",
                    reply = null, error = null, delivery = "NONE", deliveryError = null, step = "",
                )
                dao.insert(entity)
                var observed: ConversationTaskStatus? = null
                var finished = false
                ChatTaskOverlayController(context, { id ->
                    dao.observeSummary(id).onEach { observed = it?.status }.onCompletion { finished = true }
                }, settings, MutableStateFlow(null)).use { overlay ->
                    overlay.track(entity.id)
                    overlay.setAppVisible(false)
                    await { windows.views.size == 1 }
                    dao.update(entity.copy(status = status.name, updatedAt = 2))
                    assertTrue(dao.observeTasks().first().none { it.id == entity.id })
                    await { finished }
                    assertEquals(status, observed)
                    assertEquals(1, windows.views.size)
                    overlay.setAppVisible(true)
                    idle()
                    assertEquals(0, windows.views.size)
                    overlay.setAppVisible(false)
                    idle()
                    assertEquals(0, windows.views.size)
                }
            }
        } finally {
            database.close()
        }
    }

    private fun controller() = ChatTaskOverlayController(context,
        { id -> tasks.map { list -> list.find { it.id == id } } }, settings, MutableStateFlow(null))
    private fun idle() = ShadowLooper.idleMainLooper()
    private fun await(condition: () -> Boolean) {
        val deadline = System.nanoTime() + java.util.concurrent.TimeUnit.SECONDS.toNanos(10)
        while (System.nanoTime() < deadline) {
            idle()
            if (condition()) return
            Thread.sleep(10)
        }
        assertTrue("Timed out waiting for Room observation", condition())
    }

    private class RecordingWindows(delegate: WindowManager) : WindowManager by delegate {
        val views = mutableListOf<View>()
        var params: WindowManager.LayoutParams? = null
        var reject = false
        var attempts = 0
        override fun addView(view: View, params: ViewGroup.LayoutParams) {
            attempts++
            if (reject) throw WindowManager.BadTokenException("Fixture permission revocation")
            this.params = params as WindowManager.LayoutParams
            views += view
        }
        override fun removeViewImmediate(view: View) { views -= view }
    }
}
