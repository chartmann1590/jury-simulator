package com.charles.jurysim.util

/**
 * Minimal markdown stripper for model-generated statements that are
 * shown in plain Text composables. The judge's mistrial announcement
 * comes back from the model littered with **bold** and *italic*
 * markers, and the verdict screen rendered them literally
 * ("**JUDGE COLE'S ANNOUNCEMENT**"). Stripping keeps the words and
 * drops the markup; anything unbalanced is removed as a stray marker
 * rather than shown to the player.
 */
object MarkdownText {

    private val heading = Regex("""(?m)^\s{0,3}#{1,6}\s+""")
    private val blockquote = Regex("""(?m)^\s{0,3}>\s?""")
    private val boldItalic = Regex("""(\*\*\*|___)(.+?)\1""", RegexOption.DOT_MATCHES_ALL)
    private val bold = Regex("""(\*\*|__)(.+?)\1""", RegexOption.DOT_MATCHES_ALL)
    private val italic = Regex("""(\*|_)(.+?)\1""", RegexOption.DOT_MATCHES_ALL)
    private val link = Regex("""\[([^\]]+)\]\([^)]*\)""")
    private val inlineCode = Regex("""`([^`]+)`""")

    fun strip(text: String): String {
        var out = text
        out = out.replace(link) { it.groupValues[1] }
        out = out.replace(boldItalic) { it.groupValues[2] }
        out = out.replace(bold) { it.groupValues[2] }
        out = out.replace(inlineCode) { it.groupValues[1] }
        out = out.replace(italic) { it.groupValues[2] }
        out = out.replace(heading, "")
        out = out.replace(blockquote, "")
        // Stray asterisks left over from unbalanced markup; a spaced
        // pair collapses to a single space so no double gap remains.
        out = out.replace(" ** ", " ")
        out = out.replace("**", "").replace("*", "")
        return out.trim()
    }
}
