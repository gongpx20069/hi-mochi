package com.example.mochi_pet.platform.voice

import com.example.mochi_pet.R
import com.example.mochi_pet.core.voice.SpeechPlaybackResult
import com.example.mochi_pet.core.voice.SpeechPurpose
import com.example.mochi_pet.feature.home.VoiceRuntimeFake
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class HeadsetTurnTest {
    private var connected = true
    private var recording = false
    private var reserved = false
    private val route = object : HeadsetRoute {
        override fun canPlay() = connected
        override suspend fun acquireInput(): Boolean {
            recording = connected
            return connected
        }
        override fun releaseInput() { recording = false }
    }

    private suspend fun turn(voice: VoiceRuntimeFake, reply: suspend () -> String?) =
        runHeadsetTurn(voice, route, reserve = {
            reserved = true
            AutoCloseable { reserved = false }
        }, submit = {
            assertFalse(recording)
            assertTrue(reserved)
            assertEquals("weather", it)
            "turn"
        }, awaitReply = {
            assertFalse(reserved)
            assertEquals("turn", it)
            reply()
        }, status = {})

    @Test fun `acknowledges once releases the microphone before work and never follows up`() = runTest {
        val voice = VoiceRuntimeFake("weather")
        assertNull(turn(voice) { "Sunny" })
        assertEquals(listOf("嗯？", "Sunny"), voice.spokenTexts)
        assertEquals(listOf(SpeechPurpose.WAKE_ACKNOWLEDGEMENT, SpeechPurpose.REPLY), voice.speechPurposes)
        assertEquals(1, voice.listenCount)
    }

    @Test fun `silence and failed acknowledgement never submit a request`() = runTest {
        val voice = VoiceRuntimeFake("weather")
        voice.transcripts.clear()
        assertNull(turn(voice) { error("Unexpected query") })
        assertFalse(reserved)
        assertFalse(recording)
        val failed = VoiceRuntimeFake("weather", SpeechPlaybackResult.FAILED)
        assertEquals(R.string.headset_failed, turn(failed) { error("Unexpected query") })
        assertEquals(0, failed.listenCount)
        assertFalse(reserved)
    }

    @Test fun `route changes suppress an already submitted reply`() = runTest {
        val voice = VoiceRuntimeFake("weather")
        assertEquals(R.string.headset_route, turn(voice) { connected = false; "Private" })
        assertEquals(listOf("嗯？"), voice.spokenTexts)
    }

    @Test fun `cancelled acknowledgement cannot open a microphone later`() = runTest {
        val voice = VoiceRuntimeFake("weather", autoCompleteSpeech = false)
        val job = launch(start = CoroutineStart.UNDISPATCHED) { turn(voice) { awaitCancellation() } }
        job.cancelAndJoin()
        voice.speechCallbacks.single()(SpeechPlaybackResult.COMPLETED)
        assertEquals(0, voice.listenCount)
        assertFalse(reserved)
    }
}
