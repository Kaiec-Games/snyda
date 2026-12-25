@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)

package com.kaiec.videoapp.ui

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.activity.compose.BackHandler
import androidx.activity.compose.LocalActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.Preview
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.core.resolutionselector.ResolutionStrategy
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.lifecycle.awaitInstance
import androidx.camera.view.PreviewView
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.core.content.ContextCompat
import androidx.core.content.edit
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.google.zxing.PlanarYUVLuminanceSource
import com.kaiec.videoapp.R
import com.kaiec.videoapp.film.*
import java.io.File
import java.util.concurrent.Executors
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Plays a template with placeholders where the clips will be. */
@Composable
internal fun DemoPlayer(pv: FilmPlayer, demo: Film, busy: Boolean, modifier: Modifier) = Column(modifier) {
    Box(Modifier.fillMaxWidth().weight(1f).padding(horizontal = 18.dp, vertical = 4.dp), Alignment.Center) {
        Box(Modifier.aspectRatio(demo.aspect.ratio, matchHeightConstraintsFirst = demo.aspect != Aspect.WIDE).background(Color.Black), Alignment.Center) {
            Screen(pv, demo, SMALL, Modifier.fillMaxSize())
            LayerStage(demo, demo.sceneAt(pv.pos), null, true, Modifier.fillMaxSize(), {}, {}, {}, {}, {}, onTap = { pv.toggle(demo) }, ms = pv.pos.takeIf { pv.playing }, complete = pv.complete)
            if (pv.loading || busy) CircularProgressIndicator(color = Skin.Cyan)
            else if (!pv.playing) Icon(Icons.Rounded.PlayArrow, stringResource(R.string.play), Modifier.size(64.dp).background(Color(0x88000000), CircleShape).padding(8.dp))
            pv.error?.let { Text(stringResource(R.string.preview_failed, it), color = Skin.Orange, modifier = Modifier.align(Alignment.BottomCenter).background(Color(0xCC000000)).padding(8.dp)) }
        }
    }
    Row(Modifier.fillMaxWidth().padding(horizontal = 18.dp), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
        Text(clock(pv.pos.coerceAtMost(demo.durationMs)), color = Skin.Muted, style = MaterialTheme.typography.labelMedium)
        SeekBar(pv, demo, Modifier.weight(1f))
        Text(clock(demo.durationMs), color = Skin.Muted, style = MaterialTheme.typography.labelMedium)
    }
}

@Composable
internal fun TopRow(title: String, onClose: () -> Unit, end: @Composable () -> Unit = {}) =
    Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        IconButton(onClose) { Icon(Icons.Rounded.Close, stringResource(R.string.close)) }
        Text(title, Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.titleMedium)
        end()
    }

