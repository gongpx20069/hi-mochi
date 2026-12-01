package com.example.mochi_pet.feature.home

import android.app.Application
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.isToggleable
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.example.mochi_pet.core.tools.ExtensionProviderSummary
import com.example.mochi_pet.core.tools.ToolCatalogSummary
import com.example.mochi_pet.core.skills.MochiSkill
import com.example.mochi_pet.core.skills.SkillOrigin
import com.example.mochi_pet.core.skills.SkillReadiness
import com.example.mochi_ui.ExtensionSetupScreen
import com.example.mochi_ui.MochiTheme
import java.util.Locale
import java.time.Instant
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ExtensionSetupUiTest {
    @get:Rule val compose = createComposeRule()
    private val locale = Locale.getDefault()
    @Before fun english() { Locale.setDefault(Locale.ENGLISH) }
    @After fun restore() { Locale.setDefault(locale) }

    @Test
    fun `Skill switch waits for readiness and missing dependencies show suspension rather than read only`() {
        val skill = MochiSkill(
            id = "builtin:tencent-docs-knowledge", name = "Tencent Docs Knowledge",
            description = "Use connected document tools.", content = "# Fixture",
            origin = SkillOrigin.BUILT_IN, source = "Mochi", sourceUrl = "",
            upstreamDigest = "fixture", localDigest = "fixture", enabled = false,
            modified = false, updateAvailable = false, installedAt = Instant.EPOCH, updatedAt = Instant.EPOCH,
        )
        val current = mutableStateOf(skill)
        val readiness = mutableStateOf<SkillReadiness?>(null)
        val changes = mutableListOf<Boolean>()
        compose.setContent {
            MochiTheme {
                InstalledSkillCard(current.value, readiness.value, {},
                    { _, enabled -> changes += enabled }, {}, {})
            }
        }
        compose.onNode(isToggleable()).assertIsNotEnabled()
        readiness.value = SkillReadiness(emptySet(), emptySet(),
            anyToolRequirements = mapOf("Tencent Docs MCP" to emptySet()))
        compose.onNodeWithText("Enable at least one Tool in: Tencent Docs MCP").assertIsDisplayed()
        compose.onNode(isToggleable()).assertIsNotEnabled()
        readiness.value = SkillReadiness(emptySet(), setOf("tencent_docs_get_content"),
            anyToolRequirements = mapOf("Tencent Docs MCP" to setOf("tencent_docs_get_content")))
        compose.onNode(isToggleable()).assertIsEnabled().performClick()
        assertEquals(listOf(true), changes)
        current.value = skill.copy(enabled = true)
        readiness.value = SkillReadiness(emptySet(), emptySet(),
            anyToolRequirements = mapOf("Tencent Docs MCP" to emptySet()))
        compose.onNodeWithText("Built-in · Suspended").assertIsDisplayed()
        compose.onNode(isToggleable()).assertIsEnabled().performClick()
        assertEquals(listOf(true, false), changes)
    }

    @Test
    fun `not now grants nothing and discloses disabled tool restoration`() {
        var enabled = false
        var dismissed = false
        compose.setContent {
            MochiTheme {
                ExtensionSetupCompletionDialog(
                    ExtensionSetupKind.TERMUX, { enabled = true }, { dismissed = true },
                )
            }
        }
        compose.onNodeWithText("This also enables any disabled tools required by the Skill. Other tool choices are preserved.").assertExists()
        compose.onNodeWithText("Enabled commands run automatically for conversations, Scheduled Agents, and Subagents. Output may go to your model Provider.").assertExists()
        compose.onNodeWithText("Not now").performClick()
        assertFalse(enabled)
        assertEquals(true, dismissed)
    }

    @Test
    fun `primary action remains reachable on narrow window with large text`() {
        var clicked = false
        compose.setContent {
            CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, 2f)) {
                MochiTheme {
                    Box(Modifier.size(320.dp, 480.dp)) {
                        ExtensionSetupScreen(
                            "Termux", listOf("Prepare", "Authorize", "Verify"), 1,
                            "Back", {}, "Check connection", { clicked = true },
                        ) {
                            repeat(20) { Text("A long setup instruction that wraps onto multiple lines.") }
                        }
                    }
                }
            }
        }
        compose.onNodeWithText("Check connection").assertIsDisplayed().performClick()
        assertEquals(true, clicked)
    }

    @Test
    fun `completion rejects unknown packages and untrusted snapshots`() {
        assertNull(ExtensionSetupKind.fromPackage("com.termux"))
        assertEquals(ExtensionSetupKind.TERMUX, ExtensionSetupKind.fromPackage("com.example.mochi_pet.extension.termux"))
        assertFalse(ExtensionSetupKind.TERMUX.connected(ToolCatalogSummary(
            termux = ExtensionProviderSummary(connected = true, trusted = false),
        )))
        assertFalse(ExtensionSetupKind.MIJIA.connected(ToolCatalogSummary()))
        assertFalse(ExtensionSetupKind.AGENTLINK.connected(ToolCatalogSummary()))
        assertEquals(ExtensionSetupKind.WEBDAV, ExtensionSetupKind.fromPackage("com.example.mochi_pet.extension.webdav"))
        assertFalse(ExtensionSetupKind.WEBDAV.connected(ToolCatalogSummary(
            webdav = ExtensionProviderSummary(connected = true, trusted = false),
        )))
    }

    @Test
    fun `WebDAV enablement discloses read only defaults without granting mutations`() {
        var enabled = false
        compose.setContent {
            MochiTheme {
                ExtensionSetupCompletionDialog(ExtensionSetupKind.WEBDAV, { enabled = true }, {})
            }
        }
        compose.onNodeWithText("Read-only by default. Writing, deletion and file transfer require separate Tool switches.").assertExists()
        assertFalse(enabled)
        compose.onNodeWithText("Enable tools and Skill").performClick()
        assertEquals(true, enabled)
    }

    @Test
    fun `WebDAV descriptions use the shared medium body typography`() {
        lateinit var expected: TextStyle
        compose.setContent {
            MochiTheme {
                expected = androidx.compose.material3.MaterialTheme.typography.bodyMedium
                WebdavProviderCard(ExtensionProviderSummary(), false) {}
            }
        }
        for (text in listOf(
            "Browse a scoped WebDAV folder. File content may go to your model Provider. Foreground conversations only.",
            "Read-only by default. Writing, deletion and file transfer require separate Tool switches.",
        )) {
            val layouts = mutableListOf<TextLayoutResult>()
            compose.onNodeWithText(text).performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(layouts) }
            assertEquals(expected.fontSize, layouts.single().layoutInput.style.fontSize)
            assertEquals(expected.lineHeight, layouts.single().layoutInput.style.lineHeight)
        }
    }

    @Test
    fun `WebDAV broken configuration can be disconnected only after confirmation`() {
        var disconnected = false
        compose.setContent {
            MochiTheme {
                WebdavProviderCard(
                    ExtensionProviderSummary(installed = true, trusted = true, status = "error"),
                    disabled = false,
                ) { if (it == WebdavUiAction.Disconnect) disconnected = true }
            }
        }
        compose.onNodeWithText("Connection settings").performClick()
        compose.onNodeWithText("Disconnect").performClick()
        compose.onNodeWithText("Disconnect WebDAV?").assertIsDisplayed()
        assertFalse(disconnected)
        compose.onNodeWithText("Cancel").performClick()
        assertFalse(disconnected)
    }
}
