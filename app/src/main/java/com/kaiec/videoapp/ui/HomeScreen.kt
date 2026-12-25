package com.kaiec.videoapp.ui

import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoFixHigh
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.Inventory2
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.QrCodeScanner
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material.icons.rounded.Videocam
import androidx.compose.material.icons.rounded.PhotoLibrary
import androidx.compose.material.icons.rounded.Animation
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.kaiec.videoapp.R
import com.kaiec.videoapp.film.*
import kotlinx.coroutines.launch

/** With which camera a new film begins. */
enum class StartWith { CLIPS, STOP_MOTION }

@Composable
fun HomeScreen(onOpen: (Film, camera: StartWith?) -> Unit, onAuto: (List<String>) -> Unit, onTemplate: (String) -> Unit, onAi: () -> Unit, onShare: (String) -> Unit, onReceive: () -> Unit, onBackup: () -> Unit, onAbout: () -> Unit) {
    val films by Films.all.collectAsStateWithLifecycle()
    val c = LocalContext.current
    val scope = rememberCoroutineScope()
    val mine by MyTemplates.all.collectAsStateWithLifecycle()
    var deleting by remember { mutableStateOf<Film?>(null) }
    var deletingTemplate by remember { mutableStateOf<Film?>(null) }
    var importing by remember { mutableStateOf(false) }
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.PickMultipleVisualMedia(30)) { uris ->
        if (uris.isNotEmpty()) scope.launch {
            importing = true
            val scenes = uris.mapNotNull { Pipeline.import(c, it) }; importing = false; val bad = uris.size - scenes.size
            if (bad > 0) Toast.makeText(c, c.resources.getQuantityString(R.plurals.unreadable, bad, bad), Toast.LENGTH_LONG).show()
            if (scenes.isNotEmpty()) onOpen(Film(scenes = scenes), null)
        }
    }
    val pickAuto = rememberLauncherForActivityResult(ActivityResultContracts.PickMultipleVisualMedia(MOST_MEDIA)) { uris -> if (uris.isNotEmpty()) onAuto(uris.map { it.toString() }) }
    LazyColumn(
        Modifier.fillMaxSize().blobBackground().statusBarsPadding(),
        contentPadding = PaddingValues(18.dp, 14.dp, 18.dp, 40.dp), verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(stringResource(R.string.app_name).uppercase(), Modifier.weight(1f), style = LocalTextStyle.current.copy(fontFamily = Display, fontSize = 38.sp, brush = Skin.brandWide))
                IconButton(onAbout) { Icon(Icons.Rounded.Info, stringResource(R.string.about), tint = Skin.Faint) }
            }
        }
        item {
            Row(Modifier.height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                StartCard(Icons.Rounded.PhotoLibrary, stringResource(R.string.from_clips), stringResource(R.string.from_clips_sub), Skin.brand, Modifier.weight(1f)) {
                    pick.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageAndVideo))
                }
                StartCard(Icons.Rounded.Animation, stringResource(R.string.stop_motion), stringResource(R.string.stop_motion_sub), Brush.linearGradient(listOf(Skin.Purple, Skin.Cyan)), Modifier.weight(1f)) {
                    onOpen(Film(), StartWith.STOP_MOTION)
                }
            }
        }
        item { StartRow(Icons.Rounded.AutoFixHigh, Skin.Yellow, stringResource(R.string.auto), stringResource(R.string.auto_sub)) { pickAuto.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageAndVideo)) } }
        item { StartRow(Icons.Rounded.Videocam, Skin.Lime, stringResource(R.string.cap), stringResource(R.string.cap_sub)) { onOpen(Film(), StartWith.CLIPS) } }
        item {
            Row(Modifier.padding(top = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(stringResource(R.string.templates), Modifier.weight(1f), style = MaterialTheme.typography.titleLarge)
                Tool(Icons.Rounded.QrCodeScanner, stringResource(R.string.receive), tint = Skin.Cyan, onClick = onReceive)
            }
            Text(stringResource(R.string.templates_sub), color = Skin.Muted, style = MaterialTheme.typography.bodySmall)
        }
        item {
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Column(Modifier.width(138.dp).clip(RoundedCornerShape(22.dp)).background(Skin.brand).bouncyClick(onClick = onAi).padding(14.dp)) {
                    Text("✨", fontSize = 34.sp)
                    Spacer(Modifier.height(8.dp))
                    Text(stringResource(R.string.ai_new), style = MaterialTheme.typography.titleMedium)
                    Text(stringResource(R.string.ai_new_sub), color = Color.White.copy(alpha = 0.9f), style = MaterialTheme.typography.bodySmall)
                }
                for (t in mine) Column(
                    Modifier.width(138.dp).clip(RoundedCornerShape(22.dp)).background(Skin.Surface3).bouncyClick { onTemplate(t.id) }.padding(14.dp),
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(t.emoji ?: "⭐", fontSize = 34.sp); Spacer(Modifier.weight(1f))
                        var menu by remember { mutableStateOf(false) }
                        Box {
                            IconButton({ menu = true }, Modifier.size(36.dp)) { Icon(Icons.Rounded.MoreVert, stringResource(R.string.template_more, t.name), tint = Skin.Muted) }
                            DropdownMenu(menu, { menu = false }, containerColor = Skin.Surface2) {
                                DropdownMenuItem({ Text(stringResource(R.string.share)) }, { menu = false; onShare(t.id) }, leadingIcon = { Icon(Icons.Rounded.Share, null) })
                                DropdownMenuItem({ Text(stringResource(R.string.delete)) }, { menu = false; deletingTemplate = t }, leadingIcon = { Icon(Icons.Rounded.Delete, null) })
                            }
                        }
                    }
                    Spacer(Modifier.height(8.dp))
                    Text(t.name, style = MaterialTheme.typography.titleMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    Text(pluralStringResource(R.plurals.scenes_count, t.scenes.size, t.scenes.size, t.aspect.label), color = Skin.Muted, style = MaterialTheme.typography.bodySmall)
                }
                for (t in TEMPLATES) Column(
                    Modifier.width(138.dp).clip(RoundedCornerShape(22.dp)).background(Skin.Surface2).bouncyClick { onTemplate(t.name) }.padding(14.dp),
                ) {
                    val f = remember(t) { t.film(c) }
                    Text(f.emoji ?: "", fontSize = 34.sp)
                    Spacer(Modifier.height(8.dp))
                    Text(f.name, style = MaterialTheme.typography.titleMedium)
                    Text(pluralStringResource(R.plurals.scenes_count, f.scenes.size, f.scenes.size, f.aspect.label), color = Skin.Muted, style = MaterialTheme.typography.bodySmall)
                }
            }
        }
        item {
            Row(Modifier.padding(top = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(stringResource(R.string.my_films), Modifier.weight(1f), style = MaterialTheme.typography.titleLarge)
                Tool(Icons.Rounded.Inventory2, stringResource(R.string.backup), tint = Skin.Cyan, onClick = onBackup)
            }
        }
        if (films.isEmpty()) item { Text(stringResource(R.string.no_films), color = Skin.Muted) }
        items(films, key = { it.id }) { f ->
            Row(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(22.dp)).background(Skin.Surface).bouncyClick { onOpen(f, null) }.padding(10.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                f.scenes.take(3).forEach { Thumb(it, f.aspect, Modifier.size(52.dp, 64.dp).clip(RoundedCornerShape(12.dp)), filmId = f.id) }
                Column(Modifier.weight(1f).padding(start = 4.dp)) {
                    Text(f.scenes.firstOrNull { it.text.isNotBlank() }?.line ?: stringResource(R.string.title_default), maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.titleMedium)
                    Text(pluralStringResource(R.plurals.scenes_count, f.scenes.size, f.scenes.size, clock(f.durationMs)), color = Skin.Muted, style = MaterialTheme.typography.bodySmall)
                }
                IconButton({ deleting = f }) { Icon(Icons.Rounded.Delete, stringResource(R.string.delete), tint = Skin.Faint) }
            }
        }
    }
    if (importing) Box(Modifier.fillMaxSize().background(Color(0xAA000000)).clickable(remember { MutableInteractionSource() }, null) {}, Alignment.Center) { CircularProgressIndicator(color = Skin.Cyan) }
    deleting?.let { f ->
        AlertDialog({ deleting = null }, containerColor = Skin.Surface2, title = { Text(stringResource(R.string.delete_film)) },
            confirmButton = { TextButton({ Films.delete(f.id); deleting = null }) { Text(stringResource(R.string.delete)) } },
            dismissButton = { TextButton({ deleting = null }) { Text(stringResource(R.string.cancel)) } })
    }
    deletingTemplate?.let { t ->
        AlertDialog({ deletingTemplate = null }, containerColor = Skin.Surface2, title = { Text(stringResource(R.string.delete_template, t.name)) },
            confirmButton = { TextButton({ MyTemplates.delete(t.id); deletingTemplate = null }) { Text(stringResource(R.string.delete)) } },
            dismissButton = { TextButton({ deletingTemplate = null }) { Text(stringResource(R.string.cancel)) } })
    }
}

