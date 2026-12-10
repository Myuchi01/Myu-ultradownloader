package com.ultra.downloader

import android.content.ContentValues
import android.content.Context
import android.os.Bundle
import android.provider.MediaStore
import android.webkit.MimeTypeMap
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.animation.core.*
import androidx.compose.foundation.*
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.List
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.*
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

// ---------- Warna ----------
private val Bg = Color(0xFFE9ECE9)
private val Ink = Color(0xFF14171A)
private val Card = Color.White
private val Sub = Color(0xFF6B7176)

// ---------- Model ----------
enum class Platform(val label: String, val hosts: List<String>) {
    TikTok("TikTok", listOf("tiktok.com")),
    Instagram("Instagram", listOf("instagram.com")),
    Pinterest("Pinterest", listOf("pinterest.", "pin.it")),
    Facebook("Facebook", listOf("facebook.com", "fb.watch", "fb.com")),
    YouTube("YouTube", listOf("youtube.com", "youtu.be"));

    companion object {
        fun detect(link: String) = values().firstOrNull { p -> p.hosts.any { link.contains(it, true) } }
    }
}

class Job(val link: String, val platform: Platform?) {
    var title by mutableStateOf(link)
    var progress by mutableStateOf(0f)
    var status by mutableStateOf("Menunggu…")
    var done by mutableStateOf(false)
    var failed by mutableStateOf(false)
}

// ---------- Downloader ----------
// Butuh server resolver yang kompatibel dengan API cobalt (POST {url} -> {status,url,filename}).
// Isi alamatnya di tab Setelan (self-host cobalt sendiri lebih stabil).
object Engine {
    fun resolve(api: String, link: String): Pair<String, String> {
        val c = URL(api).openConnection() as HttpURLConnection
        c.requestMethod = "POST"
        c.setRequestProperty("Accept", "application/json")
        c.setRequestProperty("Content-Type", "application/json")
        c.doOutput = true
        c.outputStream.use { it.write(JSONObject().put("url", link).toString().toByteArray()) }
        val stream = if (c.responseCode < 400) c.inputStream else c.errorStream
        val j = JSONObject(stream.bufferedReader().readText())
        val st = j.optString("status")
        if (st == "tunnel" || st == "redirect")
            return j.getString("url") to j.optString("filename", "ultra_${System.currentTimeMillis()}.mp4")
        error(j.optJSONObject("error")?.optString("code") ?: "Link tidak didukung")
    }

    fun save(ctx: Context, url: String, name: String, onProgress: (Float) -> Unit) {
        val ext = name.substringAfterLast('.', "mp4")
        val mime = MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext) ?: "video/mp4"
        val values = ContentValues().apply {
            put(MediaStore.Downloads.DISPLAY_NAME, name)
            put(MediaStore.Downloads.MIME_TYPE, mime)
            put(MediaStore.Downloads.RELATIVE_PATH, "Download/UltraDownloader")
        }
        val uri = ctx.contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)!!
        val c = URL(url).openConnection() as HttpURLConnection
        val total = c.contentLengthLong
        var read = 0L
        c.inputStream.use { input ->
            ctx.contentResolver.openOutputStream(uri)!!.use { out ->
                val buf = ByteArray(32 * 1024)
                while (true) {
                    val n = input.read(buf); if (n < 0) break
                    out.write(buf, 0, n); read += n
                    if (total > 0) onProgress(read.toFloat() / total)
                }
            }
        }
    }
}

// ---------- Activity ----------
class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent { MaterialTheme { App() } }
    }
}

