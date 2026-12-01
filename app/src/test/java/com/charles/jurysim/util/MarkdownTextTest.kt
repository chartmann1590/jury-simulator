package com.charles.jurysim.util

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class MarkdownTextTest {

    @Test
    fun `strips the bold and italic markers seen on the verdict screen`() {
        val raw = "**JUDGE COLE'S ANNOUNCEMENT**\n\n*The People versus Marcus Thorne* stands adjourned."
        val clean = MarkdownText.strip(raw)
        assertEquals("JUDGE COLE'S ANNOUNCEMENT\n\nThe People versus Marcus Thorne stands adjourned.", clean)
        assertFalse(clean.contains("*"))
    }

    @Test
    fun `strips headings blockquotes links and code`() {
        val raw = "## Statement\n> The court notes [the record](https://example.com) and `Exhibit A`."
        assertEquals("Statement\nThe court notes the record and Exhibit A.", MarkdownText.strip(raw))
    }

    @Test
    fun `plain text passes through untouched`() {
        val plain = "The jury has reached a unanimous verdict of GUILTY after 2 round(s) of voting."
        assertEquals(plain, MarkdownText.strip(plain))
    }

    @Test
    fun `unbalanced markers are removed rather than shown`() {
        assertEquals("A statement with a stray marker", MarkdownText.strip("A statement with a stray ** marker"))
    }
}