@Composable
private fun StartRow(icon: ImageVector, tint: Color, title: String, sub: String, onClick: () -> Unit) =
    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(26.dp)).background(Skin.Surface3).bouncyClick(onClick = onClick).padding(horizontal = 16.dp, vertical = 13.dp), Arrangement.spacedBy(14.dp), Alignment.CenterVertically) {
        Icon(icon, null, Modifier.size(34.dp), tint = tint)
        Column { Text(title, style = MaterialTheme.typography.titleLarge); Text(sub, color = Skin.Muted, style = MaterialTheme.typography.bodySmall) }
    }

@Composable
private fun StartCard(icon: ImageVector, title: String, sub: String, brush: Brush, modifier: Modifier, onClick: () -> Unit) {
    Column(modifier.fillMaxHeight().heightIn(min = 150.dp).clip(RoundedCornerShape(26.dp)).background(brush).bouncyClick(onClick = onClick).padding(16.dp)) {
        Icon(icon, null, tint = Color.White, modifier = Modifier.size(34.dp))
        Spacer(Modifier.heightIn(min = 6.dp).weight(1f))
        Text(title, style = MaterialTheme.typography.titleLarge)
        Text(sub, style = MaterialTheme.typography.bodySmall, color = Color.White.copy(alpha = 0.9f))
    }
}
