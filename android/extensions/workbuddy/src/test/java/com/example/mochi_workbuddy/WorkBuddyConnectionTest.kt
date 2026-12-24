package com.example.mochi_workbuddy

import android.content.Intent
import androidx.test.core.app.ApplicationProvider
import com.example.mochi_extension.*
import java.util.UUID
import kotlinx.coroutines.*
import kotlinx.coroutines.test.*
import kotlinx.serialization.json.*
import okhttp3.mockwebserver.MockResponse
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.util.ReflectionHelpers

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = WorkBuddyApp::class)
class WorkBuddyConnectionTest {
    private val session = Session(revision = "grant", cookie = "fixture", user = "me", client = "android", device = "pc")

    @Test fun `service rebind reuses the relay until idle and disconnect closes immediately`() = runBlocking {
        WorkBuddyRelayFixture().use { fixture ->
            val idle = TestScope()
            val api = WorkBuddyApi(client = fixture.client)
            val store = WorkBuddyStore(api, session, relayScope = idle) { }
            ReflectionHelpers.setField(
                ApplicationProvider.getApplicationContext<WorkBuddyApp>(), "store\$delegate", lazyOf(store))
            suspend fun call() {
                val service = Robolectric.buildService(WorkBuddyService::class.java).create()
                val intent = Intent()
                try {
                    val binder = IMochiExtensionService.Stub.asInterface(service.get().onBind(intent))
                    val response = CompletableDeferred<ExtensionToolResult>()
                    binder.callTool(ExtensionToolRequest(
                        UUID.randomUUID().toString(), "workbuddy_chat",
                        """{"action":"list","_connection":"grant"}""", 10_000,
                        ExtensionExecutionContext.FOREGROUND_MAIN,
                    ), object : IMochiToolCallback.Stub() {
                        override fun onResult(result: ExtensionToolResult) { response.complete(result) }
                    })
                    assertTrue(withTimeout(10_000) { response.await() }.success)
                } finally {
                    service.get().onUnbind(intent)
                    service.destroy()
                }
                idle.runCurrent()
            }
            try {
                call()
                idle.advanceTimeBy(30_000)
                call()
                idle.advanceTimeBy(60_001)
                call()
                assertEquals(1, fixture.grants.get())
                assertEquals(1, fixture.connections.get())
                idle.advanceTimeBy(90_001)
                idle.runCurrent()
                call()
                assertEquals(2, fixture.grants.get())
                assertEquals(2, fixture.connections.get())
                store.disconnect()
                withTimeout(5_000) { while (fixture.disconnections.get() < 2) delay(10) }
                assertTrue(runCatching {
                    store.execute(buildJsonObject { put("action", "list"); put("_connection", "grant") })
                }.isFailure)
                assertEquals(4, fixture.publishes.get())
            } finally {
                store.disconnect()
                idle.cancel()
            }
        }
    }

    @Test fun `desktop unavailable before publishing is a definite nonacceptance`() = runBlocking {
        WorkBuddyRelayFixture().use { fixture ->
            fixture.deviceAllowed = false
            val api = WorkBuddyApi(client = fixture.client)
            try {
                assertTrue(runCatching {
                    api.invoke(session, "wb:conversations:sendPrompt", buildJsonArray {})
                }.exceptionOrNull() is RequestNotAccepted)
                assertEquals(0, fixture.grants.get())
                assertEquals(0, fixture.publishes.get())
            } finally { api.close() }
        }
    }

    @Test fun `credential service failure is not reported as an explicit rejection`() = runBlocking {
        WorkBuddyRelayFixture().use { fixture ->
            fixture.credentialsFailure = MockResponse().setResponseCode(503)
            val api = WorkBuddyApi(client = fixture.client)
            try {
                assertTrue(runCatching {
                    api.invoke(session, "wb:conversations:sendPrompt", buildJsonArray {})
                }.exceptionOrNull() is RemoteFailure)
                assertEquals(0, fixture.publishes.get())
            } finally { api.close() }
        }
    }

    @Test fun `subscription timeout releases an unpublished send and allows a new explicit task`() = runBlocking {
        WorkBuddyRelayFixture().use { fixture ->
            var saved = session
            val store = WorkBuddyStore(WorkBuddyApi(client = fixture.client), saved) { saved = it }
            val send = buildJsonObject {
                put("_connection", session.revision); put("action", "send")
                put("conversation_id", "chat"); put("content", "Draft an outline")
            }
            fixture.ignoreSubscription = 2 // History succeeds; the send's subscription never acknowledges.
            try {
                assertTrue(runCatching { store.execute(send) }.exceptionOrNull() is TimeoutCancellationException)
                assertEquals(listOf("wb:conversations:requests"), fixture.publishedMethods.toList())
                assertEquals(0L, saved.sent)
                assertEquals("not_accepted", saved.outcome)
                val rejectedId = saved.messageId
                fixture.result = buildJsonObject { put("id", "new-chat") }
                assertEquals("new-chat", store.execute(buildJsonObject {
                    put("_connection", session.revision); put("action", "create")
                }).text("conversation_id"))
                fixture.result = JsonArray(emptyList())
                assertEquals("submitted", store.execute(send).text("state"))
                assertNotEquals(rejectedId, saved.messageId)
                assertEquals(1, fixture.publishedMethods.count { it == "wb:conversations:sendPrompt" })
            } finally { store.disconnect() }
        }
    }
}
