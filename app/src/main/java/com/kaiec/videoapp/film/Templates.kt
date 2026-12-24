package com.kaiec.videoapp.film

import android.content.Context
import androidx.annotation.RawRes
import com.kaiec.videoapp.R

/** The templates that come with the app are written in its own template language, like those of the users. */
class Template(val name: String, @RawRes private val res: Int) {
    fun film(c: Context): Film = Script.read(c.resources.openRawResource(res).bufferedReader().use { it.readText() }).film!!
}

val TEMPLATES = listOf(
    Template("trip", R.raw.tpl_trip), Template("top", R.raw.tpl_top), Template("throwback", R.raw.tpl_throwback), Template("numbers", R.raw.tpl_numbers), Template("slowmo", R.raw.tpl_slowmo), Template("magazine", R.raw.tpl_magazine),
    Template("shop", R.raw.tpl_shop), Template("make", R.raw.tpl_make), Template("toy", R.raw.tpl_toy),
)

/** What to tell an AI so that it writes a template. */
fun guide(c: Context, wish: String): String = c.resources.openRawResource(R.raw.guide).bufferedReader().use { it.readText() }
    .replace("%WISH%", wish.trim().take(1000)).replace("%LANGUAGE%", c.resources.configuration.locales[0].getDisplayLanguage(java.util.Locale.ENGLISH))
