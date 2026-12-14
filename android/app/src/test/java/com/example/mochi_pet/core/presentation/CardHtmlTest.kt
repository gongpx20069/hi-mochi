package com.example.mochi_pet.core.presentation

import org.junit.Assert.*
import org.junit.Test

class CardHtmlTest {
    @Test fun `renders layouts tables disclosure and static SVG without executable resources`() {
        val card = CardHtml.parse("""
            <section class="grid" style="gap:12px;color:var(--text)">
              <div class="panel"><strong class="metric">42</strong><p>A &amp; B</p></div>
              <details open><summary>Breakdown</summary><table><tr><th>Day</th><td>42</td></tr></table></details>
              <svg viewBox="0 0 200 100" role="img" aria-label="Trend">
                <title>Trend</title><rect x="0" y="20" width="40" height="80" fill="#123456"/>
                <polyline points="0,80 40,50 80,20" fill="none" stroke="var(--accent)"/>
                <path d="M 0 80 L 40 50 L 80 20" stroke="rgb(20,40,60)" fill="none"/>
                <text x="10" y="15">42</text>
              </svg>
            </section>
        """.trimIndent())
        assertTrue(card.fragment.contains("viewBox=\"0 0 200 100\""))
        assertTrue(card.fragment.contains("A &amp; B"))
        assertTrue(card.fragment.contains("<details open=\"\">"))
        assertTrue(card.document(0xff123456.toInt()).contains("--accent:#123456"))
        assertTrue(card.document(0).contains("default-src 'none'"))
        assertFalse(card.document(0).contains("<script"))
    }

    @Test fun `rejects executable markup external references namespace tricks and active CSS`() {
        for (input in listOf(
            "<script>alert(1)</script>", "<div onclick='alert(1)'>x</div>",
            "<iframe srcdoc='<script>alert(1)</script>'></iframe>",
            "<img src='https://example.com'>", "<a href='https://example.com'>x</a>",
            "<form action='https://example.com'><input></form>",
            "<meta http-equiv='refresh' content='0;url=https://example.com'>",
            "<style>body{color:red}</style>", "<object data='file:///data/data/test'></object>",
            "<svg><foreignObject><div>x</div></foreignObject></svg>",
            "<svg><use href='https://example.com/x.svg#x'/></svg>",
            "<svg><image href='content://private'/></svg>",
            "<svg><animate attributeName='x' values='0;100'/></svg>",
            "<svg><rect fill='url(https://example.com)'/></svg>",
            "<svg><g><div>namespace switch</div></g></svg>",
            "<math><mtext><img src=x onerror=alert(1)></mtext></math>",
            "<div style='background-color:url(https://example.com)'>x</div>",
            "<div style='color:expression(alert(1))'>x</div>",
            "<div style='color:u\\72l(https://example.com)'>x</div>",
            "<div style='color:var(--private)'>x</div>",
            "<div style='position:fixed;z-index:999'>x</div>",
            "<div style='animation:spin 1s infinite'>x</div>",
            "<div style='grid-template-columns:repeat(9999,1fr)'>x</div>",
            "<div style='width:999em'>x</div>",
            "<svg><path d='M0 0 L1e99 0'/></svg>",
            "<div title='&quot; onmouseover=&quot;alert(1)' style='color:red;behavior:url(x)'>x</div>",
        )) {
            assertThrows(input, IllegalArgumentException::class.java) { CardHtml.parse(input) }
        }
    }

    @Test fun `bounds UTF8 size nodes and nesting and keeps attribute text inert`() {
        for (input in listOf(
            " ", "x".repeat(32769), "\u4e2d".repeat(11000),
            "<br>".repeat(501), "<div>".repeat(21) + "x" + "</div>".repeat(21),
        )) assertThrows(IllegalArgumentException::class.java) { CardHtml.parse(input) }
        val card = CardHtml.parse("<p title='&quot;&gt;&lt;script&gt;alert(1)&lt;/script&gt;'>&lt;svg onload=x&gt;</p>")
        assertFalse(card.fragment.contains("<script>"))
        assertFalse(card.fragment.contains("<svg"))
        assertTrue(card.fragment.contains("&quot;"))
    }
}
