package com.ultimate.phonecontrol.core

import android.content.Intent
import android.net.Uri
import android.provider.AlarmClock
import android.provider.MediaStore
import android.view.inputmethod.InputMethodManager
import androidx.annotation.StringRes
import com.ultimate.phonecontrol.core.R.string as S
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** What is known about a system app. Purpose and risk come from public debloat research, see res/raw/system_apps.txt and the README. */
data class Known(val level: Int, val flags: String, val what: String, val lose: String) {
    val never get() = level == 9
    val risky get() = level == 8
}

data class Suggestion(val app: AppRow, val known: Known)

enum class DebloatProfile(@param:StringRes val titleId: Int, @param:StringRes val textId: Int, val takes: (Known) -> Boolean) {
    LIGHT(S.d_light, S.d_light_text, { it.level == 1 }),
    STRONG(S.d_strong, S.d_strong_text, { it.level in 1..2 }),
    EXTREME(S.d_extreme, S.d_extreme_text, { it.level in 1..3 }),
    GAMING(S.d_gaming, S.d_gaming_text, { it.level in 1..3 && 'g' !in it.flags }),
    BATTERY(S.d_battery, S.d_battery_text, { it.level in 1..3 && 'b' in it.flags }),
    GOOGLE(S.d_google, S.d_google_text, { it.level in 1..3 && 'o' in it.flags });

    val title get() = tr(titleId)
    val text get() = tr(textId)
}

object Debloat {
    val known: Map<String, Known> by lazy {
        Core.app.resources.openRawResource(R.raw.system_apps).bufferedReader().useLines { l ->
            l.filter { it.isNotBlank() && it[0] != '#' }.map { it.split('|') }.associate { it[0] to Known(it[1].toInt(), it[2], it[3], it[4]) }
        }
    }

    /** Known system apps on this phone, and apps with an icon that were not opened for a long time. Unknown parts are not suggested. */
    suspend fun suggestions(): List<Suggestion> = withContext(Dispatchers.IO) {
        val limit = Core.prefs.get(Prefs.UNUSED_DAYS)
        val old = System.currentTimeMillis() - limit * 86_400_000L
        val usage = Access.USAGE.granted()
        AppsRepo.load().filter { it.system }.mapNotNull { a ->
            val k = known[a.pkg]
            when {
                // In use as home screen, keyboard, phone or SMS app, or part of Android itself.
                k != null && !a.removable && !k.never -> Suggestion(a, k.copy(level = 9, lose = tr(S.in_use_now)))
                k != null -> Suggestion(a, k)
                a.removable && a.launchable && usage && (a.lastUsed ?: 0) < old -> Suggestion(a, Known(0, "", tr(S.why_unused, limit), tr(S.this_app_only)))
                else -> null
            }
        }.sortedBy { it.app.label.lowercase() }
    }

    /** Everything that only works if at least one app for it stays. */
    private val jobs = listOf(
        S.job_browser to Intent(Intent.ACTION_VIEW, Uri.parse("https://example.com")).addCategory(Intent.CATEGORY_BROWSABLE),
        S.job_photos to Intent(Intent.ACTION_VIEW).setDataAndType(Uri.parse("content://media/external/images/media/1"), "image/jpeg"),
        S.job_video to Intent(Intent.ACTION_VIEW).setDataAndType(Uri.parse("content://media/external/video/media/1"), "video/mp4"),
        S.job_alarm to Intent(AlarmClock.ACTION_SET_ALARM),
        S.job_camera to Intent(MediaStore.ACTION_IMAGE_CAPTURE),
        S.job_mail to Intent(Intent.ACTION_SENDTO, Uri.parse("mailto:")),
        S.job_maps to Intent(Intent.ACTION_VIEW, Uri.parse("geo:0,0")),
        S.job_sms to Intent(Intent.ACTION_SENDTO, Uri.parse("smsto:")),
        S.job_calendar to Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_APP_CALENDAR),
        S.job_store to Intent(Intent.ACTION_VIEW, Uri.parse("market://details?id=android")),
    )

    /** Apps that belong together: keeping only one half is useless or causes errors. */
    private val together = listOf(
        setOf("cn.nubia.hybrid", "cn.nubia.quickappwebserver"), setOf("com.google.android.as", "com.google.android.as.oss"),
        setOf("com.facebook.appmanager", "com.facebook.services", "com.facebook.system"), setOf("com.zte.zdmdaemon", "com.zte.zdmdaemon.install"),
        setOf("com.zte.emode", "com.zte.emodeservice"), setOf("cn.nubia.thememanager", "cn.nubia.theme.apply"), setOf("cn.nubia.cloud", "cn.nubia.accounts"),
    )

    /** Compares this phone before and after removing [pick], without changing anything. */
    suspend fun check(pick: Set<String>, apps: List<AppRow>): List<String> = withContext(Dispatchers.IO) {
        val pm = Core.app.packageManager
        val here = apps.filter { it.enabled }.map { it.pkg }.toSet()
        fun name(p: String) = apps.find { it.pkg == p }?.label ?: runCatching { pm.getApplicationInfo(p, 0).loadLabel(pm).toString() }.getOrDefault(p)
        buildList {
            if (pick.isEmpty()) return@buildList
            jobs.forEach { (job, intent) ->
                val now = pm.queryIntentActivities(intent, 0).map { it.activityInfo.packageName }.toSet()
                if (now.isNotEmpty() && pick.containsAll(now)) add(tr(S.combo_last, tr(job), now.joinToString { name(it) }))
            }
            val keyboards = Core.app.getSystemService(InputMethodManager::class.java).enabledInputMethodList.map { it.packageName }.toSet()
            if (keyboards.isNotEmpty() && pick.containsAll(keyboards)) add(tr(S.combo_keyboard))
            together.forEach { t ->
                val half = t.filter { it in here && it !in pick }
                val gone = t.filter { it in pick }
                if (gone.isNotEmpty() && half.isNotEmpty()) add(tr(S.combo_pair, gone.joinToString { name(it) }, half.joinToString { name(it) }))
            }
        }
    }
}
