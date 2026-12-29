package ua.skhovok.wallet.data

import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager
import androidx.annotation.DrawableRes
import ua.skhovok.wallet.R

/** The icons to choose from. Each has its own entry in the manifest, and exactly one of the entries is on. */
enum class AppIcon(private val entry: String, val uk: String, val en: String, @DrawableRes val back: Int, @DrawableRes val front: Int) {
    // Some entries carry the names of older icons. They must stay: a phone where one of them was chosen has every other entry switched off,
    // so without it the app would vanish from the phone's list after an update.
    LIME("MainActivity", "Лайм", "Lime", R.drawable.ic_lime_bg, R.drawable.ic_lime_fg),
    MOSS("icon.Lime", "Мох", "Moss", R.drawable.ic_moss_bg, R.drawable.ic_moss_fg),
    MILK("icon.Milk", "Молоко", "Milk", R.drawable.ic_milk_bg, R.drawable.ic_milk_fg),
    ROSE("icon.Rose", "Рожева", "Rose", R.drawable.ic_rose_bg, R.drawable.ic_rose_fg),
    NIGHT("icon.Night", "Ніч", "Night", R.drawable.ic_night_bg, R.drawable.ic_night_fg),
    GLASS("icon.Hollow", "Скло", "Glass", R.drawable.ic_glass_bg, R.drawable.ic_glass_fg),
    PLUM("icon.Bloom", "Слива", "Plum", R.drawable.ic_plum_bg, R.drawable.ic_plum_fg),
    DAWN("icon.Leaf", "Світанок", "Dawn", R.drawable.ic_dawn_bg, R.drawable.ic_dawn_fg),
    PLAN("icon.Plan", "Креслення", "Blueprint", R.drawable.ic_plan_bg, R.drawable.ic_plan_fg);

    private fun name(c: Context) = ComponentName(c.packageName, "ua.skhovok.wallet.$entry")
    private fun on(c: Context) = when (c.packageManager.getComponentEnabledSetting(name(c))) { PackageManager.COMPONENT_ENABLED_STATE_ENABLED -> true; PackageManager.COMPONENT_ENABLED_STATE_DEFAULT -> this == LIME; else -> false }

    companion object {
        /** Chosen, but not on the home screen yet: Android closes the app when the entry it was opened by goes off, so that waits until the person leaves. */
        private var next: AppIcon? = null
        private fun active(c: Context) = entries.firstOrNull { it.on(c) } ?: LIME
        fun now(c: Context) = next ?: active(c)
        fun pick(icon: AppIcon) { next = icon }
        /** The new entry goes on before the old one goes off: without any entry the app would vanish from the phone's list. */
        fun apply(c: Context) {
            val icon = next ?: return; next = null; if (icon == active(c)) return
            fun put(i: AppIcon, state: Int) = c.packageManager.setComponentEnabledSetting(i.name(c), state, PackageManager.DONT_KILL_APP)
            put(icon, PackageManager.COMPONENT_ENABLED_STATE_ENABLED); entries.filter { it != icon && it.on(c) }.forEach { put(it, PackageManager.COMPONENT_ENABLED_STATE_DISABLED) }
        }
    }
}
