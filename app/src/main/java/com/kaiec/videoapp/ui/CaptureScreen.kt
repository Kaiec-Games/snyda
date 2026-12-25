package com.kaiec.videoapp.ui

import android.Manifest
import android.annotation.SuppressLint
import android.content.ContentValues
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.ImageDecoder
import android.net.Uri
import android.provider.MediaStore
import android.util.Rational
import android.view.OrientationEventListener
import android.view.Surface
import android.widget.Toast
import android.widget.VideoView
import androidx.activity.compose.BackHandler
import androidx.activity.compose.LocalActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.*
import androidx.camera.core.resolutionselector.AspectRatioStrategy
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.lifecycle.awaitInstance
import androidx.camera.video.*
import androidx.camera.view.PreviewView
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.core.net.toUri
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.kaiec.videoapp.MainActivity
import com.kaiec.videoapp.R
import com.kaiec.videoapp.film.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** One thing to film for a certain place. [ms] = how much is needed, [ratio] = width by height of the place. */
data class Shot(val id: String, val ask: String?, val ms: Long, val still: Boolean, val ratio: Float)

/** Recordings run on a little, so that a clip never ends up a frame too short. */
private const val SPARE = 250L

/**
 * Films and takes photos in the format of the film. With [shots] it goes from place to place, shows what
 * is wanted there and stops when there is enough; without, it collects any number of takes for new cards.
 * Every take goes straight to the gallery, also the ones that are not used.
 */
