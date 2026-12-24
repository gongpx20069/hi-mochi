package com.example.mochi_workbuddy

import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.*
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.SocketPolicy
import org.junit.Assert.*
import org.junit.Test

class WorkBuddyChannelTest {
    @Test fun `subscribes before publish and receives replies without replaying uncertain writes`() = runBlocking {
        WorkBuddyRelayFixture().use { fixture ->
            val channel = WorkBuddyChannel(fixture.client, fixture.credentials, "me", "android", "pc")
            try {
                channel.connect()
                fixture.result = JsonPrimitive("from desktop")
                assertEquals(fixture.result, channel.request("wb:conversations:list", buildJsonArray {}))
                for (response in listOf(
                    MockResponse().setResponseCode(503).setHeader("Retry-After", "0"),
                    MockResponse().setBody("""{"error":{"code":100}}"""),
                    MockResponse().setBody("""{"code":500}"""),
                    MockResponse().setSocketPolicy(SocketPolicy.DISCONNECT_AFTER_REQUEST),
                )) {
                    fixture.publishFailure = response
                    assertTrue(runCatching {
                        channel.request("wb:conversations:sendPrompt", buildJsonArray {})
                    }.exceptionOrNull() is RemoteFailure)
                }
                assertEquals(5, fixture.publishes.get())
            } finally { channel.close() }
        }
    }

    @Test fun `prepublish and relay rejections are distinct from desktop execution errors`() = runBlocking {
        WorkBuddyRelayFixture().use { fixture ->
            val channel = WorkBuddyChannel(fixture.client, fixture.credentials, "me", "android", "pc")
            suspend fun send() = runCatching {
                channel.request("wb:conversations:sendPrompt", buildJsonArray {})
            }.exceptionOrNull()
            try {
                channel.connect()
                fixture.rejectSubscribe = true
                assertTrue(send() is RequestNotAccepted)
                assertEquals(0, fixture.publishes.get())
                fixture.rejectSubscribe = false
                for (response in listOf(
                    MockResponse().setBody("""{"error":{"code":103}}"""),
                    MockResponse().setBody("""{"code":403}"""),
                    MockResponse().setResponseCode(403),
                )) {
                    fixture.publishFailure = response
                    assertTrue(send() is RequestNotAccepted)
                }
                fixture.publishFailure = null
                fixture.desktopSuccess = false
                assertTrue(send() is RemoteFailure)
                assertEquals(4, fixture.publishes.get())
            } finally { channel.close() }
        }
    }
}
