package com.cumload
import android.Manifest
import android.app.Application
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.os.Environment
import android.os.StatFs
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.animation.*
import androidx.compose.animation.core.*
import androidx.compose.foundation.*
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.lazy.grid.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.*
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import coil.compose.AsyncImage
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.*

val Bg = Color(0xFF08090D); val Surf = Color(0xFF171923); val Blue = Color(0xFF6C8CFF); val Cyan = Color(0xFF5DE1FF); val Gray = Color(0xFFA4A8B5)
val Red = Color(0xFFFF6B6B)

fun fmt(b: Long) = if (b <= 0) "—" else if (b < 1_048_576) "%.0f KB".format(b / 1024.0) else "%.1f MB".format(b / 1048576.0)
fun eta(s: Long) = if (s < 0) "—" else "%d:%02d".format(s / 60, s % 60)

class MainVm(app: Application) : AndroidViewModel(app) {
    private val a = app as CumApp
    var url by mutableStateOf(""); var busy by mutableStateOf(false); var error by mutableStateOf<String?>(null)
    var media by mutableStateOf<Media?>(null); var sel by mutableIntStateOf(0); var toast by mutableStateOf<String?>(null)
    var maxPar by mutableIntStateOf(a.prefs.maxParallel); var folder by mutableStateOf(a.prefs.folder); var notify by mutableStateOf(a.prefs.notify)
    val items = a.db.dao().all().stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())
    val live = a.mgr.live

    fun analyze() {
        error = null; media = null; busy = true
        viewModelScope.launch {
            try { media = a.extractor.extract(url); sel = 0 }
            catch (e: AppError) { error = e.message } catch (e: Exception) { error = "Gagal: ${e.message}" }
            busy = false
        }
    }
    fun download() {
        val m = media ?: return
        viewModelScope.launch {
            val ok = a.mgr.enqueue(m, m.variants[sel])
            toast = if (ok) "Ditambahkan ke antrean" else "Video ini sudah ada di daftar"
            if (ok) { media = null; url = "" }
        }
    }
    fun pause(d: Dl) = viewModelScope.launch { a.mgr.pause(d.id) }
    fun resume(d: Dl) = viewModelScope.launch { a.mgr.resume(d.id) }
    fun remove(d: Dl) = viewModelScope.launch { a.mgr.remove(d) }
    fun setPar(v: Int) { maxPar = v; a.prefs.maxParallel = v; a.mgr.pump() }
    fun setFolder(v: String) { folder = v; a.prefs.folder = v }
    fun setNotify(v: Boolean) { notify = v; a.prefs.notify = v }
}

class MainActivity : ComponentActivity() {
    private val vm: MainVm by viewModels()
    override fun onCreate(s: Bundle?) {
        super.onCreate(s)
        enableEdgeToEdge()
        registerForActivityResult(androidx.activity.result.contract.ActivityResultContracts.RequestPermission()) {}.launch(Manifest.permission.POST_NOTIFICATIONS)
        (application as CumApp).mgr.recover()
        if (s == null) intent?.getStringExtra(Intent.EXTRA_TEXT)?.let { if (it.contains("status")) { vm.url = it; vm.analyze() } }
        setContent {
            MaterialTheme(colorScheme = darkColorScheme(primary = Blue, secondary = Cyan, background = Bg, surface = Surf, onSurface = Color.White, onBackground = Color.White)) { Root(vm) }
        }
    }
}

@Composable fun Glass(mod: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    val sh = RoundedCornerShape(28.dp)
    Column(
        mod.clip(sh).background(Brush.verticalGradient(listOf(Color.White.copy(.12f), Color.White.copy(.04f))))
            .border(1.dp, Brush.linearGradient(listOf(Color.White.copy(.35f), Color.White.copy(.04f))), sh).padding(16.dp),
        content = content
    )
}

@Composable fun GlowButton(text: String, icon: ImageVector?, mod: Modifier = Modifier, primary: Boolean = true, onClick: () -> Unit) {
    val hf = LocalHapticFeedback.current
    val src = remember { MutableInteractionSource() }
    val pressed by src.collectIsPressedAsState()
    val sc by animateFloatAsState(if (pressed) .94f else 1f, label = "s")
    val glow by rememberInfiniteTransition(label = "g").animateFloat(.3f, .8f, infiniteRepeatable(tween(1600), RepeatMode.Reverse), label = "a")
    val sh = RoundedCornerShape(24.dp)
    val m = if (primary) mod.scale(sc).shadow(16.dp, sh, ambientColor = Cyan.copy(glow), spotColor = Cyan.copy(glow)).clip(sh).background(Brush.horizontalGradient(listOf(Blue, Cyan)))
            else mod.scale(sc).clip(sh).background(Color.White.copy(.1f)).border(1.dp, Color.White.copy(.2f), sh)
    Row(m.clickable(src, null) { hf.performHapticFeedback(HapticFeedbackType.LongPress); onClick() }.padding(vertical = 15.dp),
        horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically) {
        val c = if (primary) Bg else Color.White
        if (icon != null) { Icon(icon, null, tint = c, modifier = Modifier.size(20.dp)); Spacer(Modifier.width(8.dp)) }
        Text(text, color = c, fontWeight = FontWeight.Bold)
    }
}

