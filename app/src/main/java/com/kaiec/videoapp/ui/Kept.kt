package com.kaiec.videoapp.ui

import android.content.Context
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.mutableStateOf
import androidx.core.content.edit

/** Compose state that is saved the moment it changes, for settings one expects to find again next time. */
class Kept<T>(start: T, private val save: (T) -> Unit) : MutableState<T> {
    private val state = mutableStateOf(start)
    override var value: T
        get() = state.value
        set(new) { state.value = new; save(new) }
    override fun component1() = value
    override fun component2(): (T) -> Unit = { value = it }
}

private fun Context.settings() = getSharedPreferences("settings", Context.MODE_PRIVATE)

/** `var grid by remember { c.kept("stop_grid", false) }` */
fun Context.kept(key: String, default: Boolean) = settings().let { p -> Kept(p.getBoolean(key, default)) { p.edit { putBoolean(key, it) } } }
fun Context.kept(key: String, default: Int) = settings().let { p -> Kept(p.getInt(key, default)) { p.edit { putInt(key, it) } } }
fun Context.kept(key: String, default: Long) = settings().let { p -> Kept(p.getLong(key, default)) { p.edit { putLong(key, it) } } }

/** By name; null is a choice of its own, and what no longer exists falls back to [default]. */
fun <E : Enum<E>> Context.kept(key: String, all: List<E>, default: E?): Kept<E?> = settings().let { p ->
    val name = p.getString(key, null)
    Kept(if (name == "") null else all.find { it.name == name } ?: default) { p.edit { putString(key, it?.name ?: "") } }
}
