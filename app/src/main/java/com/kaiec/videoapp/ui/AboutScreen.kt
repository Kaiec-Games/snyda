package com.kaiec.videoapp.ui

import android.content.Intent
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.BugReport
import androidx.compose.material.icons.rounded.Code
import androidx.compose.material.icons.rounded.PrivacyTip
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.net.toUri
import com.kaiec.videoapp.BuildConfig
import com.kaiec.videoapp.R
import com.kaiec.videoapp.film.Report
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private const val PRIVACY = "https://kaiec-games.github.io/snyda/privacy/"
private const val SOURCE = "https://github.com/Kaiec-Games/snyda"
private const val APACHE = "LuckiestGuy-PermanentMarker-SpecialElite-Apache-2.0.txt"

/** [file] is in lizenzen/, which is packed as assets. Without [by] its first line says who made it. */
private class Credit(val name: String, val license: String, val file: String, val by: String? = null)

private fun ofl(name: String, file: String) = Credit(name, "SIL Open Font License 1.1", "$file-OFL.txt")
private fun apache(name: String, by: String) = Credit(name, "Apache License 2.0", APACHE, by)

private val FONTS = listOf(
    ofl("Anton", "Anton"), ofl("Caveat", "Caveat"), ofl("Fredoka", "Fredoka"), ofl("Great Vibes", "GreatVibes"),
    apache("Luckiest Guy", "Copyright (c) 2010 by Brian J. Bonislawsky DBA Astigmatic (AOETI). Luckiest Guy is a trademark of Astigmatic (AOETI)."),
    ofl("Montserrat", "Montserrat"), ofl("Pacifico", "Pacifico"),
    apache("Permanent Marker", "Copyright (c) 2010 by Font Diner, Inc. Permanent Marker is a trademark of Font Diner, Inc."),
    ofl("Playfair Display", "PlayfairDisplay"), ofl("Press Start 2P", "PressStart2P"), ofl("Shrikhand", "Shrikhand"),
    apache("Special Elite", "Copyright (c) 2010 by Brian J. Bonislawsky DBA Astigmatic (AOETI). Special Elite is a trademark of Astigmatic (AOETI)."),
)
private val LIBRARIES = listOf(
    apache("AndroidX (Compose, CameraX, Media3 …)", "Copyright The Android Open Source Project"),
    apache("Kotlin, kotlinx.coroutines, kotlinx.serialization", "Copyright JetBrains s.r.o. and Kotlin Programming Language contributors"),
    apache("Guava, Error Prone, J2ObjC annotations", "Copyright The Guava Authors, Google Inc."),
    apache("JSpecify", "Copyright The JSpecify Authors"),
    apache("ZXing", "Copyright ZXing authors"),
    Credit("libyuv (CameraX)", "BSD 3-Clause License", "libyuv-BSD-3.txt"),
)

@Composable
fun AboutScreen(onClose: () -> Unit) {
    val c = LocalContext.current
    BackHandler(onBack = onClose)
    Column(Modifier.fillMaxSize().blobBackground().statusBarsPadding()) {
        Row(Modifier.padding(horizontal = 8.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClose) { Icon(Icons.AutoMirrored.Rounded.ArrowBack, stringResource(R.string.back)) }
            Text(stringResource(R.string.about), style = MaterialTheme.typography.titleLarge)
        }
        LazyColumn(contentPadding = PaddingValues(18.dp, 4.dp, 18.dp, 40.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            item {
                Text(stringResource(R.string.app_name).uppercase(), style = LocalTextStyle.current.copy(fontFamily = Display, fontSize = 34.sp, brush = Skin.brandWide))
                Text(stringResource(R.string.version, BuildConfig.VERSION_NAME), color = Skin.Muted, style = MaterialTheme.typography.bodyMedium)
            }
            item {
                Column(Modifier.padding(vertical = 8.dp), Arrangement.spacedBy(8.dp)) {
                    Text(stringResource(R.string.about_private), color = Skin.Muted, style = MaterialTheme.typography.bodyMedium)
                    fun web(url: String) { runCatching { c.startActivity(Intent(Intent.ACTION_VIEW, url.toUri())) }.onFailure { Toast.makeText(c, url, Toast.LENGTH_LONG).show() } }
                    Tool(Icons.Rounded.PrivacyTip, stringResource(R.string.privacy), tint = Skin.Cyan) { web(PRIVACY) }
                    Tool(Icons.Rounded.Code, stringResource(R.string.source), tint = Skin.Cyan) { web(SOURCE) }
                    val label = stringResource(R.string.report); val scope = rememberCoroutineScope()
                    Tool(Icons.Rounded.BugReport, label, tint = Skin.Cyan) { scope.launch {
                        val text = withContext(Dispatchers.IO) { Report.text(c) }
                        c.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_SUBJECT, "Snyda").putExtra(Intent.EXTRA_TEXT, text), label))
                    } }
                    Text(stringResource(R.string.report_what), color = Skin.Muted, style = MaterialTheme.typography.bodySmall)
                }
            }
            item { Text(stringResource(R.string.fonts), style = MaterialTheme.typography.titleMedium) }
            items(FONTS) { CreditCard(it) }
            item { Text(stringResource(R.string.libraries), Modifier.padding(top = 10.dp), style = MaterialTheme.typography.titleMedium) }
            items(LIBRARIES) { CreditCard(it) }
        }
    }
}

/** A tap shows the whole licence. */
@Composable
private fun CreditCard(x: Credit) {
    val c = LocalContext.current
    var open by rememberSaveable(x.name) { mutableStateOf(false) }
    val text = remember(x) { c.assets.open(x.file).bufferedReader().use { it.readText() }.trim('\n') }
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(Skin.Surface2).bouncyClick { open = !open }.padding(14.dp), Arrangement.spacedBy(4.dp)) {
        Text(x.name, style = MaterialTheme.typography.titleSmall)
        Text(x.license, color = Skin.Yellow, style = MaterialTheme.typography.labelMedium)
        Text(x.by ?: text.lineSequence().first(), color = Skin.Muted, style = MaterialTheme.typography.bodySmall)
        if (open) Text(text, Modifier.padding(top = 6.dp).horizontalScroll(rememberScrollState()), fontFamily = FontFamily.Monospace, fontSize = 10.sp, lineHeight = 13.sp, softWrap = false)
    }
}
