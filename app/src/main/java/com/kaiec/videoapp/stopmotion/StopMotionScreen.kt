@file:androidx.annotation.OptIn(androidx.camera.camera2.interop.ExperimentalCamera2Interop::class, androidx.media3.common.util.UnstableApi::class)

package com.kaiec.videoapp.stopmotion

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.hardware.camera2.CaptureRequest
import android.util.Rational
import android.view.Surface
import androidx.activity.compose.BackHandler
import androidx.activity.compose.LocalActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.camera2.interop.Camera2CameraControl
import androidx.camera.camera2.interop.CaptureRequestOptions
import androidx.camera.core.*
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.lifecycle.awaitInstance
import androidx.camera.view.PreviewView
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.core.net.toUri
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.kaiec.videoapp.MainActivity
import com.kaiec.videoapp.R
import com.kaiec.videoapp.film.*
import com.kaiec.videoapp.ui.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

private val RATES = listOf(6, 8, 12, 15)
private val HOLDS = listOf(500L, 1000L, 2000L)

private fun load(f: File, side: Int, small: Boolean = false): ImageBitmap? {
    val o = BitmapFactory.Options().apply { inJustDecodeBounds = true; if (small) inPreferredConfig = Bitmap.Config.RGB_565 }
    BitmapFactory.decodeFile(f.path, o)
    o.inSampleSize = (minOf(o.outWidth, o.outHeight) / side).coerceAtLeast(1); o.inJustDecodeBounds = false
    return BitmapFactory.decodeFile(f.path, o)?.asImageBitmap()
}

@Composable
private fun frameImage(f: File?, side: Int): ImageBitmap? =
    produceState<ImageBitmap?>(null, f) { value = f?.let { withContext(Dispatchers.IO) { load(it, side) } } }.value

/**
 * Frame by frame camera. The previous frame shows through, and focus, exposure and white balance
 * are locked after the first frame so the film doesn't flicker.
 */
