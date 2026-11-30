package com.charles.jurysim.util

import java.net.URLDecoder
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ReportEmailTest {
    @Test
    fun mailtoUriCarriesEncodedSubjectAndBody() {
        val uri = ReportEmail.mailtoUriString("Judge", "Hello & goodbye: 100% sure?")
        assertTrue(uri.startsWith("mailto:${ReportEmail.DEVELOPER_EMAIL}?"))
        val query = uri.substringAfter('?')
        val params = query.split('&').associate {
            it.substringBefore('=') to URLDecoder.decode(it.substringAfter('='), "UTF-8")
        }
        assertEquals("Jury Simulator content report", params["subject"])
        assertEquals(ReportEmail.SUBJECT, params["subject"])
        assertTrue(params.getValue("body").contains("Hello & goodbye: 100% sure?"))
        assertTrue(params.getValue("body").contains("Speaker: Judge"))
        // Raw URI must be percent-encoded (no literal spaces) so Gmail parses it.
        assertTrue(!uri.contains(' '))
        assertTrue(uri.contains("subject=Jury%20Simulator%20content%20report"))
    }
}