@Composable
fun App() {
    val ctx = LocalContext.current
    val prefs = remember { ctx.getSharedPreferences("ultra", Context.MODE_PRIVATE) }
    var api by remember { mutableStateOf(prefs.getString("api", "") ?: "") }
    val jobs = remember { mutableStateListOf<Job>() }
    val scope = rememberCoroutineScope()
    var tab by remember { mutableStateOf(0) }

    fun start(link: String) {
        val job = Job(link.trim(), Platform.detect(link))
        jobs.add(0, job)
        scope.launch(Dispatchers.IO) {
            try {
                require(api.isNotBlank()) { "Isi alamat server dulu di Setelan" }
                job.status = "Mengambil link…"
                val (url, name) = Engine.resolve(api, job.link)
                job.title = name; job.status = "Mengunduh…"
                Engine.save(ctx, url, name) { job.progress = it }
                job.progress = 1f; job.status = "Selesai • Download/UltraDownloader"; job.done = true
            } catch (e: Exception) {
                job.failed = true; job.status = e.message ?: "Gagal"
            }
        }
    }

    Box(Modifier.fillMaxSize().background(Bg).statusBarsPadding()) {
        Column(Modifier.fillMaxSize()) {
            Header(if (tab == 0) "Beranda" else if (tab == 1) "Riwayat" else "Setelan")
            when (tab) {
                0 -> Home(jobs, ::start)
                1 -> History(jobs)
                else -> Settings(api) { api = it; prefs.edit().putString("api", it).apply() }
            }
        }
        val active = jobs.firstOrNull { !it.done && !it.failed }
        Column(Modifier.align(Alignment.BottomCenter).navigationBarsPadding().padding(16.dp)) {
            if (active != null) { MiniBar(active); Spacer(Modifier.height(12.dp)) }
            NavPill(tab) { tab = it }
        }
    }
}

@Composable
fun Header(title: String) {
    Box(Modifier.fillMaxWidth().padding(vertical = 18.dp), contentAlignment = Alignment.Center) {
        Text(title, fontSize = 22.sp, fontWeight = FontWeight.Medium, color = Ink)
    }
    HorizontalDivider(color = Color(0x14000000))
}

@Composable
fun Home(jobs: List<Job>, onDownload: (String) -> Unit) {
    val clip = LocalClipboardManager.current
    var link by remember { mutableStateOf("") }
    val detected = Platform.detect(link)
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(20.dp, 16.dp, 20.dp, 220.dp)) {
        item {
            Text("Tempel link dari", color = Sub, fontSize = 16.sp)
            Text("Platform favorit", fontSize = 34.sp, fontWeight = FontWeight.Bold, color = Ink)
            Spacer(Modifier.height(18.dp))
            LazyRow(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                items(Platform.values().toList()) { p ->
                    val sel = p == detected
                    Bubble(Modifier.height(84.dp).width(124.dp), if (sel) Ink else Card, onClick = {}) {
                        Column(Modifier.padding(16.dp).fillMaxSize(), verticalArrangement = Arrangement.Bottom) {
                            Text(p.label, fontSize = 18.sp, fontWeight = FontWeight.SemiBold, color = if (sel) Color.White else Ink)
                            Text(if (sel) "Terdeteksi" else "Siap", fontSize = 13.sp, color = if (sel) Color(0xFFBBBBBB) else Sub)
                        }
                    }
                }
            }
            Spacer(Modifier.height(16.dp))
            Box(Modifier.fillMaxWidth().shadow(2.dp, RoundedCornerShape(32.dp)).clip(RoundedCornerShape(32.dp)).background(Card).padding(20.dp)) {
                Column {
                    Box(Modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp)).background(Bg).padding(16.dp)) {
                        if (link.isEmpty()) Text("https://…", color = Sub, fontSize = 16.sp)
                        BasicTextField(link, { link = it }, textStyle = androidx.compose.ui.text.TextStyle(fontSize = 16.sp, color = Ink),
                            cursorBrush = SolidColor(Ink), modifier = Modifier.fillMaxWidth(), maxLines = 3)
                    }
                    Spacer(Modifier.height(14.dp))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Pill("Tempel", Card, Ink, Modifier.border(1.dp, Color(0x22000000), CircleShape)) {
                            clip.getText()?.text?.let { link = it }
                        }
                        Spacer(Modifier.weight(1f))
                        Bubble(Modifier.size(56.dp), Ink, CircleShape, onClick = {
                            if (link.isNotBlank()) { onDownload(link); link = "" }
                        }) { Icon(Icons.Rounded.KeyboardArrowDown, null, tint = Color.White, modifier = Modifier.padding(12.dp).fillMaxSize()) }
                    }
                }
            }
            Spacer(Modifier.height(22.dp))
            if (jobs.isNotEmpty()) Text("Terbaru", fontSize = 20.sp, fontWeight = FontWeight.Bold, color = Ink)
        }
        items(jobs.take(5)) { JobRow(it) }
    }
}

@Composable
fun History(jobs: List<Job>) = LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(20.dp, 16.dp, 20.dp, 200.dp)) {
    items(jobs) { JobRow(it) }
}

