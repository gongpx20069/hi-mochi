package com.example.mochi_pet.core.text

import org.commonmark.ext.gfm.tables.TableBlock
import org.commonmark.node.BulletList
import org.commonmark.node.Heading
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MarkdownTextTest {
    @Test fun `parser supports setext headings nested lists escaped table pipes and references`() {
        val document = parseMarkdown("Heading\n===\n\n- outer\n  - inner\n\n| A | B |\n|---|---|\n| a\\|b | [ref][r] |\n\n[r]: https://example.org")
        val blocks = markdownChildren(document).toList()
        assertTrue(blocks[0] is Heading)
        assertTrue(blocks[1] is BulletList)
        assertTrue(blocks[2] is TableBlock)
        assertEquals("Heading outer inner A; B a|b; ref", markdownSpeechText(
            "Heading\n===\n\n- outer\n  - inner\n\n| A | B |\n|---|---|\n| a\\|b | [ref][r] |\n\n[r]: https://example.org",
            "Code",
        ))
    }

    @Test fun `preview omits code destinations URLs and formatting before truncation`() {
        val text = "```sh\nsecret command\n```\n\n**Ready** [guide](https://example.org) " +
            "`secret inline` https://example.org/path\n\nNext"
        assertEquals("Ready guide Next", notificationPreview(text))
        assertEquals("", notificationPreview("```\nsecret\n```"))
        assertEquals("Ready", notificationPreview(text, 5))
        assertEquals("", notificationPreview(text, 0))
    }

    @Test fun `preview counts visible graphemes without splitting emoji or combining marks`() {
        val family = "👨‍👩‍👧‍👦"
        val flag = "🇨🇳"
        val accent = "e\u0301"
        assertEquals("a".repeat(59) + family, notificationPreview("a".repeat(59) + family + "tail"))
        assertEquals("$flag$accent", notificationPreview("$flag${accent}tail", 2))
        assertEquals("👍🏽", notificationPreview("👍🏽done", 1))
    }

    @Test fun `links allow only explicit credential-free web addresses`() {
        assertEquals("https://example.org/a?q=1", safeMarkdownLink("https://example.org/a?q=1"))
        assertEquals("http://example.org", safeMarkdownLink("http://example.org"))
        listOf("javascript:alert(1)", "file:///data/private", "intent://app", "//example.org",
            "https://user:pass@example.org", "https://", "https://example.org/\nspoof",
        ).forEach { assertNull(it, safeMarkdownLink(it)) }
    }

    @Test fun `only complete Skill frontmatter is removed including CRLF`() {
        assertEquals("# Body", stripMarkdownFrontmatter("---\r\nname: test\r\n---\r\n# Body"))
        assertEquals("---\nname: test", stripMarkdownFrontmatter("---\nname: test"))
        assertEquals("---\n\nText", stripMarkdownFrontmatter("---\n\nText"))
    }
}
