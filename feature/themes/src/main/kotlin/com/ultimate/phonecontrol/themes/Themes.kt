package com.ultimate.phonecontrol.themes

import com.ultimate.phonecontrol.core.R.string as S
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.ultimate.phonecontrol.core.*
import com.ultimate.phonecontrol.design.*
import kotlinx.coroutines.launch
import android.graphics.Bitmap
import android.graphics.ImageDecoder
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@Composable
fun ThemesScreen() {
    val scope = Core.actions
    val c = LocalContext.current
    val bg by Core.prefs.flow(Prefs.BACKGROUND).collectAsStateWithLifecycle("AMOLED")
    val accent by Core.prefs.flow(Prefs.ACCENT).collectAsStateWithLifecycle("EMERALD")
    val motion by Core.prefs.flow(Prefs.MOTION).collectAsStateWithLifecycle(true)
    val wall by Core.prefs.flow(Prefs.WALLPAPER).collectAsStateWithLifecycle("")
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { u ->
        if (u != null) scope.launch {
            if (save(c, u)) { Core.prefs.set(Prefs.WALLPAPER, "${Backup.wallpaperFile.path}?${System.currentTimeMillis()}"); Core.prefs.set(Prefs.BACKGROUND, "CUSTOM") } else c.toast(tr(S.this_image_cannot_be_read))
        }
    }
    Page(tr(S.themes)) {
        item { Head(tr(S.accent_color)) }
        item {
            NeonCard {
                Accent.entries.forEach { x ->
                    RowItem(x.title, trailing = { Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) { listOf(x.main, x.second, x.third).forEach { Box(Modifier.size(20.dp).clip(CircleShape).background(it)) }; RadioButton(accent == x.name, null, Modifier.padding(start = 8.dp)) } }) { scope.launch { Core.prefs.set(Prefs.ACCENT, x.name) } }
                }
            }
        }
        item { NeonCard { Toggle(tr(S.animated_background), tr(S.turning_it_off_saves_battery_stops), motion) { scope.launch { Core.prefs.set(Prefs.MOTION, it) } } } }
        item { Head(tr(S.background)) }
        items(Backdrop.entries.chunked(2)) { row ->
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                row.forEach { b ->
                    val on = bg == b.name
                    Column(Modifier.weight(1f).clip(RoundedCornerShape(18.dp)).border(if (on) 2.dp else 1.dp, if (on) LocalAccent.current.main else Neon.line, RoundedCornerShape(18.dp)).background(Color.Black)
                        .clickable(role = Role.RadioButton) { if (b == Backdrop.CUSTOM) pick.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) else scope.launch { Core.prefs.set(Prefs.BACKGROUND, b.name) } }) {
                        Box(Modifier.fillMaxWidth().height(130.dp)) { AnimatedBackdrop(b, false, wall) }
                        Text(b.title + if (on) tr(S.active_4) else "", Modifier.padding(12.dp), color = Neon.text, style = MaterialTheme.typography.bodyMedium)
                    }
                }
                if (row.size == 1) Spacer(Modifier.weight(1f))
            }
        }
    }
}

private suspend fun save(c: android.content.Context, u: Uri): Boolean = withContext(Dispatchers.IO) {
    runCatching {
        val bmp = if (Build.VERSION.SDK_INT >= 28) ImageDecoder.decodeBitmap(ImageDecoder.createSource(c.contentResolver, u)) { d, info, _ ->
            d.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
            val m = maxOf(info.size.width, info.size.height); if (m > 2600) d.setTargetSampleSize((m + 2599) / 2600)
        } else @Suppress("DEPRECATION") MediaStore.Images.Media.getBitmap(c.contentResolver, u)
        Backup.wallpaperFile.outputStream().use { bmp.compress(Bitmap.CompressFormat.JPEG, 90, it) }
    }.getOrDefault(false)
}