@Composable
fun JobRow(j: Job) {
    Row(Modifier.fillMaxWidth().padding(vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(52.dp).clip(RoundedCornerShape(14.dp)).background(if (j.failed) Color(0xFFFFE3E0) else Card), contentAlignment = Alignment.Center) {
            Text((j.platform?.label ?: "?").take(2), fontWeight = FontWeight.Bold, color = Ink)
        }
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            Text(j.title, fontSize = 17.sp, fontWeight = FontWeight.SemiBold, color = Ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(j.status, fontSize = 13.sp, color = if (j.failed) Color(0xFFC62828) else Sub, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        if (j.done) Icon(Icons.Rounded.Check, null, tint = Ink)
    }
}

@Composable
fun MiniBar(j: Job) {
    Column(Modifier.fillMaxWidth().shadow(8.dp, RoundedCornerShape(32.dp)).clip(RoundedCornerShape(32.dp)).background(Card).padding(horizontal = 20.dp, vertical = 14.dp)) {
        Text(j.title, fontWeight = FontWeight.SemiBold, color = Ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Text(j.status, fontSize = 13.sp, color = Sub)
        Spacer(Modifier.height(8.dp))
        LinearProgressIndicator({ j.progress }, Modifier.fillMaxWidth().height(4.dp).clip(CircleShape), color = Ink, trackColor = Bg)
    }
}

@Composable
fun NavPill(sel: Int, onSel: (Int) -> Unit) {
    val items = listOf("Beranda" to Icons.Rounded.Home, "Riwayat" to Icons.AutoMirrored.Rounded.List, "Setelan" to Icons.Rounded.Settings)
    Row(Modifier.fillMaxWidth().shadow(8.dp, CircleShape).clip(CircleShape).background(Card).padding(8.dp)) {
        items.forEachIndexed { i, (label, icon) ->
            val on = i == sel
            Column(Modifier.weight(1f).clip(CircleShape).background(if (on) Bg else Color.Transparent)
                .clickable(remember { MutableInteractionSource() }, null) { onSel(i) }.padding(vertical = 10.dp),
                horizontalAlignment = Alignment.CenterHorizontally) {
                Icon(icon, null, tint = Ink, modifier = Modifier.size(26.dp))
                Text(label, fontSize = 13.sp, color = Ink, fontWeight = if (on) FontWeight.SemiBold else FontWeight.Normal)
            }
        }
    }
}

@Composable
fun Settings(api: String, onChange: (String) -> Unit) = Column(Modifier.padding(20.dp)) {
    Text("Alamat server resolver", fontSize = 20.sp, fontWeight = FontWeight.Bold, color = Ink)
    Text("Server kompatibel API cobalt (POST JSON {url}).", color = Sub, fontSize = 14.sp)
    Spacer(Modifier.height(14.dp))
    Box(Modifier.fillMaxWidth().clip(RoundedCornerShape(24.dp)).background(Card).padding(18.dp)) {
        if (api.isEmpty()) Text("https://server-kamu.com/", color = Sub)
        BasicTextField(api, onChange, singleLine = true, cursorBrush = SolidColor(Ink),
            textStyle = androidx.compose.ui.text.TextStyle(fontSize = 16.sp, color = Ink), modifier = Modifier.fillMaxWidth())
    }
}

// ---------- Komponen bubble (ringan: cuma animasi scale pegas saat ditekan) ----------
@Composable
fun Bubble(modifier: Modifier, color: Color, shape: androidx.compose.ui.graphics.Shape = RoundedCornerShape(28.dp),
           onClick: () -> Unit, content: @Composable () -> Unit) {
    val src = remember { MutableInteractionSource() }
    val pressed by src.collectIsPressedAsState()
    val s by animateFloatAsState(if (pressed) 0.94f else 1f, spring(Spring.DampingRatioMediumBouncy, Spring.StiffnessMedium), label = "b")
    Box(modifier.scale(s).shadow(2.dp, shape).clip(shape).background(color).clickable(src, null, onClick = onClick)) { content() }
}

@Composable
fun Pill(text: String, bg: Color, fg: Color, modifier: Modifier = Modifier, onClick: () -> Unit) =
    Bubble(modifier.height(44.dp), bg, CircleShape, onClick) {
        Text(text, color = fg, fontWeight = FontWeight.Medium, modifier = Modifier.padding(horizontal = 22.dp, vertical = 11.dp))
    }
