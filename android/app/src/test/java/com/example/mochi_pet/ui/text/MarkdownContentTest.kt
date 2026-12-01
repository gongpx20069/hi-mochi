package com.example.mochi_pet.ui.text

import android.app.Application
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.mochi_pet.core.text.parseMarkdown
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class MarkdownContentTest {
    @get:Rule val compose = createComposeRule()

    @Test fun `native rendering supports nested formatting safe links and image alt text`() {
        val opened = mutableListOf<String>()
        val result = markdownAnnotatedText(
            parseMarkdown("***Both*** [safe](https://example.org) [unsafe](javascript:alert) ![alt](https://example.org/image)"),
            Color.Blue, Color.Gray, opened::add,
        )
        assertEquals("Both safe unsafe alt", result.text)
        assertTrue(result.spanStyles.any { it.item.fontWeight == FontWeight.Bold })
        assertTrue(result.spanStyles.any { it.item.fontStyle == FontStyle.Italic })
        val links = result.getLinkAnnotations(0, result.length)
        assertEquals(1, links.size)
        val link = links.single().item as LinkAnnotation.Url
        link.linkInteractionListener!!.onClick(link)
        assertEquals(listOf("https://example.org"), opened)
    }

    @Test fun `code and tables have horizontal scrolling and updated text replaces old parse`() {
        val text = mutableStateOf("## Heading\n\n```text\n${"long ".repeat(50)}\n```\n\n| Left | Right |\n|---|---|\n| One | Two |")
        compose.setContent {
            MaterialTheme {
                Column(Modifier.width(240.dp)) { MarkdownContent(text.value) }
            }
        }
        compose.waitUntil(10_000) {
            compose.onAllNodesWithText("Heading").fetchSemanticsNodes().isNotEmpty()
        }
        compose.onNodeWithText("Heading").assertIsDisplayed()
        compose.onNodeWithText("Left").assertIsDisplayed()
        compose.onNodeWithText("One").assertIsDisplayed()
        val scrolling = compose.onAllNodes(
            androidx.compose.ui.test.SemanticsMatcher.keyIsDefined(SemanticsProperties.HorizontalScrollAxisRange),
        ).fetchSemanticsNodes()
        assertEquals(2, scrolling.size)
        compose.runOnIdle { text.value = "Replacement **reply**" }
        compose.waitUntil(10_000) {
            compose.onAllNodes(hasText("Replacement reply")).fetchSemanticsNodes().isNotEmpty()
        }
        compose.onNodeWithText("Heading").assertDoesNotExist()
        compose.onNodeWithText("Replacement reply").assertIsDisplayed()
    }
}
