package org.vhsfever.review

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.ui.Alignment
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.dp
import coil.Coil
import coil.ImageLoader
import coil.compose.SubcomposeAsyncImage
import okhttp3.Interceptor
import okhttp3.OkHttpClient
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.sp
import androidx.core.content.FileProvider
import java.io.File

object C {
    val bg = Color(0xFF121014)
    val panel = Color(0xFF1C191F)
    val panel2 = Color(0xFF2A2530)
    val line = Color(0xFF3A333C)
    val text = Color(0xFFF1EAE0)
    val muted = Color(0xFFB9AEA3)
    val gold = Color(0xFFF2A93B)
    val good = Color(0xFF5CC48A)
    val bad = Color(0xFFE86A5C)
    val blue = Color(0xFFA9D0FF)
    val blueBg = Color(0xFF1E3550)
    val warnBg = Color(0xFF4A3A14)
    val warn = Color(0xFFFFD98A)
    val curtain = Color(0xFF9E1B22)
}

class MainActivity : ComponentActivity() {
    companion object { private var model: AppModel? = null }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // Save any crash so it can be shown (and screenshotted) on next launch.
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, error ->
            runCatching {
                File(filesDir, "crash.txt").writeText(
                    android.os.Build.MANUFACTURER + " " + android.os.Build.MODEL +
                        " · Android " + android.os.Build.VERSION.RELEASE + "\n" +
                        android.util.Log.getStackTraceString(error))
            }
            previous?.uncaughtException(thread, error)
        }
        // One image loader for the whole app: a real User-Agent (the Archive
        // serves some pictures slowly or not at all to anonymous clients),
        // crossfade so pictures arrive instead of popping, disk cache kept.
        Coil.setImageLoader(ImageLoader.Builder(applicationContext)
            .okHttpClient {
                OkHttpClient.Builder().addInterceptor(Interceptor { chain ->
                    chain.proceed(chain.request().newBuilder()
                        .header("User-Agent", "VHS-FEVER-Review-Android").build())
                }).build()
            }
            .crossfade(true)
            .build())
        val m = model ?: AppModel(applicationContext).also { model = it }
        setContent {
            MaterialTheme(colorScheme = darkColorScheme(primary = C.gold, background = C.bg, surface = C.panel,
                onSurface = C.text, onBackground = C.text, secondary = C.blue)) {
                Box(Modifier.fillMaxSize().background(C.bg).safeDrawingPadding()) {
                    App(m, ::installApk)
                    // Confirmation pill: every save/pick says so, wherever it lands.
                    m.toast?.let { msg ->
                        Row(Modifier.align(Alignment.BottomCenter).padding(bottom = 84.dp)
                            .clip(RoundedCornerShape(24.dp)).background(Color(0xF02A2530))
                            .padding(horizontal = 18.dp, vertical = 11.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                            Text("✓  $msg", color = C.text, fontSize = 14.sp)
                            if (m.lastUndoLabel != null && (msg.startsWith("Marked") || msg.startsWith("Approved")))
                                Text("Undo", color = C.gold, fontSize = 14.sp,
                                    modifier = Modifier.clip(RoundedCornerShape(8.dp)).clickable {
                                        m.dismissToast()
                                        m.undoLast()?.let { id ->
                                            if (m.stack.last() is Screen.Review) m.replaceTop(Screen.Review(id))
                                        }
                                    }.padding(horizontal = 6.dp, vertical = 2.dp))
                        }
                    }
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        model?.refreshIfStale()
    }

    override fun onPause() {
        super.onPause()
        model?.let { if (it.dirty) it.syncNow() }
    }

    private fun installApk(apk: File) {
        if (!packageManager.canRequestPackageInstalls()) {
            startActivity(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:$packageName")))
            return
        }
        val uri = FileProvider.getUriForFile(this, "org.vhsfever.review.files", apk)
        startActivity(Intent(Intent.ACTION_VIEW).setDataAndType(uri, "application/vnd.android.package-archive")
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK))
    }
}

@Composable
fun App(m: AppModel, installApk: (File) -> Unit) {
    val ctx = LocalContext.current
    var crash by remember {
        mutableStateOf(runCatching {
            File(ctx.filesDir, "crash.txt").takeIf { it.exists() }?.readText()
        }.getOrNull())
    }
    crash?.let { text ->
        AlertDialog(
            onDismissRequest = { },
            title = { Text("The app crashed last time") },
            text = {
                Column(Modifier.fillMaxSize(0.9f).verticalScroll(rememberScrollState())) {
                    Text(text, fontSize = 11.sp)
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    val clipboard = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                    clipboard.setPrimaryClip(ClipData.newPlainText("crash", text))
                }) { Text("Copy") }
            },
            dismissButton = {
                TextButton(onClick = {
                    runCatching { File(ctx.filesDir, "crash.txt").delete() }; crash = null
                }) { Text("Dismiss") }
            },
        )
    }
    BackHandler(enabled = m.stack.size > 1) { m.back() }
    when (val s = m.stack.last()) {
        Screen.Queue -> QueueScreen(m)
        is Screen.Review -> ReviewScreen(m, s.fileId)
        is Screen.MovieEdit -> MovieScreen(m, s.fileId)
        Screen.Settings -> SettingsScreen(m, installApk)
        Screen.BoxArt -> BoxArtListScreen(m)
        is Screen.BoxArtPick -> BoxArtPickScreen(m, s.key)
        is Screen.BoxAlign -> BoxAlignScreen(m, s.key)
        is Screen.BoxSpine -> BoxAlignScreen(m, s.key, spineFrom = s.id)
    }
}

/**
 * The Archive's own small derivative of a picture ("X.jpg" -> "X_thumb.jpg").
 * Cover candidates point at the full-size original — often several MB — so a
 * list of icons each downloaded a poster-sized file and sat black until the
 * editor warmed the cache. Icons load the derivative instead; if there is
 * none, CoverImage falls back to the original.
 */
fun archiveThumb(url: String): String {
    if (!url.contains("archive.org/download/")) return url
    val clean = url.substringBefore('?')
    val ext = clean.substringAfterLast('.', "").lowercase()
    if (ext !in setOf("jpg", "jpeg", "png", "webp") || clean.contains("_thumb.")) return url
    return clean.dropLast(ext.length + 1) + "_thumb.jpg"
}

/** A cover/poster picture with a loading state instead of a black box, and a plain note if it can't load. */
@Composable
fun CoverImage(url: String, modifier: Modifier = Modifier, contentScale: ContentScale = ContentScale.Crop,
               alignment: Alignment = Alignment.Center, small: Boolean = true) {
    val shown = if (small) archiveThumb(url) else url
    SubcomposeAsyncImage(model = shown, contentDescription = null, contentScale = contentScale,
        alignment = alignment, modifier = modifier.background(C.panel2),
        loading = {
            Box(Modifier.fillMaxSize().background(C.panel2), contentAlignment = Alignment.Center) {
                CircularProgressIndicator(color = C.gold, strokeWidth = 2.dp,
                    modifier = Modifier.size(22.dp))
            }
        },
        error = {
            if (shown != url) SubcomposeAsyncImage(model = url, contentDescription = null,
                contentScale = contentScale, alignment = alignment, modifier = Modifier.fillMaxSize(),
                loading = {
                    Box(Modifier.fillMaxSize().background(C.panel2), contentAlignment = Alignment.Center) {
                        CircularProgressIndicator(color = C.gold, strokeWidth = 2.dp,
                            modifier = Modifier.size(22.dp))
                    }
                },
                error = {
                    Box(Modifier.fillMaxSize().background(C.panel2), contentAlignment = Alignment.Center) {
                        Text("No picture", color = C.muted, fontSize = 11.sp)
                    }
                })
            else Box(Modifier.fillMaxSize().background(C.panel2), contentAlignment = Alignment.Center) {
                Text("No picture", color = C.muted, fontSize = 11.sp)
            }
        })
}
