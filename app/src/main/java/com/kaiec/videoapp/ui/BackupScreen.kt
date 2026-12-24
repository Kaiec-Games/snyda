package com.kaiec.videoapp.ui

import android.text.format.Formatter
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material.icons.rounded.Inventory2
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.kaiec.videoapp.R
import com.kaiec.videoapp.film.Backup
import com.kaiec.videoapp.film.Films
import com.kaiec.videoapp.film.Gallery
import com.kaiec.videoapp.film.MyTemplates

/** Everything into one file, at a place the user picks, and back. */
@Composable
fun BackupScreen(onClose: () -> Unit) {
    val c = LocalContext.current; val app = c.applicationContext
    val films by Films.all.collectAsStateWithLifecycle(); val mine by MyTemplates.all.collectAsStateWithLifecycle()
    val state by Backup.state.collectAsStateWithLifecycle()
    val filled = films.count { it.scenes.isNotEmpty() }
    val size by produceState<Long?>(null, films, mine) { value = Backup.size(app) }
    val save = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/zip")) { u -> if (u != null) Backup.save(app, u) }
    // file managers don't agree on the type of a zip
    val load = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { u -> if (u != null) Backup.load(app, u) }
    val running = state as? Backup.State.Running
    fun leave() { if (running == null) { Backup.seen(); onClose() } }
    BackHandler { leave() }
    val view = LocalView.current
    DisposableEffect(running != null) { view.keepScreenOn = running != null; onDispose { view.keepScreenOn = false } }
    Column(Modifier.fillMaxSize().blobBackground().statusBarsPadding().navigationBarsPadding()) {
        TopRow(stringResource(R.string.backup), { leave() })
        Column(Modifier.verticalScroll(rememberScrollState()).padding(18.dp), Arrangement.spacedBy(12.dp)) {
            Text(stringResource(R.string.backup_text), color = Skin.Muted)
            val some = filled + mine.size > 0
            if (some) Text(listOfNotNull(pluralStringResource(R.plurals.films_n, filled, filled), if (mine.isEmpty()) null else pluralStringResource(R.plurals.templates_n, mine.size, mine.size), size?.let { stringResource(R.string.backup_size, Formatter.formatShortFileSize(c, it)) }).joinToString(" · "), color = Skin.Lime, style = MaterialTheme.typography.titleSmall)
            if (running != null) {
                Text(stringResource(if (running.saving) R.string.backup_saving else R.string.backup_loading, running.percent), style = MaterialTheme.typography.titleMedium)
                LinearProgressIndicator({ running.percent / 100f }, Modifier.fillMaxWidth(), color = Skin.Cyan, trackColor = Skin.Surface3)
                TextButton(Backup::cancel) { Text(stringResource(R.string.cancel)) }
            } else {
                if (some) {
                    SheetRow(Icons.Rounded.Inventory2, stringResource(R.string.backup_save)) { Backup.seen(); save.launch(Gallery.name("zip")) }
                    Text(stringResource(R.string.backup_private), color = Skin.Muted, style = MaterialTheme.typography.bodySmall)
                }
                SheetRow(Icons.Rounded.FolderOpen, stringResource(R.string.backup_load)) { Backup.seen(); load.launch(arrayOf("*/*")) }
            }
            @Composable fun Good(text: String) = Text(text, color = Skin.Lime, style = MaterialTheme.typography.titleMedium)
            @Composable fun Bad(text: String) = Text(text, color = Skin.Orange)
            when (val s = state) {
                is Backup.State.Saved -> { Good(stringResource(R.string.backup_saved)); if (s.missing > 0) Bad(pluralStringResource(R.plurals.backup_missing, s.missing, s.missing)) }
                is Backup.State.Loaded -> {
                    Good(if (s.added > 0) pluralStringResource(R.plurals.backup_added, s.added, s.added) else stringResource(R.string.backup_added_none))
                    if (s.known > 0) Text(pluralStringResource(R.plurals.backup_known, s.known, s.known), color = Skin.Muted)
                    if (s.lost > 0) Bad(pluralStringResource(R.plurals.backup_lost, s.lost, s.lost))
                }
                is Backup.State.Failed -> Bad(s.why?.let { stringResource(R.string.backup_failed, it) } ?: stringResource(R.string.backup_none))
                else -> {}
            }
        }
    }
}
