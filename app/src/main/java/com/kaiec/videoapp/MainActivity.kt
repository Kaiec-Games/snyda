package com.kaiec.videoapp

import android.app.Application
import android.os.Bundle
import android.view.KeyEvent
import androidx.activity.SystemBarStyle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.lifecycle.viewmodel.compose.viewModel
import com.kaiec.videoapp.film.Film
import com.kaiec.videoapp.film.Films
import com.kaiec.videoapp.film.MyTemplates
import com.kaiec.videoapp.film.Pipeline
import com.kaiec.videoapp.film.Report
import com.kaiec.videoapp.film.TEMPLATES
import com.kaiec.videoapp.film.newId
import com.kaiec.videoapp.ui.AboutScreen
import com.kaiec.videoapp.ui.AiScreen
import com.kaiec.videoapp.ui.AutoScreen
import com.kaiec.videoapp.ui.BackupScreen
import com.kaiec.videoapp.ui.StartWith
import com.kaiec.videoapp.ui.FillScreen
import com.kaiec.videoapp.ui.EditorScreen
import com.kaiec.videoapp.ui.EditorViewModel
import com.kaiec.videoapp.ui.HomeScreen
import com.kaiec.videoapp.ui.AppTheme
import com.kaiec.videoapp.ui.ReceiveScreen
import com.kaiec.videoapp.ui.ScanScreen
import com.kaiec.videoapp.ui.ShareScreen
import kotlin.concurrent.thread

class App : Application() {
    override fun onCreate() { super.onCreate(); Report.watch(this); Films.init(this); MyTemplates.init(this); thread { Pipeline.cleanUp(this) } }
}

class MainActivity : ComponentActivity() {
    /** Set while the stop motion camera is open: volume keys and Bluetooth remotes take a frame. */
    var onShutter: (() -> Unit)? = null

    @android.annotation.SuppressLint("RestrictedApi") // public in Activity, lint takes it for an internal one
    override fun dispatchKeyEvent(e: KeyEvent): Boolean {
        val shoot = onShutter
        if (shoot != null && e.keyCode in listOf(KeyEvent.KEYCODE_VOLUME_UP, KeyEvent.KEYCODE_VOLUME_DOWN, KeyEvent.KEYCODE_CAMERA)) {
            if (e.action == KeyEvent.ACTION_DOWN && e.repeatCount == 0) shoot()
            return true
        }
        return super.dispatchKeyEvent(e)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge(statusBarStyle = SystemBarStyle.dark(0), navigationBarStyle = SystemBarStyle.dark(0))
        super.onCreate(savedInstanceState)
        setContent {
            AppTheme {
                var open by rememberSaveable { mutableStateOf<String?>(null) }
                var shoot by rememberSaveable { mutableStateOf<StartWith?>(null) }
                val id = open
                /** The template being filled in: a built-in name or the id of an own one, and the id of the film to be. */
                var template by rememberSaveable { mutableStateOf<Pair<String, String>?>(null) }
                /** What was chosen to be cut automatically, and the id of the film to be. */
                var auto by rememberSaveable { mutableStateOf<Pair<ArrayList<String>, String>?>(null) }
                var ai by rememberSaveable { mutableStateOf(false) }
                var sharing by rememberSaveable { mutableStateOf<String?>(null) }
                var about by rememberSaveable { mutableStateOf(false) }
                var backup by rememberSaveable { mutableStateOf(false) }
                var scanning by rememberSaveable { mutableStateOf(false) }
                /** Text of a template from outside; the outer null means there is none, the inner one that it was unreadable. */
                var received by remember { mutableStateOf<Pair<String?, Unit>?>(null) }
                val shared = sharing?.let { s -> MyTemplates.all.value.find { it.id == s } }
                val start = { name: String -> template = name to newId() }
                val filling = template?.let { (name, film) -> remember(name, film) { MyTemplates.all.value.find { it.id == name }?.let { MyTemplates.start(it, film) } ?: TEMPLATES.find { it.name == name }?.film(this)?.copy(id = film) } }
                if (id == null && filling != null) FillScreen(filling, onClose = { template = null; Films.delete(filling.id) }, onDone = { film -> Films.save(film); shoot = null; open = film.id; template = null })
                else if (id == null && auto != null) auto!!.let { (uris, film) -> AutoScreen(film, uris, { auto = null }) { f -> Films.save(f); shoot = null; open = f.id; auto = null } }
                else if (id == null && ai) AiScreen({ ai = false }) { film -> MyTemplates.save(film); ai = false; start(film.id) }
                else if (id == null && shared != null) ShareScreen(shared) { sharing = null }
                else if (id == null && received != null) ReceiveScreen(received!!.first, { received = null }) { film -> received = null; start(film.id) }
                else if (id == null && scanning) ScanScreen({ scanning = false }) { scanning = false; received = it to Unit }
                else if (id == null && about) AboutScreen { about = false }
                else if (id == null && backup) BackupScreen { backup = false }
                else if (id == null) HomeScreen(onOpen = { film: Film, camera -> Films.save(film); shoot = camera; open = film.id }, onAuto = { auto = ArrayList(it) to newId() }, onTemplate = start, onAi = { ai = true }, onShare = { sharing = it }, onReceive = { scanning = true }, onBackup = { backup = true }, onAbout = { about = true })
                else {
                    val vm: EditorViewModel = viewModel(key = id) { EditorViewModel(application, id) }
                    EditorScreen(vm, startWithCamera = shoot, onCameraStarted = { shoot = null }, onClose = { open = null })
                }
            }
        }
    }
}