/** Shows what goes along before a template leaves the phone. */
@Suppress("DEPRECATION") // the new clipboard is not better for plain text
@Composable
fun ShareScreen(template: Film, onClose: () -> Unit) {
    val c = LocalContext.current; val clip = androidx.compose.ui.platform.LocalClipboardManager.current
    val prefs = remember { c.getSharedPreferences("settings", Context.MODE_PRIVATE) }
    var author by rememberSaveable { mutableStateOf(template.author ?: prefs.getString("author", null) ?: "") }
    var text by remember { mutableStateOf<String?>(null) }
    var code by remember { mutableStateOf<String?>(null) }
    var showing by rememberSaveable { mutableStateOf(false) }
    var copied by remember { mutableStateOf(false) }
    val t = template.copy(author = author.trim().ifEmpty { null })
    LaunchedEffect(t) { text = null; copied = false; delay(250); val s = Share.text(c, t); code = withContext(Dispatchers.Default) { Share.code(s) }; text = s }
    val stickers by produceState(emptyList<Bitmap>(), template.id) {
        value = withContext(Dispatchers.IO) { template.scenes.flatMap { it.layers }.filter { it.shape == null }.mapNotNull { it.image }.distinct().mapNotNull { BitmapFactory.decodeFile(File(MyTemplates.stickersDir(template.id), it).path, BitmapFactory.Options().apply { inSampleSize = 4 }) } }
    }
    fun keep() { if (t.author != template.author) MyTemplates.save(t) }
    BackHandler(onBack = onClose)

    Column(Modifier.fillMaxSize().blobBackground().statusBarsPadding().navigationBarsPadding().imePadding()) {
        TopRow(stringResource(R.string.share_template), onClose)
        Column(Modifier.verticalScroll(rememberScrollState()).padding(horizontal = 18.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            Text("${template.emoji ?: "⭐"} ${template.name}", style = MaterialTheme.typography.titleLarge)
            OutlinedTextField(author, { if (it.length <= 60) { author = it; if (template.author == null) prefs.edit { putString("author", it.trim().ifEmpty { null }) } } }, Modifier.fillMaxWidth(), label = { Text(stringResource(R.string.share_author)) }, singleLine = true, shape = RoundedCornerShape(16.dp))
            Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(22.dp)).background(Skin.Surface).padding(16.dp), Arrangement.spacedBy(8.dp)) {
                Text(stringResource(R.string.share_goes), style = MaterialTheme.typography.titleMedium)
                val words = remember(template) { template.phrases() + template.fields.map { "${it.ask} ${it.example}" } }
                Text(stringResource(R.string.share_goes_text), color = Skin.Muted, style = MaterialTheme.typography.bodySmall)
                if (words.isNotEmpty()) Text(words.joinToString("  ·  ") { it.replace('\n', ' ') }, style = MaterialTheme.typography.bodySmall)
                if (stickers.isNotEmpty()) @OptIn(ExperimentalLayoutApi::class) FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    for (b in stickers) Image(b.asImageBitmap(), null, Modifier.size(48.dp))
                }
                Row(Modifier.padding(top = 4.dp), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
                    Icon(Icons.Rounded.Lock, null, Modifier.size(18.dp), tint = Skin.Lime)
                    Text(stringResource(R.string.share_stays), color = Skin.Lime, style = MaterialTheme.typography.bodySmall)
                }
            }
            val s = text
            SheetRow(Icons.Rounded.Share, stringResource(R.string.share_file)) { if (s != null) { keep(); Share.send(c, t, s, c.getString(R.string.share_template)) } }
            if (s == null || code != null) SheetRow(Icons.Rounded.QrCode2, stringResource(R.string.share_code)) { if (code != null) { keep(); showing = true } }
            else Text(stringResource(R.string.share_no_code), color = Skin.Muted, style = MaterialTheme.typography.bodySmall)
            // for going on with an AI; pictures would be endless rows of characters there
            if (stickers.isEmpty()) SheetRow(if (copied) Icons.Rounded.Check else Icons.Rounded.ContentCopy, stringResource(R.string.share_copy)) { if (s != null) { clip.setText(AnnotatedString(s)); copied = true } }
        }
    }
    val q = code
    if (showing && q != null) CodeDialog(t, q) { showing = false }
}

@Composable
private fun CodeDialog(t: Film, code: String, onClose: () -> Unit) = Dialog(onClose, DialogProperties(usePlatformDefaultWidth = false)) {
    val image = remember(code) { Share.matrix(code).let { m -> Bitmap.createBitmap(IntArray(m.width * m.height) { if (m[it % m.width, it / m.width]) Color.Black.value.shr(32).toInt() else -1 }, m.width, m.height, Bitmap.Config.ARGB_8888).asImageBitmap() } }
    // a bright screen is easier to scan
    val view = androidx.compose.ui.platform.LocalView.current
    DisposableEffect(Unit) { (view.parent as? androidx.compose.ui.window.DialogWindowProvider)?.window?.let { w -> w.attributes = w.attributes.apply { screenBrightness = 1f } }; onDispose {} }
    Column(Modifier.fillMaxWidth().padding(10.dp).clip(RoundedCornerShape(26.dp)).background(Color.White).bouncyClick(onClick = onClose).padding(vertical = 14.dp), Arrangement.spacedBy(6.dp), Alignment.CenterHorizontally) {
        Text("${t.emoji ?: "⭐"} ${t.name}", color = Color.Black, style = MaterialTheme.typography.titleMedium)
        Image(image, stringResource(R.string.share_code), Modifier.fillMaxWidth().aspectRatio(1f), filterQuality = FilterQuality.None)
        Text(stringResource(R.string.share_code_text), Modifier.padding(horizontal = 24.dp), color = Color.DarkGray, textAlign = TextAlign.Center, style = MaterialTheme.typography.bodySmall)
    }
}