@Composable fun Ib(icon: ImageVector, tint: Color = Color.White, onClick: () -> Unit) {
    val hf = LocalHapticFeedback.current
    IconButton({ hf.performHapticFeedback(HapticFeedbackType.LongPress); onClick() }) { Icon(icon, null, tint = tint) }
}

@Composable fun Skeleton() {
    val a by rememberInfiniteTransition(label = "k").animateFloat(.05f, .2f, infiniteRepeatable(tween(900), RepeatMode.Reverse), label = "a")
    Box(Modifier.fillMaxWidth().height(72.dp).clip(RoundedCornerShape(20.dp)).background(Color.White.copy(a)))
}

@Composable fun Empty(t: String) = Box(Modifier.fillMaxWidth().padding(32.dp), contentAlignment = Alignment.Center) { Text(t, color = Gray) }

@Composable fun Root(vm: MainVm) {
    var tab by rememberSaveable { mutableIntStateOf(0) }
    Box(Modifier.fillMaxSize().background(Bg)) {
        Box(Modifier.size(320.dp).offset((-90).dp, (-70).dp).background(Brush.radialGradient(listOf(Blue.copy(.35f), Color.Transparent)), CircleShape))
        Box(Modifier.size(300.dp).align(Alignment.BottomEnd).offset(90.dp, 40.dp).background(Brush.radialGradient(listOf(Cyan.copy(.22f), Color.Transparent)), CircleShape))
        Box(Modifier.fillMaxSize().statusBarsPadding()) {
            AnimatedContent(tab, transitionSpec = { (fadeIn(tween(250)) + scaleIn(tween(250), .96f)) togetherWith fadeOut(tween(150)) }, label = "nav") {
                when (it) { 0 -> Home(vm); 1 -> Manager(vm); 2 -> Library(vm); else -> SettingsScreen(vm) }
            }
        }
        val hf = LocalHapticFeedback.current
        Glass(Modifier.align(Alignment.BottomCenter).navigationBarsPadding().padding(16.dp).fillMaxWidth()) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceAround) {
                listOf(Icons.Rounded.Home to "Home", Icons.Rounded.Download to "Manager", Icons.Rounded.VideoLibrary to "Library", Icons.Rounded.Settings to "Settings")
                    .forEachIndexed { i, (ic, l) ->
                        val c by animateColorAsState(if (tab == i) Cyan else Gray, label = "c")
                        Column(Modifier.clip(RoundedCornerShape(16.dp)).clickable { hf.performHapticFeedback(HapticFeedbackType.LongPress); tab = i }.padding(horizontal = 12.dp, vertical = 2.dp),
                            horizontalAlignment = Alignment.CenterHorizontally) {
                            Icon(ic, null, tint = c); Text(l, color = c, fontSize = 11.sp)
                        }
                    }
            }
        }
        vm.toast?.let { t ->
            LaunchedEffect(t) { delay(2200); vm.toast = null }
            Glass(Modifier.align(Alignment.TopCenter).statusBarsPadding().padding(16.dp)) { Text(t) }
        }
    }
}

