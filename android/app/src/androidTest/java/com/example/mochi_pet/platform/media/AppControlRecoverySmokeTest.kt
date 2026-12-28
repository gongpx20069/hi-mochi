package com.example.mochi_pet.platform.media

import android.accessibilityservice.AccessibilityServiceInfo
import android.view.accessibility.AccessibilityManager
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.example.mochi_pet.core.agent.tool.ModelImageAttachment
import com.example.mochi_pet.core.agent.tool.ToolExecutionContext
import com.example.mochi_pet.core.agent.tool.ToolRegistry
import com.example.mochi_pet.core.apps.AppCatalog
import com.example.mochi_pet.core.apps.AppInfo
import com.example.mochi_pet.core.apps.AppPlatform
import com.example.mochi_pet.core.apps.AppToolRuntime
import com.example.mochi_pet.core.apps.AppUiAction
import com.example.mochi_pet.core.apps.AppUiElement
import com.example.mochi_pet.core.apps.AppUiSnapshot
import com.example.mochi_pet.core.extensions.ExtensionToolScope
import com.example.mochi_pet.core.model.MochiSurface
import java.time.LocalDate
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.job
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class AppControlRecoverySmokeTest {
    @Test fun installedServiceSupportsDismissGestures() {
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        val service = context.getSystemService(AccessibilityManager::class.java).installedAccessibilityServiceList.single {
            val info = it.resolveInfo.serviceInfo
            info.packageName == context.packageName && info.name == AppAccessibilityService::class.java.name
        }
        assertTrue(service.capabilities and AccessibilityServiceInfo.CAPABILITY_CAN_PERFORM_GESTURES != 0)
    }

    @Test fun emptyScreenRecoversAfterManualHandoffWithoutCapturingOrActing(): Unit = runBlocking(Dispatchers.Default) {
        withTimeout(15_000) {
            val turn = AppControlTurn(currentCoroutineContext().job)
            val platform = PageFixture(turn)
            val tools = ToolRegistry(AppToolRuntime(platform).tools(ExtensionToolScope.FOREGROUND_MAIN) { true })
            val context = ToolExecutionContext(LocalDate.of(2026, 12, 27), MochiSurface.Conversation,
                modelImageInputAllowed = true, appVisionProvider = "fixture")

            val empty = tools.execute("app_read", """{"app_id":"fixture"}""", context)
            val snapshot = empty.data!!.jsonObject.getValue("snapshot").jsonObject
            assertEquals("handoff_or_return", snapshot.getValue("recovery").jsonPrimitive.content)
            assertEquals(4, platform.reads)
            assertEquals(3, platform.refreshes)
            val vision = tools.execute("app_read", """{"app_id":"fixture","vision":true}""", context)
            assertEquals("CONFLICT", vision.code)
            assertTrue(vision.modelImages.isEmpty())
            assertEquals(0, platform.captures)

            val handoff = async(start = CoroutineStart.UNDISPATCHED) {
                tools.execute("app_navigate", """{"app_id":"fixture","action":"handoff"}""", context)
            }
            assertFalse(handoff.isCompleted)
            platform.page = AppUiSnapshot(listOf(AppUiElement("page.0", "Search", listOf("click"))), false)
            turn.resume()
            val fresh = handoff.await().data!!.jsonObject.getValue("snapshot").jsonObject
            assertEquals("true", fresh.getValue("readable").jsonPrimitive.content)
            assertFalse("recovery" in fresh)
            turn.checkDispatch()
        }
    }

    private class PageFixture(private val turn: AppControlTurn) : AppPlatform {
        var page = AppUiSnapshot(emptyList(), false, "root_not_visible")
        var reads = 0
        var refreshes = 0
        var captures = 0

        override suspend fun apps() = AppCatalog(listOf(AppInfo("fixture", "fixture.reader", "Reader", true)), true, true)
        override suspend fun open(appId: String, checkActive: suspend () -> Unit) = error("Unexpected launch")
        override suspend fun returnToMochi(checkActive: suspend () -> Unit): Boolean = error("Unexpected return")
        override suspend fun captureApp(appId: String, provider: String, checkActive: suspend () -> Unit): ModelImageAttachment {
            captures++
            error("Unexpected capture")
        }

        override suspend fun appUi(
            appId: String, action: AppUiAction, ref: String?, text: String?, owner: String,
            checkActive: suspend () -> Unit,
        ): AppUiSnapshot {
            check(action == AppUiAction.READ || action == AppUiAction.HANDOFF) { "Unexpected action: $action" }
            if (action == AppUiAction.HANDOFF) turn.handoff()
            return readUntilPopulated({ refreshes++ }) {
                turn.awaitReady()
                checkActive()
                reads++
                page
            }.also { turn.observed() }
        }
    }
}