/** Takes in a template: from the screen of another phone, or from a file. */
@Composable
fun ScanScreen(onClose: () -> Unit, onText: (String?) -> Unit) {
    val c = LocalContext.current; val scope = rememberCoroutineScope()
    var granted by remember { mutableStateOf(ContextCompat.checkSelfPermission(c, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) }
    var error by remember { mutableStateOf<String?>(null) }
    var other by remember { mutableStateOf(false) }
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted = it }
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { u -> if (u != null) scope.launch { onText(Share.open(c, u)) } }
    BackHandler(onBack = onClose)
    Column(Modifier.fillMaxSize().blobBackground().statusBarsPadding().navigationBarsPadding(), horizontalAlignment = Alignment.CenterHorizontally) {
        TopRow(stringResource(R.string.receive_title), onClose)
        Box(Modifier.padding(18.dp).fillMaxWidth().aspectRatio(0.8f).clip(RoundedCornerShape(26.dp)).background(Skin.Surface), Alignment.Center) {
            if (granted) {
                CodeCamera({ error = it }) { s -> val t = Share.decode(s); if (t != null) onText(t) else other = true }
                Box(Modifier.fillMaxWidth(0.86f).aspectRatio(1f).border(3.dp, Skin.brand, RoundedCornerShape(26.dp)))
            } else GradientButton(stringResource(R.string.allow), { ask.launch(Manifest.permission.CAMERA) }, icon = Icons.Rounded.QrCodeScanner)
            error?.let { Text(stringResource(R.string.camera_failed, it), color = Skin.Orange, modifier = Modifier.background(Color(0xCC000000)).padding(8.dp)) }
        }
        Text(stringResource(if (other) R.string.receive_other else R.string.receive_text), Modifier.padding(horizontal = 24.dp), color = if (other) Skin.Orange else Skin.Muted, textAlign = TextAlign.Center)
        Spacer(Modifier.weight(1f))
        Box(Modifier.padding(18.dp)) { SheetRow(Icons.Rounded.FolderOpen, stringResource(R.string.receive_file)) { pick.launch(arrayOf("*/*")) } }
    }
}

@Composable
private fun CodeCamera(onError: (String) -> Unit, onCode: (String) -> Unit) {
    val c = LocalContext.current; val owner = LocalLifecycleOwner.current
    val view = remember { PreviewView(c).apply { implementationMode = PreviewView.ImplementationMode.COMPATIBLE } }
    val found by rememberUpdatedState(onCode)
    DisposableEffect(Unit) {
        val worker = Executors.newSingleThreadExecutor()
        var last: String? = null; var over = false
        val eyes = ImageAnalysis.Builder().setResolutionSelector(ResolutionSelector.Builder().setResolutionStrategy(ResolutionStrategy(android.util.Size(1920, 1080), ResolutionStrategy.FALLBACK_RULE_CLOSEST_LOWER_THEN_HIGHER)).build()).build()
        eyes.setAnalyzer(worker) { image ->
            image.use {
                val p = it.planes[0]; val b = ByteArray(p.buffer.remaining()); p.buffer.get(b)
                val rows = minOf(it.height, (b.size + p.rowStride - it.width) / p.rowStride)
                val s = Share.scan(PlanarYUVLuminanceSource(b, p.rowStride, rows, 0, 0, it.width, rows, false))
                if (s != null && s != last) { last = s; view.post { if (!over) found(s) } }
            }
        }
        val job = kotlinx.coroutines.MainScope().launch {
            try {
                val provider = ProcessCameraProvider.awaitInstance(c)
                val preview = Preview.Builder().build().apply { surfaceProvider = view.surfaceProvider }
                val back = provider.hasCamera(CameraSelector.DEFAULT_BACK_CAMERA)
                provider.unbindAll()
                provider.bindToLifecycle(owner, if (back) CameraSelector.DEFAULT_BACK_CAMERA else CameraSelector.DEFAULT_FRONT_CAMERA, preview, eyes)
            } catch (e: CancellationException) { throw e } catch (e: Exception) { onError(e.message ?: e.javaClass.simpleName) }
        }
        onDispose { over = true; job.cancel(); eyes.clearAnalyzer(); ProcessCameraProvider.getInstance(c).let { f -> f.addListener({ f.get().unbindAll() }, ContextCompat.getMainExecutor(c)) }; worker.shutdown() }
    }
    AndroidView({ view }, Modifier.fillMaxSize())
}