@Composable fun Home(vm: MainVm) {
    val items by vm.items.collectAsState()
    val clip = LocalClipboardManager.current
    val clipLink = clip.getText()?.text?.takeIf { vm.url.isEmpty() && Regex("""(twitter|x)\.com/\w+/status/\d+""").containsMatchIn(it) }
    val active = items.filter { it.status != "DONE" }
    LazyColumn(contentPadding = PaddingValues(20.dp, 16.dp, 20.dp, 120.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
        item {
            Text("Cumload", fontSize = 34.sp, fontWeight = FontWeight.ExtraBold)
            Text("Download Without Limits.", color = Cyan)
        }
        item {
            Glass(Modifier.fillMaxWidth()) {
                OutlinedTextField(vm.url, { vm.url = it }, Modifier.fillMaxWidth(), singleLine = true, shape = RoundedCornerShape(24.dp),
                    leadingIcon = { Icon(Icons.Rounded.Link, null, tint = Cyan) }, placeholder = { Text("Tempel URL postingan Twitter/X", color = Gray) },
                    colors = OutlinedTextFieldDefaults.colors(focusedBorderColor = Cyan, unfocusedBorderColor = Color.White.copy(.15f)))
                Spacer(Modifier.height(12.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    GlowButton("Paste", Icons.Rounded.ContentPaste, Modifier.weight(1f), primary = false) {
                        clip.getText()?.text?.let { vm.url = it; vm.analyze() }
                    }
                    GlowButton("Download", Icons.Rounded.Download, Modifier.weight(1f)) { if (!vm.busy) vm.analyze() }
                }
                vm.error?.let { Spacer(Modifier.height(10.dp)); Text(it, color = Red) }
                if (vm.busy) { Spacer(Modifier.height(12.dp)); Skeleton() }
            }
        }
        if (clipLink != null) item {
            Glass(Modifier.fillMaxWidth().clickable { vm.url = clipLink; vm.analyze() }) { Text("Link terdeteksi di clipboard — ketuk untuk memakai", color = Cyan) }
        }
        vm.media?.let { m -> item { PreviewCard(vm, m) } }
        item {
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                listOf("Selesai" to items.count { it.status == "DONE" }.toString(), "Aktif" to active.count { it.status == "RUNNING" || it.status == "QUEUED" }.toString(),
                    "Total" to fmt(items.filter { it.status == "DONE" }.sumOf { it.total })).forEach { (l, v) ->
                    Glass(Modifier.weight(1f)) { Text(v, fontSize = 20.sp, fontWeight = FontWeight.Bold); Text(l, color = Gray, fontSize = 12.sp) }
                }
            }
        }
        item { Text("Unduhan aktif", fontWeight = FontWeight.Bold, fontSize = 18.sp) }
        if (active.isEmpty()) item { Empty("Belum ada unduhan aktif. Tempel link untuk memulai.") }
        items(active, key = { it.id }) { DlRow(vm, it) }
    }
}

@Composable fun PreviewCard(vm: MainVm, m: Media) {
    Glass(Modifier.fillMaxWidth()) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            AsyncImage(m.thumb, null, Modifier.size(96.dp).clip(RoundedCornerShape(20.dp)), contentScale = ContentScale.Crop)
            Spacer(Modifier.width(14.dp))
            Column {
                Text("@${m.author}", fontWeight = FontWeight.Bold)
                Text("Sumber: Twitter/X · ${eta(m.durationMs / 1000)}", color = Gray, fontSize = 13.sp)
            }
        }
        Spacer(Modifier.height(14.dp))
        Text("Pilih kualitas", color = Gray, fontSize = 13.sp)
        LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            itemsIndexed(m.variants) { i, v ->
                FilterChip(vm.sel == i, { vm.sel = i }, label = { Text((if (v.height > 0) "${v.height}p" else "Auto") + " · ${fmt(v.size)}" + if (i == 0) " ★" else "") })
            }
        }
        Spacer(Modifier.height(14.dp))
        GlowButton("Download Now", Icons.Rounded.Download, Modifier.fillMaxWidth()) { vm.download() }
    }
}

@Composable fun DlRow(vm: MainVm, d: Dl) {
    val live = vm.live.collectAsState().value[d.id]
    val p by animateFloatAsState(if (d.total > 0) (d.done.toFloat() / d.total).coerceIn(0f, 1f) else 0f, label = "p")
    Glass(Modifier.fillMaxWidth()) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            AsyncImage(d.thumb, null, Modifier.size(56.dp).clip(RoundedCornerShape(16.dp)), contentScale = ContentScale.Crop)
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text("@${d.author} · ${d.height}p", fontWeight = FontWeight.Bold)
                Text(when (d.status) { "QUEUED" -> "Menunggu antrean"; "PAUSED" -> "Dijeda"; "FAILED" -> d.error ?: "Gagal"; else -> "${fmt(d.done)} / ${fmt(d.total)}" },
                    color = if (d.status == "FAILED") Red else Gray, fontSize = 13.sp)
            }
            when (d.status) {
                "RUNNING" -> Ib(Icons.Rounded.Pause) { vm.pause(d) }
                "PAUSED", "FAILED" -> Ib(if (d.status == "FAILED") Icons.Rounded.Refresh else Icons.Rounded.PlayArrow, Cyan) { vm.resume(d) }
            }
            Ib(Icons.Rounded.Close, Gray) { vm.remove(d) }
        }
        if (d.status == "RUNNING" || d.status == "PAUSED") {
            Spacer(Modifier.height(8.dp))
            LinearProgressIndicator({ p }, Modifier.fillMaxWidth().height(8.dp).clip(CircleShape), color = Cyan, trackColor = Color.White.copy(.1f))
            Text(if (live != null) "${fmt(live.speed)}/s · sisa ${eta(live.eta)}" else "${(p * 100).toInt()}%", color = Gray, fontSize = 12.sp)
        }
    }
}

