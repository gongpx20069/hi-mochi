package com.example.mochi_pet.core.browser

import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.*
import org.junit.Test

@OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
class UserAssistanceTest {
    @Test fun `voice schema hides choices only for voice-only clients`() {
        fun fields(mode: AssistanceMode) = assistanceSchema(mode).getValue("function").jsonObject
            .getValue("parameters").jsonObject.getValue("properties").jsonObject
        assertFalse("options" in fields(AssistanceMode.EXTERNAL))
        assertTrue("options" in fields(AssistanceMode.COMPANION))
        assertTrue("options" in fields(AssistanceMode.SCREEN))
        assertNotEquals(fields(AssistanceMode.COMPANION)["message"], fields(AssistanceMode.SCREEN)["message"])
    }

    @Test fun `screen waits ten minutes but voice questions expire in three`() = runTest {
        for (mode in AssistanceMode.entries) {
            val start = testScheduler.currentTime
            val answer = UserAssistanceCoordinator().ask("Where?", false, null, emptyList(), mode)
            assertEquals("timed_out", answer.outcome)
            assertEquals(if (mode == AssistanceMode.SCREEN) 600_000L else 180_000L, testScheduler.currentTime - start)
        }
    }

    @Test fun `only first matching browser entry starts the ten minute completion window`() = runTest {
        val coordinator = UserAssistanceCoordinator()
        val waiting = async(start = CoroutineStart.UNDISPATCHED) {
            coordinator.ask("Sign in", true, null, emptyList(), AssistanceMode.EXTERNAL)
        }
        val id = coordinator.request.value!!.id
        kotlinx.coroutines.delay(175_000)
        assertFalse(coordinator.enterBrowser("stale"))
        assertTrue(coordinator.enterBrowser(id))
        kotlinx.coroutines.delay(60_000)
        assertFalse(coordinator.enterBrowser(id))
        assertEquals("timed_out", waiting.await().outcome)
        assertEquals(775_000L, testScheduler.currentTime)
        assertFalse(coordinator.enterBrowser(id))
    }

    @Test fun `waits for matching answer and rejects duplicate or stale completion`() = runBlocking {
        val coordinator = UserAssistanceCoordinator()
        val waiting = async(start = CoroutineStart.UNDISPATCHED) {
            coordinator.ask("Which city?", false, null, listOf("London", "Paris"))
        }
        val request = requireNotNull(coordinator.request.value)
        assertFalse(waiting.isCompleted)
        assertFalse(coordinator.respond("stale", UserAssistanceAnswer("completed", "London")))
        assertTrue(coordinator.respond(request.id, UserAssistanceAnswer("completed", "Paris")))
        assertFalse(coordinator.respond(request.id, UserAssistanceAnswer("completed", "London")))
        assertEquals(UserAssistanceAnswer("completed", "Paris"), waiting.await())
        assertNull(coordinator.request.value)
    }

    @Test fun `cancelling owner clears pending request and permits a new request`() = runBlocking {
        val coordinator = UserAssistanceCoordinator()
        val first = async(start = CoroutineStart.UNDISPATCHED) { coordinator.ask("Login", true, "https://example.com", emptyList()) }
        val staleId = coordinator.request.value!!.id
        first.cancelAndJoin()
        assertNull(coordinator.request.value)
        val second = async(start = CoroutineStart.UNDISPATCHED) { coordinator.ask("Next", false, null, emptyList()) }
        assertFalse(coordinator.respond(staleId, UserAssistanceAnswer("completed")))
        assertTrue(coordinator.respond(coordinator.request.value!!.id, UserAssistanceAnswer("cancelled")))
        assertEquals("cancelled", second.await().outcome)
        assertNull(coordinator.request.value)
    }

    @Test fun `long answers are truncated without splitting a Unicode character`() = runTest {
        for (text in listOf("a".repeat(2_000), "a".repeat(2_001), "a".repeat(1_999) + "\uD83D\uDE00tail")) {
            val coordinator = UserAssistanceCoordinator()
            val waiting = async(start = CoroutineStart.UNDISPATCHED) {
                coordinator.ask("Details?", false, null, emptyList())
            }
            val id = checkNotNull(coordinator.request.value).id
            assertTrue(coordinator.respond(id, UserAssistanceAnswer("completed", text)))
            assertEquals(if (text[1_999].isHighSurrogate()) text.take(1_999) else text.take(2_000), waiting.await().answer)
            assertNull(coordinator.request.value)
        }
    }

    @Test fun `timeout clears request without pretending user completed`() = runBlocking {
        val coordinator = UserAssistanceCoordinator(timeoutMillis = 1)
        assertEquals("timed_out", coordinator.ask("Question", false, null, emptyList()).outcome)
        assertNull(coordinator.request.value)
    }

    @Test fun `invalid request leaves no pending state`() {
        val coordinator = UserAssistanceCoordinator()
        assertThrows(IllegalArgumentException::class.java) {
            runBlocking { coordinator.ask("", false, null, emptyList()) }
        }
        assertNull(coordinator.request.value)
        assertThrows(IllegalArgumentException::class.java) {
            runBlocking { coordinator.ask("Question", false, null, listOf("same", "same")) }
        }
        assertNull(coordinator.request.value)
    }
}