/** A template from somebody else: look at it first, then keep it or not. [text] is null when a file could not be read. */
@Composable
fun ReceiveScreen(text: String?, onClose: () -> Unit, onKept: (Film) -> Unit) {
    val c = LocalContext.current; val scope = rememberCoroutineScope()
    var result by remember { mutableStateOf<Script.Result?>(null) }
    var film by remember { mutableStateOf<Film?>(null) }
    LaunchedEffect(text) {
        val r = withContext(Dispatchers.Default) { if (text == null) Script.Result(null, emptyList()) else Script.read(text, Script.MAX_FILE) }
        film = r.film?.let { Share.unpack(it, r.pictures) }; result = r
    }
    val f = film
    fun leave() { if (f != null) Films.delete(f.id); onClose() }
    BackHandler { leave() }
    Column(Modifier.fillMaxSize().blobBackground().statusBarsPadding().navigationBarsPadding(), horizontalAlignment = Alignment.CenterHorizontally) {
        TopRow(stringResource(R.string.receive_new), { leave() })
        val r = result
        if (r == null) Box(Modifier.fillMaxSize(), Alignment.Center) { CircularProgressIndicator(color = Skin.Cyan) }
        else if (f == null) Column(Modifier.fillMaxSize().padding(30.dp), Arrangement.spacedBy(12.dp, Alignment.CenterVertically), Alignment.CenterHorizontally) {
            Text(stringResource(R.string.ai_unreadable), style = MaterialTheme.typography.titleLarge)
            Text(stringResource(R.string.receive_bad), color = Skin.Muted, textAlign = TextAlign.Center)
            GradientButton(stringResource(R.string.close), { leave() })
        } else {
            val demo = remember(f) { f.write(emptyMap(), emptyMap()).copy(demo = true) }
            val pv = rememberPreview(demo, SMALL, false)
            var saving by remember { mutableStateOf(false) }
            DemoPlayer(pv, demo, false, Modifier.fillMaxWidth().weight(1f))
            Column(Modifier.fillMaxWidth().padding(18.dp), Arrangement.spacedBy(6.dp), Alignment.CenterHorizontally) {
                Text("${f.emoji ?: "⭐"} ${f.name}", style = MaterialTheme.typography.titleLarge, textAlign = TextAlign.Center)
                f.author?.let { Text(stringResource(R.string.receive_from, it), color = Skin.Lime) }
                Text(pluralStringResource(R.plurals.scenes_count, f.scenes.size, f.scenes.size, clock(f.scenes.filter { !it.over }.sumOf { it.durationMs })) + (f.license?.let { " · " + stringResource(R.string.receive_license, it) } ?: ""), color = Skin.Muted, style = MaterialTheme.typography.bodySmall)
                if (r.notes.isNotEmpty()) Text(pluralStringResource(R.plurals.receive_notes, r.notes.size, r.notes.size), color = Skin.Orange, textAlign = TextAlign.Center, style = MaterialTheme.typography.bodySmall)
                Spacer(Modifier.height(4.dp))
                GradientButton(stringResource(R.string.receive_keep), {
                    saving = true; pv.player.pause()
                    scope.launch { withContext(Dispatchers.IO) { MyTemplates.takeStickers(Films, f.id, f) }; MyTemplates.save(f); Films.delete(f.id); onKept(f) }
                }, enabled = !saving, icon = Icons.Rounded.Check)
            }
        }
    }
}
