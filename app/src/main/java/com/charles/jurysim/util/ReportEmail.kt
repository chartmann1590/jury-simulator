package com.charles.jurysim.util

import java.net.URLEncoder

/**
 * Builds the report-email mailto: URI.
 *
 * Gmail (and most mail clients) IGNORE Intent.EXTRA_SUBJECT / EXTRA_TEXT
 * on ACTION_SENDTO intents; they only pre-fill from the subject/body
 * query parameters encoded in the mailto: URI itself. The previous code
 * set a bare "mailto:<email>" data URI plus those extras, so the chooser
 * opened Gmail addressed correctly but with an empty subject and body.
 * Encoding subject+body into the URI is what survives chooser -> Gmail.
 */
object ReportEmail {
    const val DEVELOPER_EMAIL = "charles.h.hartmann1@gmail.com"
    const val SUBJECT = "Jury Simulator content report"

    fun body(speaker: String?, content: String): String =
        "Speaker: ${speaker ?: "AI"}\n\nReported message:\n$content"

    private fun encode(value: String): String =
        URLEncoder.encode(value, "UTF-8").replace("+", "%20")

    fun mailtoUriString(speaker: String?, content: String): String =
        "mailto:$DEVELOPER_EMAIL?subject=${encode(SUBJECT)}&body=${encode(body(speaker, content))}"
}