@Composable
fun CaptureScreen(shots: List<Shot>, format: Aspect, chooseFormat: Boolean, onTake: (Shot, Uri) -> Unit, onDone: (List<Uri>, Aspect) -> Unit, onClose: () -> Unit) {
    val c = LocalContext.current
    var at by rememberSaveable { mutableIntStateOf(0) }
    val shot = shots.getOrNull(at)
    // a new film starts with the format chosen last
    var aspect by rememberSaveable { mutableStateOf(if (chooseFormat) c.kept("capture_format", Aspect.entries, format).value ?: format else format) }
    val ratio = (shot?.ratio ?: aspect.ratio).coerceIn(0.4f, 2.5f)
    // remembered for free takes only: a place in a film that waits for a clip starts with video
    val mode = if (shots.isEmpty()) remember { c.kept("capture_video", true) } else rememberSaveable { mutableStateOf(true) }
    var filming by mode
    val video = filming && shot?.still != true
    var front by remember { c.kept("capture_front", false) }
    /** Length in ms (0 = photo) and address of the takes: all of them without [shots], else the one being looked at. */
    var takes by rememberSaveable { mutableStateOf(ArrayList<String>()) }
    var recording by remember { mutableStateOf<Recording?>(null) }
    var ran by remember { mutableLongStateOf(0L) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var gone by remember { mutableStateOf(false) }
    fun has(p: String) = ContextCompat.checkSelfPermission(c, p) == PackageManager.PERMISSION_GRANTED
    var granted by remember { mutableStateOf(has(Manifest.permission.CAMERA)) }
    var sound by remember { mutableStateOf(has(Manifest.permission.RECORD_AUDIO)) }
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { granted = has(Manifest.permission.CAMERA); sound = has(Manifest.permission.RECORD_AUDIO) }
    fun request() = ask.launch(if (shot?.still == true) arrayOf(Manifest.permission.CAMERA) else arrayOf(Manifest.permission.CAMERA, Manifest.permission.RECORD_AUDIO))
    LaunchedEffect(Unit) { if (!granted || (video && !sound)) request() }

    // the page itself never turns, so the camera has to notice how the phone is held
    var held by remember { mutableIntStateOf(Surface.ROTATION_0) }
    val still by rememberUpdatedState(recording == null && !busy)
    DisposableEffect(Unit) {
        val l = object : OrientationEventListener(c) {
            override fun onOrientationChanged(deg: Int) {
                if (deg == ORIENTATION_UNKNOWN || !still) return
                when (deg) { in 0..30, in 330..359 -> held = Surface.ROTATION_0; in 60..120 -> held = Surface.ROTATION_270; in 240..300 -> held = Surface.ROTATION_90 }
            }
        }
        l.enable(); onDispose { l.disable() }
    }
    val turned = held != Surface.ROTATION_0
    val tilt by animateFloatAsState(when (held) { Surface.ROTATION_90 -> 90f; Surface.ROTATION_270 -> -90f; else -> 0f }, label = "tilt")

    val cam = remember { ClipCamera() }
    val reviewing = shot != null && takes.isNotEmpty()
    fun took(ms: Long, uri: Uri) { if (!gone) { error = null; takes = ArrayList(takes).apply { add("$ms|$uri") } } }
    /** Also called by the volume keys, which keep an old copy: so everything is looked up anew. */
    fun press() {
        recording?.let { it.stop(); return }
        val now = shots.getOrNull(at)
        if (busy || !granted || (now != null && takes.isNotEmpty())) return
        error = null
        if (!filming || now?.still == true) {
            busy = true
            cam.shoot(c) { uri, why -> busy = false; if (uri != null) took(0, uri) else if (!gone) error = why }
        } else {
            ran = 0
            try {
                recording = cam.record(c, sound, now?.let { it.ms + SPARE } ?: 0, { ran = it }) { uri, why -> recording = null; if (uri != null) took(maxOf(ran, 1), uri) else if (!gone) error = why }
            } catch (e: Exception) { error = e.message ?: e.javaClass.simpleName }
        }
    }
    fun close() {
        if (shot == null && takes.isNotEmpty()) Toast.makeText(c, R.string.cap_kept, Toast.LENGTH_LONG).show()
        onClose()
    }
    fun next() { takes = ArrayList(); if (at + 1 < shots.size) at++ else onClose() }
    BackHandler { when { recording != null -> recording?.stop(); reviewing -> takes = ArrayList(); else -> close() } }
    val activity = LocalActivity.current as? MainActivity
    val pressNow by rememberUpdatedState(::press)
    val view = LocalView.current
    DisposableEffect(Unit) {
        activity?.onShutter = { pressNow() }; view.keepScreenOn = true
        onDispose { gone = true; recording?.stop(); activity?.onShutter = null; view.keepScreenOn = false }
    }

    Column(Modifier.fillMaxSize().blobBackground().statusBarsPadding().navigationBarsPadding(), horizontalAlignment = Alignment.CenterHorizontally) {
        Row(Modifier.fillMaxWidth().height(50.dp).padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(::close) { Icon(Icons.Rounded.Close, stringResource(R.string.close)) }
            Text(if (shots.size > 1) stringResource(R.string.cap_n, at + 1, shots.size) else "", Modifier.weight(1f), color = Skin.Lime, style = MaterialTheme.typography.titleSmall)
            if (shot == null) GradientButton(if (takes.isEmpty()) stringResource(R.string.done) else stringResource(R.string.cap_done, takes.size), { onDone(takes.map { it.substringAfter('|').toUri() }, aspect) }, enabled = takes.isNotEmpty() && recording == null, icon = Icons.Rounded.Check, height = 42.dp)
            else if (shots.size > 1 && !reviewing) TextButton(::next, enabled = recording == null) { Text(stringResource(R.string.cap_skip)) }
        }
        if (shot != null) Text(shot.ask ?: stringResource(if (shot.still) R.string.fill_still else R.string.h_clip), Modifier.padding(horizontal = 20.dp), textAlign = TextAlign.Center, style = MaterialTheme.typography.titleMedium)
        else if (chooseFormat && takes.isEmpty()) FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            for (a in Aspect.entries) Pill(aspect == a, { if (recording == null) { aspect = a; c.kept("capture_format", Aspect.entries, a).value = a } }) { Text(a.label, style = MaterialTheme.typography.labelMedium) }
        }
        Text(when {
            reviewing -> stringResource(R.string.cap_saved)
            ratio > 1.2f && !turned -> stringResource(R.string.cap_turn)
            ratio < 0.8f && turned -> stringResource(R.string.cap_upright)
            shot != null && video -> stringResource(R.string.cap_stops, secs(shot.ms))
            else -> stringResource(R.string.cap_gallery)
        }, Modifier.padding(horizontal = 20.dp, vertical = 2.dp), color = Skin.Muted, textAlign = TextAlign.Center, style = MaterialTheme.typography.bodySmall)

        Box(Modifier.fillMaxWidth().weight(1f).padding(horizontal = 18.dp, vertical = 6.dp), Alignment.Center) {
            // held sideways, the picture lies on its side on the screen
            val seen = if (turned && !reviewing) 1 / ratio else ratio
            BoxWithConstraints(Modifier.fillMaxSize(), Alignment.Center) {
                Box(Modifier.aspectRatio(seen, matchHeightConstraintsFirst = seen < maxWidth / maxHeight).clip(RoundedCornerShape(20.dp)).background(Color.Black), Alignment.Center) {
                    if (reviewing) Take(takes.first()) else if (granted) {
                        Finder(cam, video, front, seen, held) { error = it }
                        if (recording != null) Text(if (shot == null) clock(ran) else "${secs(ran)} / ${secs(shot.ms)}", Modifier.align(Alignment.TopCenter).padding(12.dp).background(Color(0x99000000), CircleShape).padding(horizontal = 12.dp, vertical = 5.dp), style = MaterialTheme.typography.titleSmall)
                        else if (video && !sound) Text(stringResource(R.string.cap_silent), Modifier.align(Alignment.BottomCenter).padding(10.dp).background(Color(0x99000000), CircleShape).padding(horizontal = 12.dp, vertical = 5.dp), style = MaterialTheme.typography.bodySmall)
                    } else Column(Modifier.padding(20.dp), Arrangement.spacedBy(12.dp), Alignment.CenterHorizontally) {
                        Text(stringResource(R.string.cap_needed), textAlign = TextAlign.Center); GradientButton(stringResource(R.string.allow), ::request)
                    }
                    error?.let { Text(stringResource(R.string.camera_failed, it), color = Skin.Orange, modifier = Modifier.align(Alignment.TopCenter).background(Color(0xCC000000)).padding(8.dp)) }
                }
            }
        }
        if (shot == null && takes.isNotEmpty()) LazyRow(Modifier.fillMaxWidth().height(62.dp), contentPadding = PaddingValues(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            itemsIndexed(takes, key = { _, t -> t }) { i, t ->
                Box {
                    val m = Medium(t.substringAfter('|'), t.substringBefore('|').toLong())
                    Thumb(remember(t) { Scene(kind = Kind.EMPTY).with(m) }, aspect, Modifier.size(50.dp, 60.dp).clip(RoundedCornerShape(10.dp)).background(Skin.Surface3))
                    val label = stringResource(R.string.cap_drop, i + 1)
                    Box(Modifier.align(Alignment.TopEnd).size(26.dp).semantics { contentDescription = label }.bouncyClick { takes = ArrayList(takes).apply { remove(t) } }, Alignment.Center) { Icon(Icons.Rounded.Close, null, Modifier.size(18.dp).background(Color(0xAA000000), CircleShape).padding(2.dp)) }
                }
            }
        }
        if (reviewing) FlowRow(Modifier.height(126.dp).padding(horizontal = 14.dp), Arrangement.spacedBy(14.dp, Alignment.CenterHorizontally), Arrangement.spacedBy(8.dp, Alignment.CenterVertically), Alignment.CenterVertically) {
            Tool(Icons.Rounded.Replay, stringResource(R.string.cap_again)) { takes = ArrayList() }
            GradientButton(stringResource(R.string.cap_use), { onTake(shot!!, takes.first().substringAfter('|').toUri()); next() }, icon = Icons.Rounded.Check)
        } else Column(Modifier.height(126.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Row(Modifier.height(38.dp), Arrangement.spacedBy(6.dp), Alignment.CenterVertically) {
                if (shot?.still != true) for (v in listOf(true, false)) Pill(filming == v, { if (recording == null && !busy) filming = v }, contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp)) { Text(stringResource(if (v) R.string.cap_video else R.string.cap_photo), style = MaterialTheme.typography.labelMedium) }
            }
            Row(Modifier.weight(1f), Arrangement.spacedBy(38.dp), Alignment.CenterVertically) {
                Spacer(Modifier.size(48.dp))
                val label = stringResource(if (recording != null) R.string.stop else if (video) R.string.cap_record else R.string.cap_shoot)
                Box(Modifier.size(76.dp).semantics { contentDescription = label }.bouncyClick(!busy && granted) { press() }, Alignment.Center) {
                    val share = if (shot != null && recording != null) (ran.toFloat() / shot.ms).coerceIn(0f, 1f) else 0f
                    Box(Modifier.fillMaxSize().border(4.dp, Color.White, CircleShape))
                    if (share > 0) CircularProgressIndicator({ share }, Modifier.fillMaxSize(), color = Skin.Lime, trackColor = Color.Transparent, strokeWidth = 5.dp)
                    if (video) Box(Modifier.size(if (recording != null) 28.dp else 56.dp).background(Color(0xFFFF3B5C), if (recording != null) RoundedCornerShape(7.dp) else CircleShape))
                    else Box(Modifier.size(56.dp).background(Skin.brandWide, CircleShape), Alignment.Center) { Icon(Icons.Rounded.PhotoCamera, null, Modifier.spin(tilt)) }
                }
                IconButton({ front = !front }, enabled = recording == null && !busy && cam.both) { if (cam.both) Icon(Icons.Rounded.Cameraswitch, stringResource(R.string.cap_flip), Modifier.size(28.dp).spin(tilt)) }
            }
        }
    }
}

/** What was just taken: videos play in a loop. */
@Composable
private fun Take(take: String) {
    val c = LocalContext.current
    val uri = take.substringAfter('|').toUri()
    if (take.startsWith("0|")) {
        val img by produceState<ImageBitmap?>(null, uri) {
            value = withContext(Dispatchers.IO) { runCatching { ImageDecoder.decodeBitmap(ImageDecoder.createSource(c.contentResolver, uri)) { d, info, _ -> d.setTargetSampleSize((minOf(info.size.width, info.size.height) / 900).coerceAtLeast(1)) }.asImageBitmap() }.getOrNull() }
        }
        img?.let { Image(it, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop) }
    } else AndroidView({ VideoView(it).apply { setOnPreparedListener { p -> p.isLooping = true }; setOnErrorListener { _, _, _ -> true }; setVideoURI(uri); start() } }, Modifier.fillMaxSize(), onRelease = { it.stopPlayback() })
}

/** The live picture. It is bound anew when the use, the camera or the shape changes. */
@Composable
private fun Finder(cam: ClipCamera, video: Boolean, front: Boolean, ratio: Float, held: Int, onError: (String) -> Unit) {
    val c = LocalContext.current; val owner = LocalLifecycleOwner.current
    val view = remember { PreviewView(c).apply { implementationMode = PreviewView.ImplementationMode.COMPATIBLE } }
    LaunchedEffect(video, front, ratio, held) {
        cam.photo.targetRotation = held; cam.video.targetRotation = held
        try {
            val provider = ProcessCameraProvider.awaitInstance(c)
            // videos are 16:9, and only a preview of the same kind is sure to show the same part of the world
            val kind = if (video) AspectRatioStrategy.RATIO_16_9_FALLBACK_AUTO_STRATEGY else AspectRatioStrategy.RATIO_4_3_FALLBACK_AUTO_STRATEGY
            val preview = Preview.Builder().setResolutionSelector(ResolutionSelector.Builder().setAspectRatioStrategy(kind).build()).build().apply { surfaceProvider = view.surfaceProvider }
            // the crop is what makes photo, video and preview show the same
            val group = UseCaseGroup.Builder().addUseCase(preview).addUseCase(if (video) cam.video else cam.photo)
                .setViewPort(ViewPort.Builder(Rational((ratio * 1000).toInt(), 1000), Surface.ROTATION_0).build()).build()
            val back = provider.hasCamera(CameraSelector.DEFAULT_BACK_CAMERA)
            cam.both = back && provider.hasCamera(CameraSelector.DEFAULT_FRONT_CAMERA)
            provider.unbindAll()
            cam.camera = provider.bindToLifecycle(owner, if (back && !front) CameraSelector.DEFAULT_BACK_CAMERA else CameraSelector.DEFAULT_FRONT_CAMERA, group)
        } catch (e: CancellationException) { throw e } catch (e: Exception) { android.util.Log.e("VideoApp", "camera", e); onError(e.message ?: e.javaClass.simpleName) }
    }
    DisposableEffect(Unit) { onDispose { cam.camera = null; ProcessCameraProvider.getInstance(c).let { f -> f.addListener({ f.get().unbindAll() }, ContextCompat.getMainExecutor(c)) } } }
    AndroidView({ view }, Modifier.fillMaxSize()
        .pointerInput(Unit) { detectTransformGestures { _, _, zoom, _ -> cam.camera?.let { k -> k.cameraInfo.zoomState.value?.let { z -> k.cameraControl.setZoomRatio((z.zoomRatio * zoom).coerceIn(z.minZoomRatio, z.maxZoomRatio)) } } } }
        .pointerInput(Unit) { detectTapGestures { p -> cam.camera?.cameraControl?.startFocusAndMetering(FocusMeteringAction.Builder(view.meteringPointFactory.createPoint(p.x, p.y)).build()) } })
}

private class ClipCamera {
    val photo = ImageCapture.Builder().build()
    val video = VideoCapture.withOutput(Recorder.Builder().setQualitySelector(QualitySelector.from(Quality.FHD, FallbackStrategy.lowerQualityOrHigherThan(Quality.FHD))).build())
    var camera: Camera? = null
    /** Whether there is a front camera to switch to. */
    var both by mutableStateOf(false)

    fun shoot(c: Context, onEnd: (Uri?, String?) -> Unit) {
        val to = ImageCapture.OutputFileOptions.Builder(c.contentResolver, MediaStore.Images.Media.EXTERNAL_CONTENT_URI, Gallery.entry("jpg")).build()
        photo.takePicture(to, ContextCompat.getMainExecutor(c), object : ImageCapture.OnImageSavedCallback {
            override fun onImageSaved(r: ImageCapture.OutputFileResults) = onEnd(r.savedUri, "?")
            override fun onError(e: ImageCaptureException) { android.util.Log.e("VideoApp", "photo", e); onEnd(null, e.message ?: "?") }
        })
    }

    /** [limit] in ms, 0 = until stopped. */
    @SuppressLint("MissingPermission") // sound is only on when it was allowed
    fun record(c: Context, sound: Boolean, limit: Long, onTime: (Long) -> Unit, onEnd: (Uri?, String?) -> Unit): Recording {
        val to = MediaStoreOutputOptions.Builder(c.contentResolver, MediaStore.Video.Media.EXTERNAL_CONTENT_URI).setContentValues(Gallery.entry("mp4")).setDurationLimitMillis(limit).build()
        return video.output.prepareRecording(c, to).apply { if (sound) withAudioEnabled() }.start(ContextCompat.getMainExecutor(c)) { e ->
            onTime(e.recordingStats.recordedDurationNanos / 1_000_000)
            if (e is VideoRecordEvent.Finalize) {
                val uri = e.outputResults.outputUri
                // stopped by the limit, a full phone or because the app was left: what there is can be used
                val fine = e.error in listOf(VideoRecordEvent.Finalize.ERROR_NONE, VideoRecordEvent.Finalize.ERROR_DURATION_LIMIT_REACHED, VideoRecordEvent.Finalize.ERROR_SOURCE_INACTIVE, VideoRecordEvent.Finalize.ERROR_INSUFFICIENT_STORAGE, VideoRecordEvent.Finalize.ERROR_FILE_SIZE_LIMIT_REACHED)
                if (e.hasError()) android.util.Log.w("VideoApp", "recording ended: ${e.error}", e.cause)
                if (fine && uri != Uri.EMPTY) onEnd(uri, null) else onEnd(null, e.cause?.message ?: "${e.error}")
            }
        }
    }
}
