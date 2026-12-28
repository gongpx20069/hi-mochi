package com.example.mochi_pet.platform.media

import android.app.Application
import android.graphics.Rect
import android.graphics.PointF
import android.text.InputType
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityWindowInfo
import com.example.mochi_pet.core.apps.AppUiRole
import com.example.mochi_pet.core.apps.AppUiAction
import com.example.mochi_pet.core.apps.AppUiSnapshot
import com.example.mochi_pet.core.apps.AppUiElement
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import com.example.mochi_pet.core.media.MediaFailure
import com.example.mochi_pet.core.agent.tool.ToolErrorCode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Robolectric
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class AppUiPrivacyTest {
    @Test fun `manual handoff blocks dispatch until resumed and freshly observed`() = runTest {
        val turn = AppControlTurn(kotlinx.coroutines.currentCoroutineContext()[kotlinx.coroutines.Job]!!)
        val waiting = async(start = kotlinx.coroutines.CoroutineStart.UNDISPATCHED) { turn.handoff() }
        assertFalse(waiting.isCompleted)
        turn.resume()
        waiting.await()
        assertEquals(ToolErrorCode.CONFLICT, assertThrows(MediaFailure::class.java) { turn.checkDispatch() }.code)
        turn.observed()
        turn.checkDispatch()
    }
    @Test fun `five distinct apps are allowed and switching back does not spend another slot`() {
        val targets = AppTurnTargets()
        listOf("a", "b", "a", "c", "b", "d", "e").forEach(targets::enter)
        assertEquals(ToolErrorCode.CONFLICT, assertThrows(MediaFailure::class.java) { targets.enter("f") }.code)
        targets.enter("a")
    }

    @Test fun `diagnostics preserve each retry without leaking text or foreign app identity`() {
        val controller = Robolectric.buildService(AppAccessibilityService::class.java).create()
        try {
            val service = controller.get()
            val root = node("private conversation").apply { isVisibleToUser = false }
            shadowOf(service).setRootInActiveWindow(node("foreign label").apply { packageName = "fixture.foreign" })
            val trace = AppWindowTrace()
            trace.record(service, "fixture.music", root, 0, "root_not_visible")
            root.isVisibleToUser = true
            shadowOf(root).addChild(node("private child"))
            trace.record(service, "fixture.music", root, 200, null)
            val report = trace.result().toString()
            assertTrue(report.contains("\"retries\":1"))
            assertTrue(report.contains("\"visible\":false,\"children\":0"))
            assertTrue(report.contains("\"visible\":true,\"children\":1"))
            assertFalse(report.contains("private") || report.contains("foreign") || report.contains("activeRoot"))
        } finally {
            controller.destroy()
        }
    }

    @Test fun `directional scroll and drag require advertised native actions and matching drag owner`() {
        val controller = Robolectric.buildService(AppAccessibilityService::class.java).create()
        try {
            val service = controller.get()
            org.robolectric.util.ReflectionHelpers.callInstanceMethod<Unit>(service, "onServiceConnected")
            val root = node()
            val source = node("Item").apply {
                addAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_DRAG_START)
                addAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_LEFT)
            }
            val destination = node("Shelf").apply { addAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_DRAG_DROP) }
            shadowOf(root).addChild(source)
            shadowOf(root).addChild(destination)
            shadowOf(service).setRootInActiveWindow(root)
            for (item in listOf(source, destination)) {
                shadowOf(item).setRefreshReturnValue(true)
                shadowOf(item).setOnPerformActionListener { _, _ -> true }
            }
            fun read(owner: String) = service.snapshot(root, "fixture.music", owner).elements
            val first = read("owner")
            val start = first.single { "drag_start" in it.actions }
            assertTrue("scroll_left" in start.actions && "scroll_right" !in start.actions)
            assertFalse(first.any { "drag_drop" in it.actions })
            service.executeNow("fixture.music", AppUiAction.DRAG_START, start.ref, null, "owner")
            assertFalse(read("other").any { "drag_drop" in it.actions })
            val drop = read("owner").single { "drag_drop" in it.actions }
            service.executeNow("fixture.music", AppUiAction.DRAG_DROP, drop.ref, null, "owner")
            assertFalse(read("owner").any { "drag_drop" in it.actions })
        } finally {
            controller.destroy()
        }
    }

    @Suppress("DEPRECATION")
    @Test fun `focused application root overrides stale active root without reading behind a foreign focused window`() {
        val controller = Robolectric.buildService(AppAccessibilityService::class.java).create()
        val service = controller.get()
        org.robolectric.util.ReflectionHelpers.callInstanceMethod<Unit>(service, "onServiceConnected")
        val selected = node("Search")
        val foreign = node("Other").apply { packageName = "fixture.other" }
        val window = android.view.accessibility.AccessibilityWindowInfo.obtain()
        org.robolectric.util.ReflectionHelpers.callInstanceMethod<Unit>(window, "setType",
            org.robolectric.util.ReflectionHelpers.ClassParameter.from(Int::class.javaPrimitiveType,
                android.view.accessibility.AccessibilityWindowInfo.TYPE_APPLICATION))
        org.robolectric.util.ReflectionHelpers.callInstanceMethod<Unit>(window, "setFocused",
            org.robolectric.util.ReflectionHelpers.ClassParameter.from(Boolean::class.javaPrimitiveType, true))
        shadowOf(window).setRoot(selected)
        shadowOf(service).setWindows(listOf(window))
        shadowOf(service).setRootInActiveWindow(foreign)
        try {
            assertEquals(selected, service.rootFor("fixture.music"))
            shadowOf(service).setRootInActiveWindow(selected)
            shadowOf(window).setRoot(foreign)
            assertEquals(ToolErrorCode.CONFLICT, assertThrows(MediaFailure::class.java) {
                service.rootFor("fixture.music")
            }.code)
            shadowOf(window).setRoot(null)
            assertTrue(service.foregroundProblem().contains("no readable root"))
            assertEquals(ToolErrorCode.CONFLICT, assertThrows(MediaFailure::class.java) {
                service.rootFor("fixture.music")
            }.code)
            shadowOf(service).setWindows(listOf(window, window))
            assertNull(service.selectedRoot())
            assertTrue(service.foregroundProblem().startsWith("ambiguous_focus"))
            shadowOf(service).setWindows(emptyList())
            assertTrue(service.foregroundProblem().contains("no application window"))
        } finally {
            controller.destroy()
        }
    }

    @Test fun `return does not need a readable external window but still requires an unlocked connected service`() {
        val controller = Robolectric.buildService(AppAccessibilityService::class.java).create()
        val service = controller.get()
        org.robolectric.util.ReflectionHelpers.callInstanceMethod<Unit>(service, "onServiceConnected")
        try {
            assertNull(service.executeNow("fixture.music", AppUiAction.RETURN, null, null, "owner"))
            shadowOf(service.getSystemService(android.app.KeyguardManager::class.java)).setKeyguardLocked(true)
            val error = assertThrows(MediaFailure::class.java) {
                service.executeNow("fixture.music", AppUiAction.RETURN, null, null, "owner")
            }
            assertEquals(ToolErrorCode.PERMISSION_DENIED, error.code)
        } finally {
            controller.destroy()
        }
        assertThrows(MediaFailure::class.java) { service.executeNow("fixture.music", AppUiAction.RETURN, null, null, "owner") }
    }

    @Test fun `explicit dismiss labels and native close icons are actionable without enabling ad destinations`() {
        for (label in listOf("关闭按钮", "关闭广告", "取消", "稍后再说", "×", "Close ad", "Not now")) {
            val control = AppUiSemantics.describe(node(label))!!
            assertEquals(label, AppUiRole.DISMISS, control.role)
            assertEquals(listOf("click"), control.actions)
        }
        for (id in listOf("close", "iv_close", "iv_real_close_area", "ad_skip_button")) {
            val control = AppUiSemantics.describe(node(id = id))!!
            assertEquals(id, AppUiRole.DISMISS, control.role)
            assertEquals(listOf("click"), control.actions)
        }
        for (label in listOf("关闭并购买", "取消订阅", "注销账号", "观看广告", "同意", "允许", "Confirm payment")) {
            assertNull(label, AppUiSemantics.describe(node(label, id = "close")))
        }
        for (id in listOf("skip", "close_account", "close_and_subscribe", "disclose", "ad_banner")) {
            assertNull(id, AppUiSemantics.describe(node(id = id)))
        }
        assertNull(AppUiSemantics.describe(node(id = "close").apply { isEnabled = false }))
    }

    @Test fun `a close child only labels its single noninteractive wrapper not the entire ad container`() {
        val wrapper = node()
        shadowOf(wrapper).addChild(node("关闭").apply { isClickable = false })
        assertEquals(AppUiRole.DISMISS, AppUiSemantics.describe(wrapper)!!.role)
        shadowOf(wrapper).addChild(node().apply { isClickable = false })
        assertNull(AppUiSemantics.describe(wrapper))

        val banner = node()
        shadowOf(banner).addChild(node("关闭"))
        assertNull(AppUiSemantics.describe(banner))
    }

    @Test fun `unlabelled search entry inherits its bounded native search container semantics`() {
        val container = node(id = "search_box").apply { isClickable = false }
        val entry = node()
        shadowOf(container).addChild(entry)
        val search = AppUiSemantics.describe(entry)!!
        assertEquals(AppUiRole.SEARCH, search.role)
        assertEquals(listOf("click"), search.actions)
        val field = node(id = "et_searchbar").apply { isEditable = true }
        assertTrue(AppUiSemantics.describe(field)!!.actions.contains("input"))
        assertNull(AppUiSemantics.describe(node("密码", id = "search_box").apply { isEditable = true }))
    }

    @Test fun `search entry behind Compose wrappers is recognized without relabeling adjacent recognition buttons`() {
        val toolbar = node(id = "app_bar_layout_search").apply { isClickable = false }
        val row = node().apply { isClickable = false }
        val box = node(id = "search_box").apply { isClickable = false }
        val compose = node().apply { isClickable = false; className = "androidx.compose.ui.platform.ComposeView" }
        val wrapper = node().apply { isClickable = false }
        val entry = node()
        val recognition = node("Recognize music", "recognize_music")
        shadowOf(toolbar).addChild(row)
        shadowOf(row).addChild(box)
        shadowOf(row).addChild(recognition)
        shadowOf(box).addChild(compose)
        shadowOf(compose).addChild(wrapper)
        shadowOf(wrapper).addChild(entry)
        assertEquals(AppUiRole.SEARCH, AppUiSemantics.describe(entry)!!.role)
        assertEquals(listOf("click"), AppUiSemantics.describe(entry)!!.actions)
        assertNull(AppUiSemantics.describe(recognition)!!.role)
        val nestedAction = node()
        shadowOf(entry).addChild(nestedAction)
        assertNull(AppUiSemantics.describe(nestedAction))
    }

    @Test fun `rotating search suggestions do not change the entry but sensitive descendants remain blocked`() {
        val container = node(id = "search_box").apply { isClickable = false }
        val entry = node()
        val suggestion = node("Trending song A").apply { isClickable = false }
        shadowOf(container).addChild(entry)
        shadowOf(entry).addChild(suggestion)
        val initial = AppUiSemantics.describe(entry)!!
        assertEquals(AppUiRole.SEARCH, initial.role)
        assertEquals(listOf("click"), initial.actions)
        suggestion.text = "Trending song B"
        assertEquals(initial, AppUiSemantics.describe(entry))
        suggestion.text = "购买"
        assertNull(AppUiSemantics.describe(entry))

        val result = node("Requested song A", "search_key")
        val original = AppUiSemantics.describe(result)
        result.text = "Requested song B"
        assertFalse(original == AppUiSemantics.describe(result))
    }

    @Suppress("DEPRECATION")
    private fun node(label: String? = null, id: String? = null): AccessibilityNodeInfo =
        AccessibilityNodeInfo.obtain().apply {
            packageName = "fixture.music"
            className = "android.view.View"
            text = label
            viewIdResourceName = id?.let { "fixture.music:id/$it" }
            isVisibleToUser = true
            isEnabled = true
            isClickable = true
        }

    @Test fun `sensitive controls are not offered as actions but music controls remain available`() {
        for (label in listOf("登录", "确认付款", "观看广告", "发送", "Delete account", "Allow access")) {
            assertTrue(label, AppUiPrivacy.blocked(label))
        }
        for (label in listOf("搜索", "播放", "晴天 周杰伦", "Pause")) assertFalse(label, AppUiPrivacy.blocked(label))
    }

    @Test fun `empty reads retry only until populated and preserve the final diagnostic`() = runTest {
        var reads = 0
        val empty = AppUiSnapshot(emptyList(), false, "empty_accessibility_tree")
        val page = AppUiSnapshot(listOf(AppUiElement("", "Ready", emptyList())), false)
        var refreshes = 0
        assertEquals(page, readUntilPopulated({ refreshes++ }) { if (++reads == 2) page else empty })
        assertEquals(2, reads)
        assertEquals(1, refreshes)
        reads = 0
        assertEquals(empty, readUntilPopulated({ refreshes++ }) { reads++; empty })
        assertEquals(4, reads)
        assertEquals(4, refreshes)
    }

    @Test fun `invisible containers expose only visible same app children and never their own handles`() {
        val controller = Robolectric.buildService(AppAccessibilityService::class.java).create()
        try {
            val root = node("Hidden root").apply { isVisibleToUser = false }
            val wrapper = node("Hidden wrapper").apply { isVisibleToUser = false }
            shadowOf(root).addChild(wrapper)
            shadowOf(wrapper).addChild(node("Hidden").apply { isVisibleToUser = false })
            shadowOf(wrapper).addChild(node("Foreign").apply { packageName = "fixture.other" })
            fun read() = controller.get().snapshot(root, "fixture.music", "owner")
            assertEquals("no_visible_children", read().emptyReason)
            shadowOf(wrapper).addChild(node("Pay"))
            assertEquals("no_eligible_elements", read().emptyReason)
            shadowOf(wrapper).addChild(node("Chats"))
            val item = read().elements.single()
            assertEquals("Chats", item.label)
            assertEquals(listOf("click"), item.actions)
            shadowOf(wrapper).addChild(node("Password"))
            assertEquals(ToolErrorCode.PERMISSION_DENIED, assertThrows(MediaFailure::class.java) { read() }.code)
        } finally {
            controller.destroy()
        }
    }

    @Test fun `only the matching editor and owner can send the draft once`() {
        val controller = Robolectric.buildService(AppAccessibilityService::class.java).create()
        val service = controller.get()
        try {
            org.robolectric.util.ReflectionHelpers.callInstanceMethod<Unit>(service, "onServiceConnected")
            val root = node().apply { isVisibleToUser = false }
            val editor = node(id = "chat_input").apply { isEditable = true }
            val button = node("发送")
            shadowOf(root).addChild(editor)
            shadowOf(root).addChild(button)
            shadowOf(service).setRootInActiveWindow(root)
            for (item in listOf(editor, button)) {
                shadowOf(item).setRefreshReturnValue(true)
                shadowOf(item).setOnPerformActionListener { _, _ -> true }
            }
            fun read(owner: String = "owner") = service.snapshot(root, "fixture.music", owner).elements
            val input = read().single { "input" in it.actions }
            service.executeNow("fixture.music", AppUiAction.INPUT, input.ref, "你好", "owner")
            editor.text = "other"
            assertFalse(read().any { it.role == AppUiRole.SEND })
            editor.text = "你好"
            assertFalse(read("other").any { it.role == AppUiRole.SEND })
            val send = read().single { it.role == AppUiRole.SEND }
            assertTrue(service.verifyInput("owner"))
            assertFalse(service.verifyInput("owner"))
            service.executeNow("fixture.music", AppUiAction.CLICK, send.ref, null, "owner")
            assertEquals(listOf(AccessibilityNodeInfo.ACTION_CLICK), shadowOf(button).performedActions)
            assertFalse(read().any { it.role == AppUiRole.SEND })
        } finally {
            controller.destroy()
        }
    }

    @Test fun `send is click only and hidden without a matching draft`() {
        val controller = Robolectric.buildService(AppAccessibilityService::class.java).create()
        try {
            fun read(root: AccessibilityNodeInfo) = controller.get().snapshot(root, "fixture.music", "owner")
            assertEquals("empty_accessibility_tree", read(node()).emptyReason)
            assertEquals("root_not_visible", read(node().apply { isVisibleToUser = false }).emptyReason)
            for (label in listOf("发送", "Send", "Send message")) {
                val button = node(label, "btn_send").apply { isLongClickable = true }
                val control = requireNotNull(AppUiSemantics.describe(button))
                assertEquals(AppUiRole.SEND, control.role)
                assertEquals(listOf("click"), control.actions)
                assertEquals("no_eligible_elements", read(button).emptyReason)
            }
            assertNull(AppUiSemantics.describe(node("发送验证码")))
            assertNull(AppUiSemantics.describe(node("Send", "send_money_transfer")))
            assertNull(AppUiSemantics.describe(node("Send money")))
            assertTrue("input" in AppUiSemantics.describe(node(id = "chat_input").apply { isEditable = true })!!.actions)
        } finally {
            controller.destroy()
        }
    }

    @Test fun `ordinary text and long clicks are distinct from sending and private fields`() {
        val note = node(id = "note_body").apply {
            hintText = "Draft note"
            isEditable = true
            inputType = InputType.TYPE_CLASS_TEXT
        }
        assertTrue("input" in AppUiSemantics.describe(note)!!.actions)
        note.inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD
        assertTrue(AppUiSemantics.privateNode(note))
        assertNull(AppUiSemantics.describe(note))
        note.inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_VARIATION_PASSWORD
        assertTrue(AppUiSemantics.privateNode(note))
        for (id in listOf("otp_input", "verificationCode", "payment_pin", "send_message", "btnPay", "confirmPurchase")) {
            assertNull(id, AppUiSemantics.describe(node("Next", id).apply { isLongClickable = true }))
        }
        val item = node("Article").apply { isClickable = false; isLongClickable = true }
        assertEquals(listOf("long_click"), AppUiSemantics.describe(item)!!.actions)
        item.text = "Send"
        assertNull(AppUiSemantics.describe(item))
    }

    @Test fun `ordinary web semantics expose only filtered leaf text without actionable refs`() {
        val item = node("Article https://example.com/private").apply { isLongClickable = true }
        val control = AppUiSemantics.describe(item, web = true)!!
        assertEquals("Article [link]", control.label)
        assertTrue(control.actions.isEmpty())
        item.isEditable = true
        assertNull(AppUiSemantics.describe(item, web = true))
        assertNull(AppUiSemantics.describe(node("Confirm"), web = true))
        assertNull(AppUiSemantics.describe(node("Public", "otp_input"), web = true))
    }

    @Test fun `web dismissal requires explicit labels and exposes only click across app packages`() {
        for (packageName in listOf("fixture.reader", "fixture.player")) {
            for (label in listOf("关闭弹窗", "关闭广告", "跳过广告", "Close", "Skip ad")) {
                val button = node().apply {
                    this.packageName = packageName
                    className = "android.widget.Button"
                    contentDescription = label
                    isLongClickable = true
                    isScrollable = true
                    addAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_FORWARD)
                }
                val control = AppUiSemantics.describe(button, web = true)!!
                assertEquals(label, AppUiRole.DISMISS, control.role)
                assertEquals(label, listOf("click"), control.actions)
                button.isEnabled = false
                assertTrue(AppUiSemantics.describe(button, web = true)?.actions.orEmpty().isEmpty())
            }
        }
        for (button in listOf(
            node("开通会员"), node("关闭并购买"), node("Allow"), node("取消订阅"),
            node("Close").apply { contentDescription = "Subscribe" },
            node(id = "ad_close"), node("Close", "confirmPurchase"),
            node("Close").apply { isCheckable = true },
        )) {
            assertTrue(AppUiSemantics.describe(button, web = true)?.actions.orEmpty().isEmpty())
        }
        val container = node("Close")
        shadowOf(container).addChild(node("Subscribe"))
        assertNull(AppUiSemantics.describe(container, web = true))
    }

    @Test fun `web close dispatch touches once and does not replay or click changed offers`() = runTest {
        val controller = Robolectric.buildService(AppAccessibilityService::class.java).create()
        try {
            val service = controller.get()
            org.robolectric.util.ReflectionHelpers.callInstanceMethod<Unit>(service, "onServiceConnected")
            val root = node().apply { className = "android.webkit.WebView" }
            val close = node().apply {
                contentDescription = "关闭弹窗"
                className = "android.widget.Button"
                isScrollable = true
                addAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_FORWARD)
                setBoundsInScreen(Rect(90, 50, 110, 70))
            }
            shadowOf(root).addChild(close)
            shadowOf(service).setRootInActiveWindow(root)
            val window = AccessibilityWindowInfo.obtain()
            shadowOf(window).apply {
                setId(root.windowId)
                setDisplayId(0)
                setRoot(root)
                setFocused(true)
                setType(AccessibilityWindowInfo.TYPE_APPLICATION)
                setBoundsInScreen(Rect(0, 0, 100, 200))
            }
            shadowOf(service).setWindows(listOf(window))
            shadowOf(service).setCanDispatchGestures(true)
            shadowOf(close).setRefreshReturnValue(true)
            fun read() = service.snapshot(root, "fixture.music", "owner").elements.single()
            val first = read()
            assertEquals(listOf("click"), first.actions)
            assertEquals(PointF(95f, 60f), dismissalTouchPoint(close, listOf(window)))
            val action = async(start = kotlinx.coroutines.CoroutineStart.UNDISPATCHED) {
                service.execute("fixture.music", AppUiAction.CLICK, first.ref, null, "owner")
            }
            val gesture = shadowOf(service).gesturesDispatched.single()
            assertFalse(action.isCompleted)
            gesture.callback().onCompleted(gesture.description())
            action.await()
            assertTrue(shadowOf(close).performedActions.isEmpty())
            assertThrows(MediaFailure::class.java) {
                service.executeNow("fixture.music", AppUiAction.CLICK, first.ref, null, "owner")
            }
            val changed = read()
            close.contentDescription = "开通会员"
            assertEquals(ToolErrorCode.STALE_REF, assertThrows(MediaFailure::class.java) {
                service.executeNow("fixture.music", AppUiAction.CLICK, changed.ref, null, "owner")
            }.code)
            assertEquals(1, shadowOf(service).gesturesDispatched.size)
        } finally {
            controller.destroy()
        }
    }

    @Test fun `snapshots rotate short refs and refuse an entire web form or private screen`() {
        val controller = Robolectric.buildService(AppAccessibilityService::class.java).create()
        try {
            val root = node("Article")
            val web = node().apply { className = "android.webkit.WebView" }
            val title = node("Public title")
            shadowOf(web).addChild(title)
            shadowOf(root).addChild(web)
            fun read() = controller.get().snapshot(root, "fixture.music", "owner")
            val first = read().elements
            val ref = first.single { "click" in it.actions }.ref
            assertTrue(ref.length in 1..15)
            assertEquals("", first.single { it.label == "Public title" }.ref)
            assertFalse(read().elements.any { it.ref == ref })
            title.isEditable = true
            assertEquals(ToolErrorCode.PERMISSION_DENIED, assertThrows(MediaFailure::class.java) { read() }.code)
            title.isEditable = false
            root.hintText = "Verification code"
            assertEquals(ToolErrorCode.PERMISSION_DENIED, assertThrows(MediaFailure::class.java) { read() }.code)
        } finally {
            controller.destroy()
        }
    }

    @Test fun `dismiss touch rejects covered offscreen foreign and ambiguous windows`() {
        val close = node("Close").apply { setBoundsInScreen(Rect(20, 20, 40, 40)) }
        val window = touchWindow(close)
        assertEquals(PointF(30f, 30f), dismissalTouchPoint(close, listOf(window)))
        val overlay = AccessibilityWindowInfo.obtain()
        shadowOf(overlay).apply { setId(99); setLayer(2); setBoundsInScreen(Rect(0, 0, 50, 50)) }
        assertThrows(MediaFailure::class.java) { dismissalTouchPoint(close, listOf(window, overlay)) }
        assertThrows(MediaFailure::class.java) { dismissalTouchPoint(close, listOf(window, window)) }
        close.setBoundsInScreen(Rect(300, 300, 350, 350))
        assertThrows(MediaFailure::class.java) { dismissalTouchPoint(close, listOf(window)) }
        close.setBoundsInScreen(Rect(20, 20, 40, 40))
        shadowOf(window).setRoot(node().apply { packageName = "fixture.other" })
        assertThrows(MediaFailure::class.java) { dismissalTouchPoint(close, listOf(window)) }
    }

    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    @Test fun `cancelled timed out and owner cancelled dismissal gestures never retry`() = runTest {
        for (outcome in listOf("cancelled", "timeout", "owner")) {
            val controller = Robolectric.buildService(AppAccessibilityService::class.java).create()
            try {
                val service = controller.get()
                val close = node("Close").apply { setBoundsInScreen(Rect(20, 20, 40, 40)) }
                shadowOf(service).setWindows(listOf(touchWindow(close)))
                shadowOf(service).setCanDispatchGestures(true)
                val result = async(start = kotlinx.coroutines.CoroutineStart.UNDISPATCHED) {
                    runCatching { service.touchDismissControl(close) }
                }
                val gesture = shadowOf(service).gesturesDispatched.single()
                when (outcome) {
                    "cancelled" -> gesture.callback().onCancelled(gesture.description())
                    "timeout" -> advanceTimeBy(1_501)
                    else -> {
                        result.cancel()
                        gesture.callback().onCompleted(gesture.description())
                    }
                }
                if (outcome == "owner") {
                    result.join()
                    assertTrue(result.isCancelled)
                } else {
                    assertEquals(ToolErrorCode.CONFLICT, (result.await().exceptionOrNull() as MediaFailure).code)
                }
                assertEquals(1, shadowOf(service).gesturesDispatched.size)
                assertTrue(shadowOf(close).performedActions.isEmpty())
            } finally {
                controller.destroy()
            }
        }
    }

    private fun touchWindow(root: AccessibilityNodeInfo) = AccessibilityWindowInfo.obtain().also {
        shadowOf(it).apply {
            setId(root.windowId)
            setDisplayId(0)
            setRoot(root)
            setFocused(true)
            setType(AccessibilityWindowInfo.TYPE_APPLICATION)
            setBoundsInScreen(Rect(0, 0, 100, 200))
        }
    }

    @Test fun `private screen markers block snapshots and identifiable strings are redacted`() {
        assertTrue(AppUiPrivacy.privateScreen("账号与安全"))
        assertTrue(AppUiPrivacy.privateScreen("Enter password"))
        val text = AppUiPrivacy.redact("fixture@example.com https://example.com/private?q=fixture")
        assertFalse(text.contains("fixture@example.com"))
        assertFalse(text.contains("?q="))
        assertTrue(text.contains("[redacted]"))
    }

    private fun AppAccessibilityService.executeNow(
        packageName: String, action: AppUiAction, ref: String?, text: String?, owner: String,
    ): AppUiSnapshot? = runBlocking { execute(packageName, action, ref, text, owner) }
}
