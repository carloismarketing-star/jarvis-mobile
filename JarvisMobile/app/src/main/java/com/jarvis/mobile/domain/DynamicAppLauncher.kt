package com.jarvis.mobile.domain

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import com.jarvis.mobile.data.InstalledApp
import com.jarvis.mobile.data.JarvisDao

class DynamicAppLauncher(context: Context, private val dao: JarvisDao) {
    private val appContext = context.applicationContext

    /** Alias exacto, sinónimo, label exacto y por último coincidencia parcial. */
    suspend fun resolve(rawQuery: String): InstalledApp? {
        val query = rawQuery.normalized().replace(Regex("^(el|la|los|las) "), "")
        if (query.isEmpty()) return null
        val apps = dao.allApps().sortedWith(
            compareBy<InstalledApp> { priority(it.packageName) }.thenBy { it.label.length }
        )

        apps.firstOrNull { it.isCustomAlias && it.alias.normalized() == query }?.let { return it }
        apps.firstOrNull { it.alias.normalized() == query }?.let { return it }
        SYNONYMS[query]?.forEach { pkg ->
            apps.firstOrNull { it.packageName == pkg }?.let { return it }
        }
        apps.firstOrNull { it.label.normalized() == query }?.let { return it }

        if (query.length < 2) return null
        return apps.firstOrNull {
            it.alias.normalized().contains(query) || it.label.normalized().contains(query)
        }
    }

    fun launchIntent(packageName: String): Intent? =
        appContext.packageManager.getLaunchIntentForPackage(packageName)
            ?.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

    fun launch(packageName: String): Boolean {
        val intent = launchIntent(packageName) ?: return false
        return try {
            appContext.startActivity(intent)
            true
        } catch (_: ActivityNotFoundException) {
            false
        } catch (_: SecurityException) {
            false
        }
    }

    private fun priority(packageName: String): Int {
        val index = InstalledAppScanner.DEFAULT_ALIASES.keys.indexOf(packageName)
        return if (index >= 0) index else 100
    }

    private companion object {
        const val YOUTUBE = "com.google.android.youtube"
        const val YT_MUSIC = "com.google.android.apps.youtube.music"
        const val SPOTIFY = "com.spotify.music"
        val MEDIA = listOf(YOUTUBE, YT_MUSIC, SPOTIFY)

        val SYNONYMS = mapOf(
            "youtube" to listOf(YOUTUBE),
            "you tube" to listOf(YOUTUBE),
            "yutub" to listOf(YOUTUBE),
            "video" to MEDIA,
            "videos" to MEDIA,
            "musica" to MEDIA,
            "wasap" to listOf("com.whatsapp", "com.whatsapp.w4b"),
            "guasap" to listOf("com.whatsapp", "com.whatsapp.w4b"),
            "whatsapp" to listOf("com.whatsapp", "com.whatsapp.w4b"),
            "navegador" to listOf("com.android.chrome"),
            "chrome" to listOf("com.android.chrome")
        )
    }
}