@Composable
fun StopMotionScreen(film: Film, scene: Scene?, onClose: () -> Unit, onDone: (Scene) -> Unit) {
    val c = LocalContext.current
    val scope = rememberCoroutineScope()
    val dir = remember { Films.framesDir(film.id) }
    // what was cut off stays out, or the cut would be undone
    val before = remember { scene?.usedFrames.orEmpty() }
    var frames by rememberSaveable { mutableStateOf(ArrayList(before)) }
    // a new one starts with the speed chosen last
    val lastFps = remember { c.kept("stop_fps", 8) }
    var fps by rememberSaveable { mutableIntStateOf(scene?.fps ?: lastFps.value) }
    var onion by remember { c.kept("stop_onion", true) }
    var grid by remember { c.kept("stop_grid", false) }
    val changed = frames != before || fps != (scene?.fps ?: fps)
    var timing by remember { mutableStateOf(false) }
    var marked by remember { mutableStateOf<Int?>(null) }
    var playing by remember { mutableStateOf(false) }
    var playIdx by remember { mutableIntStateOf(0) }
    var busy by remember { mutableStateOf(false) }
    var rendering by remember { mutableStateOf<Int?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var granted by remember { mutableStateOf(ContextCompat.checkSelfPermission(c, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) }
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted = it }
    LaunchedEffect(Unit) { if (!granted) ask.launch(Manifest.permission.CAMERA) }
    val cam = remember { FrameCamera() }
    var leaving by remember { mutableStateOf(false) }
    fun leave() { if (rendering == null) { if (!changed) onClose() else leaving = true } }
    BackHandler { leave() }

    fun shoot() {
        if (busy || playing || !granted || rendering != null) return
        busy = true
        scope.launch {
            try {
                val name = "${newId()}.jpg"
                cam.take(c, File(dir, name), film.aspect)
                val at = marked?.let { it + 1 } ?: frames.size
                frames = ArrayList(frames).apply { add(at, Frame(name)) }
                if (marked != null) marked = at
                error = null
                if (frames.size == 1) cam.lock()
            } catch (e: CancellationException) { throw e } catch (e: Exception) { error = e.message } finally { busy = false }
        }
    }
    val activity = LocalActivity.current as? MainActivity
    val shootNow by rememberUpdatedState(::shoot)
    DisposableEffect(Unit) { activity?.onShutter = { shootNow() }; onDispose { activity?.onShutter = null } }

    // Film frames are decoded once per playback and then only swapped
    var reel by remember { mutableStateOf<List<Pair<ImageBitmap, Long>>>(emptyList()) }
    LaunchedEffect(playing) {
        if (!playing) { reel = emptyList(); return@LaunchedEffect }
        reel = withContext(Dispatchers.IO) { frames.mapNotNull { f -> load(File(dir, f.file), if (frames.size > 150) 180 else 360, small = true)?.let { it to f.lasts(fps) } } }
        playIdx = 0
        while (reel.isNotEmpty()) { delay(reel[playIdx].second); playIdx = (playIdx + 1) % reel.size }
    }

    fun finish() {
        if (frames.isEmpty() || !changed) { onClose(); return }
        rendering = 0; playing = false
        scope.launch {
            try {
                val out = File(Films.dir(film.id), "stop-${newId()}.mp4")
                Pipeline.renderFrames(c, dir, frames, fps, out) { rendering = it }
                val ms = checkNotNull(Pipeline.durationOf(c, out.toUri()))
                try { Gallery.save(c, out, Gallery.CAMERA) } catch (e: CancellationException) { throw e } catch (e: Exception) {
                    android.util.Log.e("VideoApp", "gallery", e); android.widget.Toast.makeText(c, R.string.gallery_failed, android.widget.Toast.LENGTH_LONG).show()
                }
                onDone((scene ?: Scene(kind = Kind.STOPMOTION)).copy(kind = Kind.STOPMOTION, uri = out.toUri().toString(), sourceMs = ms, startMs = 0, endMs = ms, frames = frames, fps = fps))
            } catch (e: CancellationException) { throw e } catch (e: Exception) { android.util.Log.e("VideoApp", "frames", e); error = e.message; rendering = null }
        }
    }

    if (leaving) AlertDialog({ leaving = false }, containerColor = Skin.Surface2, title = { Text(stringResource(R.string.frames_keep)) }, text = { Text(stringResource(R.string.frames_keep_text)) },
        confirmButton = { TextButton({ leaving = false; finish() }) { Text(stringResource(R.string.frames_use)) } },
        dismissButton = { TextButton({ leaving = false; onClose() }) { Text(stringResource(R.string.frames_drop)) } })
    Column(Modifier.fillMaxSize().blobBackground().statusBarsPadding().navigationBarsPadding()) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(::leave) { Icon(Icons.Rounded.Close, stringResource(R.string.close)) }
            Text(pluralStringResource(R.plurals.frames_n, frames.size, frames.size, clock(frames.lasts(fps))), Modifier.weight(1f), color = Skin.Lime, style = MaterialTheme.typography.titleSmall)
            GradientButton(stringResource(R.string.done), ::finish, enabled = frames.isNotEmpty() && rendering == null, icon = Icons.Rounded.Check, height = 42.dp)
        }
        (scene?.ask ?: scene?.hint?.let { stringResource(it.res) })?.let { Text(it, Modifier.padding(horizontal = 20.dp), color = Skin.Muted) }
        Box(Modifier.fillMaxWidth().weight(1f).padding(horizontal = 18.dp, vertical = 6.dp), Alignment.Center) {
            Box(Modifier.aspectRatio(film.aspect.ratio, matchHeightConstraintsFirst = film.aspect != Aspect.WIDE).clip(RoundedCornerShape(20.dp)).background(Color.Black), Alignment.Center) {
                if (granted) CameraView(cam, film.aspect) { error = it }
                else Column(Modifier.padding(20.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text(stringResource(R.string.camera_needed)); GradientButton(stringResource(R.string.allow), { ask.launch(Manifest.permission.CAMERA) })
                }
                val ghost = frameImage((marked ?: frames.lastIndex).takeIf { it in frames.indices }?.let { File(dir, frames[it].file) }, 540)
                if (playing) reel.getOrNull(playIdx)?.let { Image(it.first, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop) }
                else if (onion && ghost != null) Image(ghost, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop, alpha = 0.45f)
                if (grid) Canvas(Modifier.fillMaxSize()) {
                    for (i in 1..2) {
                        drawLine(Color.White.copy(alpha = 0.5f), Offset(size.width * i / 3, 0f), Offset(size.width * i / 3, size.height), 2f)
                        drawLine(Color.White.copy(alpha = 0.5f), Offset(0f, size.height * i / 3), Offset(size.width, size.height * i / 3), 2f)
                    }
                }
                rendering?.let { Column(Modifier.fillMaxSize().background(Color(0xAA000000)), Arrangement.Center, Alignment.CenterHorizontally) { CircularProgressIndicator(color = Skin.Cyan); Text("${stringResource(R.string.rendering)} $it %") } }
                error?.let { Text(stringResource(R.string.camera_failed, it), color = Skin.Orange, modifier = Modifier.align(Alignment.TopCenter).background(Color(0xCC000000)).padding(8.dp)) }
            }
        }
        // ---- strip: tap a frame to insert after it, duplicate or delete it
        val list = rememberLazyListState()
        LaunchedEffect(frames.size) { if (marked == null && frames.isNotEmpty()) list.animateScrollToItem(frames.lastIndex) }
        LazyRow(Modifier.fillMaxWidth().height(58.dp), list, PaddingValues(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            itemsIndexed(frames) { i, f ->
                val img = frameImage(File(dir, f.file), 120)
                val name = stringResource(R.string.frame_n, i + 1)
                Box(Modifier.semantics { contentDescription = name; selected = marked == i }.size(50.dp, 56.dp).clip(RoundedCornerShape(10.dp)).background(Skin.Surface3).border(2.dp, if (marked == i) Skin.Lime else Color.Transparent, RoundedCornerShape(10.dp)).bouncyClick { playing = false; marked = if (marked == i) null else i }) {
                    if (img != null) Image(img, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
                    f.ms?.let { Text(exact(it), Modifier.align(Alignment.BottomCenter).padding(bottom = 4.dp).background(Color(0xCC0E0A1F), RoundedCornerShape(50)).padding(horizontal = 5.dp), Color.White, fontSize = 10.sp, lineHeight = 13.sp, textAlign = TextAlign.Center, maxLines = 1) }
                }
            }
        }
        // ---- time: for the marked frame, or for all that have none of their own
        val one = marked?.let { frames.getOrNull(it) }
        fun hold(ms: Long?) { marked?.let { m -> frames = ArrayList(frames).apply { this[m] = this[m].copy(ms = ms) } } }
        Row(Modifier.fillMaxWidth().padding(vertical = 8.dp).horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp), Arrangement.spacedBy(6.dp), Alignment.CenterVertically) {
            Text(stringResource(if (one == null) R.string.fps else R.string.this_frame), color = Skin.Muted, style = MaterialTheme.typography.bodySmall)
            @Composable fun Pick(on: Boolean, text: String, onClick: () -> Unit) = Pill(on, onClick, filled = true, contentPadding = PaddingValues(horizontal = 12.dp, vertical = 7.dp)) { Text(text, style = MaterialTheme.typography.labelMedium) }
            if (one == null) for (n in (RATES + fps).distinct().sorted()) Pick(fps == n, "$n") { fps = n; lastFps.value = n }
            else {
                Pick(one.ms == null, stringResource(R.string.like_all)) { hold(null) }
                for (ms in (HOLDS + listOfNotNull(one.ms)).distinct().sorted()) Pick(one.ms == ms, exact(ms)) { hold(ms) }
                Pick(false, stringResource(R.string.other_time)) { timing = true }
            }
        }
        if (timing && one != null) TimeDialog(stringResource(R.string.this_frame), null, one.lasts(fps), 50L..60_000L, { timing = false }) { hold(it) }
        Row(Modifier.fillMaxWidth().padding(horizontal = 14.dp), Arrangement.SpaceBetween, Alignment.CenterVertically) {
            IconButton({ onion = !onion }) { Icon(Icons.Rounded.Layers, stringResource(R.string.onion), tint = if (onion) Skin.Cyan else Skin.Faint) }
            IconButton({ grid = !grid }) { Icon(Icons.Rounded.GridOn, stringResource(R.string.grid), tint = if (grid) Skin.Cyan else Skin.Faint) }
            val label = stringResource(R.string.shutter)
            Box(Modifier.size(76.dp).border(4.dp, Color.White, CircleShape).padding(8.dp).clip(CircleShape).background(Skin.brandWide).bouncyClick(!busy && !playing) { shoot() }, Alignment.Center) { Icon(Icons.Rounded.PhotoCamera, label) }
            IconButton({ playing = !playing; marked = null }, enabled = frames.size > 1) { Icon(if (playing) Icons.Rounded.Stop else Icons.Rounded.PlayArrow, stringResource(R.string.play), Modifier.size(32.dp)) }
            Row {
                val m = marked
                if (m != null) IconButton({ frames = ArrayList(frames).apply { add(m, this[m]) } }) { Icon(Icons.Rounded.ContentCopy, stringResource(R.string.duplicate)) }
                IconButton({ frames = ArrayList(frames).apply { removeAt(m ?: lastIndex) }; marked = null; playing = false }, enabled = frames.isNotEmpty()) { Icon(Icons.Rounded.Delete, stringResource(R.string.delete), tint = Color(0xFFFF5C7A)) }
            }
        }
        Text(stringResource(R.string.shutter_hint), Modifier.align(Alignment.CenterHorizontally).padding(6.dp), color = Skin.Faint, style = MaterialTheme.typography.bodySmall)
    }
}

private class FrameCamera {
    val capture = ImageCapture.Builder().setTargetRotation(Surface.ROTATION_0).setCaptureMode(ImageCapture.CAPTURE_MODE_MINIMIZE_LATENCY).build()
    var camera: Camera? = null

    fun lock() {
        val cam = camera ?: return
        val centre = SurfaceOrientedMeteringPointFactory(1f, 1f).createPoint(0.5f, 0.5f)
        val focus = cam.cameraControl.startFocusAndMetering(FocusMeteringAction.Builder(centre, FocusMeteringAction.FLAG_AF).disableAutoCancel().build())
        focus.addListener({
            Camera2CameraControl.from(cam.cameraControl).setCaptureRequestOptions(
                CaptureRequestOptions.Builder().setCaptureRequestOption(CaptureRequest.CONTROL_AE_LOCK, true).setCaptureRequestOption(CaptureRequest.CONTROL_AWB_LOCK, true).build()
            )
        }, Runnable::run)
    }

    suspend fun take(c: Context, out: File, aspect: Aspect) {
        val image = suspendCancellableCoroutine { k ->
            capture.takePicture(ContextCompat.getMainExecutor(c), object : ImageCapture.OnImageCapturedCallback() {
                override fun onCaptureSuccess(image: ImageProxy) = k.resume(image)
                override fun onError(e: ImageCaptureException) = k.resumeWithException(e)
            })
        }
        withContext(Dispatchers.Default) {
            image.use {
                val r = it.cropRect
                val turned = it.imageInfo.rotationDegrees % 180 != 0
                val scale = minOf(aspect.w, aspect.h).toFloat() / minOf(r.width(), r.height())
                val m = Matrix().apply { postScale(scale, scale); postRotate(it.imageInfo.rotationDegrees.toFloat()) }
                val b = Bitmap.createBitmap(it.toBitmap(), r.left, r.top, r.width(), r.height(), m, true)
                // exact target size, whatever the sensor delivered (also keeps encoder sizes even)
                val w = if (turned) r.height() else r.width()
                val final = if (b.width == aspect.w && b.height == aspect.h || w == 0) b else Bitmap.createScaledBitmap(b, aspect.w, aspect.h, true)
                out.outputStream().use { o -> final.compress(Bitmap.CompressFormat.JPEG, 92, o) }
            }
        }
    }
}

@Composable
private fun CameraView(cam: FrameCamera, aspect: Aspect, onError: (String) -> Unit) {
    val c = LocalContext.current
    val owner = LocalLifecycleOwner.current
    val view = remember { PreviewView(c).apply { implementationMode = PreviewView.ImplementationMode.COMPATIBLE } }
    LaunchedEffect(aspect) {
        try {
            val provider = ProcessCameraProvider.awaitInstance(c)
            val preview = Preview.Builder().build().apply { surfaceProvider = view.surfaceProvider }
            val group = UseCaseGroup.Builder().addUseCase(preview).addUseCase(cam.capture)
                .setViewPort(ViewPort.Builder(Rational(aspect.w, aspect.h), Surface.ROTATION_0).build()).build()
            val back = provider.hasCamera(CameraSelector.DEFAULT_BACK_CAMERA)
            provider.unbindAll()
            cam.camera = provider.bindToLifecycle(owner, if (back) CameraSelector.DEFAULT_BACK_CAMERA else CameraSelector.DEFAULT_FRONT_CAMERA, group)
        } catch (e: CancellationException) { throw e } catch (e: Exception) { onError(e.message ?: e.javaClass.simpleName) }
    }
    DisposableEffect(Unit) { onDispose { ProcessCameraProvider.getInstance(c).let { f -> f.addListener({ f.get().unbindAll() }, ContextCompat.getMainExecutor(c)) } } }
    AndroidView({ view }, Modifier.fillMaxSize())
}
