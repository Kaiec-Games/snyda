package com.kaiec.videoapp.ui

import android.content.Intent
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.dp
import com.kaiec.videoapp.R
import com.kaiec.videoapp.film.*

/**
 * A template from any AI: the app writes what to ask, the user carries it there and brings the answer
 * back. The app itself stays offline.
 */
@Suppress("DEPRECATION") // the new clipboard is not better for plain text
@Composable
fun AiScreen(onClose: () -> Unit, onTemplate: (Film) -> Unit) {
    val c = LocalContext.current; val clip = androidx.compose.ui.platform.LocalClipboardManager.current
    var wish by rememberSaveable { mutableStateOf("") }
    var copied by rememberSaveable { mutableStateOf(false) }
    var result by remember { mutableStateOf<Script.Result?>(null) }
    var typing by remember { mutableStateOf(false) }
    BackHandler(onBack = onClose)
    fun read(text: String) { val r = Script.read(text); if (r.film != null && r.notes.isEmpty()) onTemplate(r.film) else result = r }

    Column(Modifier.fillMaxSize().blobBackground().statusBarsPadding().navigationBarsPadding().imePadding()) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClose) { Icon(Icons.Rounded.Close, stringResource(R.string.close)) }
            Text(stringResource(R.string.ai_title), style = MaterialTheme.typography.titleMedium)
        }
        Column(Modifier.verticalScroll(rememberScrollState()).padding(horizontal = 18.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            Text(stringResource(R.string.ai_intro), color = Skin.Muted)
            Step(1, stringResource(R.string.ai_wish)) {
                OutlinedTextField(wish, { if (it.length <= 1000) wish = it }, Modifier.fillMaxWidth(), placeholder = { Text(stringResource(R.string.ai_wish_example), color = Skin.Faint) }, minLines = 3, shape = RoundedCornerShape(16.dp))
            }
            Step(2, stringResource(R.string.ai_ask)) {
                Text(stringResource(R.string.ai_ask_text), color = Skin.Muted, style = MaterialTheme.typography.bodySmall)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp), itemVerticalAlignment = Alignment.CenterVertically) {
                    GradientButton(stringResource(R.string.ai_copy), { clip.setText(AnnotatedString(guide(c, wish))); copied = true }, icon = if (copied) Icons.Rounded.Check else Icons.Rounded.ContentCopy, enabled = wish.isNotBlank())
                    val label = stringResource(R.string.share)
                    Tool(Icons.Rounded.Share, label, enabled = wish.isNotBlank()) { c.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, guide(c, wish)), label)) }
                }
            }
            Step(3, stringResource(R.string.ai_answer)) {
                Text(stringResource(R.string.ai_answer_text), color = Skin.Muted, style = MaterialTheme.typography.bodySmall)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp), itemVerticalAlignment = Alignment.CenterVertically) {
                    GradientButton(stringResource(R.string.ai_paste), { read(clip.getText()?.text.orEmpty()) }, icon = Icons.Rounded.ContentPaste)
                    Tool(Icons.Rounded.Keyboard, stringResource(R.string.ai_type)) { typing = true }
                }
            }
        }
    }
    if (typing) TextDialog(stringResource(R.string.ai_answer), null, "", 200_000, { typing = false }) { if (it.isNotEmpty()) read(it) }
    result?.let { r ->
        val film = r.film
        AlertDialog({ result = null }, containerColor = Skin.Surface2, title = { Text(if (film == null) stringResource(R.string.ai_unreadable) else pluralStringResource(R.plurals.ai_notes, r.notes.size, r.notes.size)) },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(stringResource(if (r.question) R.string.ai_question else if (film == null) R.string.ai_unreadable_text else R.string.ai_notes_text))
                    for (n in r.notes) Text(n, color = Skin.Muted, style = MaterialTheme.typography.bodySmall)
                }
            },
            confirmButton = { if (film != null) TextButton({ result = null; onTemplate(film) }) { Text(stringResource(R.string.ai_use)) } else TextButton({ result = null }) { Text(stringResource(R.string.close)) } },
            dismissButton = { if (r.notes.isNotEmpty()) TextButton({ clip.setText(AnnotatedString("The app could not use parts of your template. Please correct them and answer with the whole JSON again:\n" + r.notes.joinToString("\n") { "- $it" })); result = null }) { Text(stringResource(R.string.ai_copy_notes)) } })
    }
}

@Composable
private fun Step(n: Int, title: String, content: @Composable ColumnScope.() -> Unit) = Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(22.dp)).background(Skin.Surface).padding(16.dp), Arrangement.spacedBy(10.dp)) {
    Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(26.dp).clip(RoundedCornerShape(50)).background(Skin.brand), Alignment.Center) { Text("$n", style = MaterialTheme.typography.labelMedium) }
        Text(title, style = MaterialTheme.typography.titleMedium)
    }
    content()
}
