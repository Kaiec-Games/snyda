package com.kaiec.videoapp.ui

import android.content.Intent
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.dp
import com.kaiec.videoapp.R
import com.kaiec.videoapp.film.*
import kotlin.math.roundToLong

@Composable
internal fun TextDialog(title: String, hint: String?, start: String, max: Int, onClose: () -> Unit, onOk: (String) -> Unit) {
    var t by remember { mutableStateOf(TextFieldValue(start, TextRange(start.length))) }
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { focus.requestFocus() }
    AlertDialog(onClose, containerColor = Skin.Surface2, title = { Text(title) },
        text = { Column(verticalArrangement = Arrangement.spacedBy(8.dp)) { hint?.let { Text(it, color = Skin.Muted) }; OutlinedTextField(t, { if (it.text.length <= max) t = it }, Modifier.focusRequester(focus), maxLines = if (max > 1000) 9 else 4,
            keyboardOptions = if (max > 1000) KeyboardOptions(KeyboardCapitalization.None, autoCorrectEnabled = false) else KeyboardOptions.Default) } },
        confirmButton = { TextButton({ onOk(t.text.trim()); onClose() }) { Text(stringResource(R.string.ok)) } },
        dismissButton = { TextButton(onClose) { Text(stringResource(R.string.cancel)) } })
}

/** A time in seconds, typed in; comma and point both work. */
@Composable
internal fun TimeDialog(title: String, hint: String?, ms: Long, range: LongRange, onClose: () -> Unit, onOk: (Long) -> Unit) {
    val format = remember { java.text.DecimalFormat("0.##") }
    val start = format.format(ms / 1000.0)
    var t by remember { mutableStateOf(TextFieldValue(start, TextRange(0, start.length))) }
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { focus.requestFocus() }
    val value = t.text.replace(',', '.').toDoubleOrNull()?.let { (it * 1000).roundToLong() }?.takeIf { it in range }
    fun done() { value?.let { onOk(it); onClose() } }
    AlertDialog(onClose, containerColor = Skin.Surface2, title = { Text(title) },
        text = { Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            hint?.let { Text(it, color = Skin.Muted) }
            OutlinedTextField(t, { n -> if (n.text.length <= 7 && n.text.all { it.isDigit() || it in ",." }) t = n }, Modifier.focusRequester(focus), singleLine = true, isError = value == null,
                suffix = { Text(stringResource(R.string.seconds)) }, supportingText = { Text(stringResource(R.string.time_range, format.format(range.first / 1000.0), format.format(range.last / 1000.0))) },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal, imeAction = ImeAction.Done), keyboardActions = KeyboardActions(onDone = { done() }))
        } },
        confirmButton = { TextButton(::done, enabled = value != null) { Text(stringResource(R.string.ok)) } },
        dismissButton = { TextButton(onClose) { Text(stringResource(R.string.cancel)) } })
}

@Composable
internal fun ExportDialog(e: ExportState, film: Film, skipped: Int, onClose: () -> Unit) {
    val c = LocalContext.current
    val lost by produceState(0) { value = Pipeline.lost(c, film) }
    AlertDialog({ if (e !is ExportState.Running) onClose() }, containerColor = Skin.Surface2,
        title = { Text(stringResource(R.string.export)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                when (e) {
                    is ExportState.Running -> { Text(stringResource(R.string.exporting, e.percent)); LinearProgressIndicator({ e.percent / 100f }) }
                    is ExportState.Done -> Text(stringResource(R.string.exported))
                    is ExportState.Failed -> Text(stringResource(R.string.export_failed, e.why))
                }
                if (skipped > 0) Text(pluralStringResource(R.plurals.export_empty, skipped, skipped), color = Skin.Muted)
                if (lost > 0) Text(pluralStringResource(R.plurals.lost_n, lost, lost), color = Skin.Orange)
            }
        },
        confirmButton = {
            if (e is ExportState.Done) {
                val label = stringResource(R.string.share)
                TextButton({
                    c.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("video/mp4").putExtra(Intent.EXTRA_STREAM, e.uri).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION), label))
                }) { Text(label) }
            }
        },
        dismissButton = { TextButton(onClose) { Text(stringResource(if (e is ExportState.Running) R.string.cancel else R.string.close)) } })
}

@Composable
internal fun SheetRow(icon: ImageVector, label: String, onClick: () -> Unit) =
    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(Skin.Surface3).bouncyClick(onClick = onClick).padding(16.dp), Arrangement.spacedBy(14.dp), Alignment.CenterVertically) {
        Icon(icon, null, tint = Skin.Cyan); Text(label, style = MaterialTheme.typography.titleMedium)
    }
