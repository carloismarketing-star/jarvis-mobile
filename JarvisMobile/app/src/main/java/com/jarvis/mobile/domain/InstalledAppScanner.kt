package com.jarvis.mobile.domain

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ResolveInfo
import android.os.Build
import com.jarvis.mobile.data.InstalledApp
import com.jarvis.mobile.data.JarvisDao
import java.text.Normalizer
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Minúsculas, sin acentos, sin puntuación en los extremos y con espacios simples. */
fun String.normalized(): String = Normalizer.normalize(this, Normalizer.Form.NFD)
    .replace(Regex("\\p{Mn}+"), "")
    .lowercase(Locale.ROOT)
    .trim { it.isWhitespace() || it in ".,!?;:¡¿\"'" }
    .replace(Regex("\\s+"), " ")

class InstalledAppScanner(context: Context, private val dao: JarvisDao) {
    private val appContext = context.applicationContext

    /** Sincroniza las apps lanzables y devuelve cuántas encontró. */
    suspend fun sync(): Int = withContext(Dispatchers.IO) {
        val pm = appContext.packageManager
        val apps = queryLaunchable(pm)
            .filter { it.activityInfo.packageName != appContext.packageName }
            .distinctBy { it.activityInfo.packageName }
            .map { info ->
                val pkg = info.activityInfo.packageName
                val label = info.loadLabel(pm).toString()
                InstalledApp(
                    packageName = pkg,
                    label = label,
                    alias = DEFAULT_ALIASES[pkg] ?: label.normalized()
                )
            }
        dao.syncApps(apps)
        apps.size
    }

    private fun queryLaunchable(pm: PackageManager): List<ResolveInfo> {
        val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        return if (Build.VERSION.SDK_INT >= 33) {
            pm.queryIntentActivities(intent, PackageManager.ResolveInfoFlags.of(0))
        } else {
            @Suppress("DEPRECATION")
            pm.queryIntentActivities(intent, 0)
        }
    }

    companion object {
        /** En orden de prioridad: YouTube siempre antes que Spotify. */
        val DEFAULT_ALIASES: Map<String, String> = linkedMapOf(
            "com.google.android.youtube" to "youtube",
            "com.whatsapp" to "whatsapp",
            "com.android.chrome" to "chrome",
            "com.google.android.apps.youtube.music" to "youtube music",
            "com.spotify.music" to "spotify"
        )
    }
}
