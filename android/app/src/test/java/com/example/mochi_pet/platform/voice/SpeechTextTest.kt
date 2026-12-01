package com.example.mochi_pet.platform.voice

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class SpeechTextTest {
    @Test
    fun `formatting links references and bare URLs become readable speech`() {
        assertEquals(
            "Read the guide and notes. Run status.",
            speechText(
                "# Read **the [guide](https://example.com/a_(b))** and [notes][n].\n\n" +
                    "Run `status`. https://example.org\n\n[n]: https://example.org \"Title\"",
            ),
        )
    }

    @Test
    fun `balanced destinations and optional titles do not leak URL fragments`() {
        assertEquals(
            "Guide, source, notes.",
            speechText(
                "[Guide](https://example.com/a_(b(c))?q=1#part), " +
                    "[source](<https://example.com/a(b)> \"Tooltip (not spoken)\"), " +
                    "[notes](https://example.org 'Another title').",
            ),
        )
    }

    @Test
    fun `labels preserve brackets and escaped punctuation`() {
        assertEquals(
            "A [short] guide and closing ] bracket",
            speechText("""[A [short] guide](https://example.com/a\(b\)) and [closing \] bracket](/guide)"""),
        )
    }

    @Test
    fun `fenced and indented code use a localized cue including unclosed fences`() {
        assertEquals(
            "说明 请在屏幕上查看代码。 结尾 请在屏幕上查看代码。",
            speechText("说明\n\n    secret command\n\n结尾\n\n```sh\nanother secret", "请在屏幕上查看代码。"),
        )
    }

    @Test
    fun `tables quotes and nested lists retain cells and labels without syntax`() {
        assertEquals(
            "Name; Value One; 1 Two; 2 Quoted First Second",
            speechText(
                "| Name | Value |\n| --- | --- |\n| One | **1** |\n| Two | 2 |\n\n" +
                    "> Quoted\n\n- First\n  - Second",
            ),
        )
    }

    @Test
    fun `image labels survive without fetching and URL labels and malformed links do not speak URLs`() {
        val result = speechText(
            "![Diagram](https://example.org/image.png) <https://example.org> " +
                "[broken](https://example.org/path [https://example.org](https://example.org)",
        )
        assertFalse(result.contains("https"))
        assertFalse(result.contains("image.png"))
        assertEquals("Diagram", speechText("![Diagram](https://example.org/image.png)"))
    }

    @Test
    fun `empty links normalize spacing and HTML blocks are omitted`() {
        assertEquals("Before after", speechText("Before [](https://example.com) after"))
        assertEquals("Visible", speechText("<script>hidden()</script>\n\nVisible"))
    }
}
