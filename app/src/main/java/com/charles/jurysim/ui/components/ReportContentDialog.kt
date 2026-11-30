package com.charles.jurysim.ui.components

import android.content.Intent
import android.net.Uri
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalContext
import com.charles.jurysim.data.model.Message
import com.charles.jurysim.util.ReportEmail

/**
 * Confirmation dialog for the long-press "Report this content" action on
 * AI-generated chat messages.
 *
 * Confirming does two things:
 * 1. [onReport] records the flag locally on the device (DataStore).
 * 2. Opens a pre-filled email to the developer so the user can choose
 *    to send a copy — the app itself transmits nothing.
 *
 * The pre-fill MUST be encoded in the mailto: URI query (see
 * [ReportEmail]): Gmail ignores EXTRA_SUBJECT/EXTRA_TEXT on
 * ACTION_SENDTO, which previously produced an empty composer.
 */
@Composable
fun ReportContentDialog(
    message: Message,
    onDismiss: () -> Unit,
    onReport: (Message) -> Unit
) {
    val context = LocalContext.current
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Report this content") },
        text = {
            Text(
                "Report this AI-generated message? The report is saved on " +
                    "this device, and you can also send a copy to the " +
                    "developer by email."
            )
        },
        confirmButton = {
            TextButton(
                onClick = {
                    onReport(message)
                    val intent = Intent(Intent.ACTION_SENDTO).apply {
                        data = Uri.parse(
                            ReportEmail.mailtoUriString(message.speaker, message.content)
                        )
                        // Belt-and-braces for clients that do honour extras;
                        // the URI query above is the authoritative pre-fill.
                        putExtra(Intent.EXTRA_SUBJECT, ReportEmail.SUBJECT)
                        putExtra(
                            Intent.EXTRA_TEXT,
                            ReportEmail.body(message.speaker, message.content)
                        )
                    }
                    runCatching { context.startActivity(intent) }
                    onDismiss()
                }
            ) {
                Text("Report")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Cancel")
            }
        }
    )
}