@Composable fun Manager(vm: MainVm) {
    val items by vm.items.collectAsState()
    val list = items.filter { it.status != "DONE" }
    LazyColumn(contentPadding = PaddingValues(20.dp, 16.dp, 20.dp, 120.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        item { Text("Download Manager", fontSize = 26.sp, fontWeight = FontWeight.Bold) }
        if (list.isEmpty()) item { Empty("Tidak ada proses unduhan. Mulai dari tab Home.") }
        items(list, key = { it.id }) { DlRow(vm, it) }
    }
}

@Composable fun Library(vm: MainVm) {
    val items by vm.items.collectAsState()
    val ctx = androidx.compose.ui.platform.LocalContext.current
    val done = items.filter { it.status == "DONE" && it.media != null }
    val df = remember { SimpleDateFormat("dd MMM yyyy", Locale.getDefault()) }
    Column(Modifier.padding(horizontal = 20.dp)) {
        Text("Library", fontSize = 26.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(vertical = 16.dp))
        if (done.isEmpty()) Empty("Belum ada video yang selesai diunduh.")
        LazyVerticalGrid(GridCells.Fixed(2), contentPadding = PaddingValues(bottom = 120.dp), horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            items(done, key = { it.id }) { d ->
                Glass(Modifier.fillMaxWidth()) {
                    AsyncImage(d.thumb, null, Modifier.fillMaxWidth().height(110.dp).clip(RoundedCornerShape(18.dp)), contentScale = ContentScale.Crop)
                    Text("@${d.author}", fontWeight = FontWeight.Bold, maxLines = 1, modifier = Modifier.padding(top = 8.dp))
                    Text("${d.height}p · ${fmt(d.total)}", color = Gray, fontSize = 12.sp)
                    Text(df.format(Date(d.created)), color = Gray, fontSize = 12.sp)
                    Row(horizontalArrangement = Arrangement.SpaceBetween, modifier = Modifier.fillMaxWidth()) {
                        Ib(Icons.Rounded.PlayArrow, Cyan) {
                            ctx.startActivity(Intent(Intent.ACTION_VIEW).setDataAndType(Uri.parse(d.media), "video/mp4").addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION))
                        }
                        Ib(Icons.Rounded.Share) {
                            ctx.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("video/mp4").putExtra(Intent.EXTRA_STREAM, Uri.parse(d.media)).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION), null))
                        }
                        Ib(Icons.Rounded.Delete, Red) { vm.remove(d) }
                    }
                }
            }
        }
    }
}

@Composable fun SettingsScreen(vm: MainVm) {
    val free = remember { StatFs(Environment.getExternalStorageDirectory().path).availableBytes }
    LazyColumn(contentPadding = PaddingValues(20.dp, 16.dp, 20.dp, 120.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        item { Text("Settings", fontSize = 26.sp, fontWeight = FontWeight.Bold) }
        item {
            Glass(Modifier.fillMaxWidth()) {
                Text("Download paralel: ${vm.maxPar}", fontWeight = FontWeight.Bold)
                Slider(vm.maxPar.toFloat(), { vm.setPar(it.toInt()) }, valueRange = 1f..8f, steps = 6)
            }
        }
        item {
            Glass(Modifier.fillMaxWidth()) {
                Text("Lokasi penyimpanan", fontWeight = FontWeight.Bold)
                Text("Ruang kosong: ${fmt(free)}", color = Gray, fontSize = 13.sp)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf("Movies/Cumload", "DCIM/Cumload").forEach { f -> FilterChip(vm.folder == f, { vm.setFolder(f) }, label = { Text(f) }) }
                }
            }
        }
        item {
            Glass(Modifier.fillMaxWidth()) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) { Text("Notifikasi selesai", fontWeight = FontWeight.Bold); Text("Beri tahu saat unduhan selesai", color = Gray, fontSize = 13.sp) }
                    Switch(vm.notify, { vm.setNotify(it) })
                }
            }
        }
        item {
            Glass(Modifier.fillMaxWidth()) {
                Text("Tema", fontWeight = FontWeight.Bold); Text("Gelap · Liquid Glass", color = Gray, fontSize = 13.sp)
                Spacer(Modifier.height(10.dp))
                Text("Tentang", fontWeight = FontWeight.Bold)
                Text("Cumload 1.0 — Download Without Limits.\nHanya untuk media publik. Hormati hak cipta pemilik konten dan ketentuan platform.", color = Gray, fontSize = 13.sp)
            }
        }
    }
}
