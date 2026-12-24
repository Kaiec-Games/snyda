package com.kaiec.videoapp

import android.content.ContentResolver
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.core.content.IntentCompat
import com.kaiec.videoapp.film.Share
import com.kaiec.videoapp.ui.AppTheme
import com.kaiec.videoapp.ui.ReceiveScreen

/** Opens a template that comes from a messenger, mail or file manager. A film being edited stays untouched. */
class ReceiveActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge(statusBarStyle = SystemBarStyle.dark(0), navigationBarStyle = SystemBarStyle.dark(0))
        super.onCreate(savedInstanceState)
        val uri = (if (intent.action == Intent.ACTION_SEND) IntentCompat.getParcelableExtra(intent, Intent.EXTRA_STREAM, Uri::class.java) else intent.data)
            // other kinds could point into the app's own folder
            ?.takeIf { it.scheme == ContentResolver.SCHEME_CONTENT }
        setContent {
            AppTheme {
                val text by produceState<Pair<Boolean, String?>>(false to null) { value = true to uri?.let { Share.open(this@ReceiveActivity, it) } }
                if (text.first) ReceiveScreen(text.second, onClose = ::finish) {
                    Toast.makeText(this, R.string.template_saved, Toast.LENGTH_LONG).show()
                    // brings the app to the front as it was
                    packageManager.getLaunchIntentForPackage(packageName)?.let(::startActivity); finish()
                }
            }
        }
    }
}
