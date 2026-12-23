@file:OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class, androidx.compose.ui.ExperimentalComposeUiApi::class)

import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.foundation.BorderStroke
import androidx.compose.ui.input.pointer.isCtrlPressed
import androidx.compose.ui.input.pointer.isSecondaryPressed
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.unit.DpOffset
import androidx.compose.foundation.DarkDefaultContextMenuRepresentation
import androidx.compose.foundation.LocalContextMenuRepresentation
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.ui.input.key.*
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.toComposeImageBitmap
import androidx.compose.foundation.ContextMenuItem
import androidx.compose.foundation.ContextMenuArea
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.foundation.PointerMatcher
import androidx.compose.foundation.onClick
import androidx.compose.animation.animateContentSize
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.input.pointer.PointerButton
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.animation.*
import androidx.compose.animation.core.*
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.application
import androidx.compose.ui.window.rememberWindowState
import kotlin.system.exitProcess

private val pal get() = (if (Library.neon) NEON_PALETTES else PALETTES)[Library.theme]
private val btn get() = if (Library.button < 0) pal.accent
    else if (Library.neon) NEON_BUTTONS[Library.button] else if (Library.button < 6) PALETTES[Library.button].accent
    else if (Library.button == 6) Color.White else Color.Black
/** Інший відтінок того самого кольору, щоб назва не зливалася з фоном. */
private fun activeFill() = lerp(live, if (live.luminance() > 0.35f) Color.Black else Color.White, 0.72f)
private val DOTS get() = PALETTES.take(6).map { it.accent } + Color.White + Color.Black
private val live get() = DOTS[Library.bright.coerceIn(0, 7)]
private const val VIDEOS = "Відео"
private const val HOME = ""
private const val ALL = "*"
private const val SETTINGS = "?"
private const val FAV = "Улюблене"
private const val NET = "net"
private const val NOW = "now"
private const val CHARTS = "charts"

object Nav {
    var screen by mutableStateOf(HOME)
        private set
    private val history = mutableListOf<String>()
    fun go(s: String) { if (s != screen) { history.add(screen); screen = s } }
    fun back() { screen = history.removeLastOrNull() ?: HOME }
}

private const val FIND = "find"

private fun clock(sec: Int) = if (sec <= 0) "" else "%d:%02d".format(sec / 60, sec % 60)

fun main() {
    javax.swing.UIManager.setLookAndFeel(javax.swing.UIManager.getSystemLookAndFeelClassName())
    darkDialogs()
    mediaKeys()
    java.awt.Toolkit.getDefaultToolkit().addAWTEventListener({ e ->
        if (e is java.awt.event.MouseEvent && e.id == java.awt.event.MouseEvent.MOUSE_PRESSED && e.button == 4) Nav.back()
    }, java.awt.AWTEvent.MOUSE_EVENT_MASK)
    Library.scan()
    application {
        Window(
            onCloseRequest = { exitProcess(0) },
            title = "Maxann",
            icon = painterResource("fox.png"),
            state = rememberWindowState(size = DpSize(1000.dp, 700.dp)),
            onPreviewKeyEvent = {
                val back = it.type == KeyEventType.KeyDown && (it.key == Key.Escape || it.isAltPressed && it.key == Key.DirectionLeft)
                if (back) Nav.back()
                back
            },
        ) {
            LaunchedEffect(Unit) { darkTitle(window) }
            CompositionLocalProvider(LocalContextMenuRepresentation provides DarkDefaultContextMenuRepresentation) { App() }
        }
    }
}

@Composable
fun App() {
    var ask by remember { mutableStateOf<Pair<String, (String) -> Unit>?>(null) }
    var lastSearchClick by remember { mutableStateOf(0L) }
    val onAsk: (Pair<String, (String) -> Unit>) -> Unit = { ask = it }
    MaterialTheme(colorScheme = darkColorScheme(primary = btn, onPrimary = if (btn.luminance() > 0.4f) Color.Black else Color.White, surface = pal.card, onSurface = pal.text, onSurfaceVariant = pal.muted)) {
        Row(Modifier.fillMaxSize().background(pal.bg)) {
            Box(Modifier.weight(1f).fillMaxHeight()) { key(Nav.screen) { Screen(Nav.screen, onAsk) } }
            PlayerBar(
                onSettings = { Nav.go(SETTINGS) },
                onSearch = {
                    val now = System.currentTimeMillis()
                    if (now - lastSearchClick < 400) Engine.reset()
                    lastSearchClick = now
                    Nav.go(NET)
                },
                onNow = { if (Player.current != null) Nav.go(NOW) },
                onNew = { ask = "Нова добірка" to { n -> if (n !in Library.lists) Library.setList(n, emptyList()) } },
            )
        }
        ask?.let { (title, done) ->
            var text by remember(title) { mutableStateOf("") }
            AlertDialog(
                onDismissRequest = { ask = null },
                title = { Text(title) },
                text = { OutlinedTextField(text, { text = it }, singleLine = true) },
                confirmButton = { TextButton({ ask = null; if (text.isNotBlank()) done(text.trim()) }) { Text("Готово") } },
            )
        }
    }
}

@Composable
private fun Screen(s: String, ask: (Pair<String, (String) -> Unit>) -> Unit) {
    // лише прозорість: без перерахунку розмірів під час переходу
    val fade = remember { Animatable(0f) }
    LaunchedEffect(Unit) { fade.animateTo(1f, tween(120)) }
    val list = rememberLazyListState()
    var filter by remember { mutableStateOf("") }
    var picked by remember { mutableStateOf(setOf<String>()) }
    var pickedMenu by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        if (s == NOW) list.scrollToItem(Player.queue.indexOfFirst { it.id == Player.current?.id }.coerceAtLeast(0))
    }
    LazyColumn(Modifier.fillMaxSize().graphicsLayer { alpha = fade.value }.padding(horizontal = 16.dp), list, verticalArrangement = Arrangement.spacedBy(10.dp)) {
        item {
            Row(Modifier.padding(top = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                if (s != HOME) Btn(Icons.Filled.ArrowBack) { Nav.back() }
                val title = when (s) { HOME -> "Maxann"; ALL -> "Вся музика"; SETTINGS -> "Налаштування"; NET -> "Пошук"; NOW -> "Зараз грає"; CHARTS -> "Чарти"; FIND -> "Мої пісні"; else -> s }
                Text(title, Modifier.weight(1f), color = pal.text, fontSize = 24.sp)
                val chosen = Library.tracks.filter { it.id in picked }
                if (chosen.isNotEmpty()) Box {
                    Btn(Icons.Filled.MoreVert) { pickedMenu = true }
                    if (pickedMenu) TrackMenu(IntOffset.Zero, chosen, s, ask) { pickedMenu = false }
                }
                if (s != FAV && s in Library.lists) Box {
                    var deleting by remember { mutableStateOf(false) }
                    Btn(Icons.Filled.Delete, DANGER) { deleting = true }
                    if (deleting) CursorMenu(IntOffset.Zero, { deleting = false }) {
                        fun remove(withSongs: Boolean) { deleting = false; Nav.back(); Library.removeList(s, withSongs) }
                        if (s in Library.youtube) MenuItem("Видалити назавжди", DANGER) { remove(true) }
                        else {
                            MenuItem("Видалити з піснями", DANGER) { remove(true) }
                            MenuItem("Видалити без пісень") { remove(false) }
                        }
                    }
                }
                if (s == ALL || s == VIDEOS || s == FAV || s in Library.lists) Btn(Icons.Filled.Shuffle, if (Player.shuffle) btn else pal.muted) { Player.shuffle = !Player.shuffle }
            }
        }
        when (s) {
            HOME -> {
                item { Folder("Вся музика", Library.tracks.count { !it.video && it.own.isEmpty() }) { Nav.go(ALL) } }
                item { Folder(VIDEOS, Library.tracks.count { it.video }) { Nav.go(VIDEOS) } }
                item { Folder(FAV, Library.lists[FAV]?.size ?: 0) { Nav.go(FAV) } }
                item { Folder("Чарти", null) { Nav.go(CHARTS); if (Engine.charts.items.isEmpty()) Engine.load(Engine.charts) } }
                items(Library.lists.keys.filter { it != FAV }) { n -> Folder(n, Library.lists[n]?.size ?: 0) { Nav.go(n) } }
            }
            SETTINGS -> item { Settings() }
            NOW -> items(Player.queue) { t -> Song(t, Player.queue, ALL, ask) }
            FIND -> {
                item { Pill(filter, { filter = it }) {} }
                val found = Library.tracks.filter { filter.isNotBlank() && it.title.contains(filter.trim(), true) }
                items(found, key = { it.id }) { t -> Song(t, found, ALL, ask) }
            }
            CHARTS -> {
                item { Pill(Engine.charts.query, { Engine.charts.query = it }) { Engine.load(Engine.charts) } }
                feed(Engine.charts)
            }
            NET -> {
                item { SearchFields() }
                val video = Engine.videoMode
                val active = if (video) Engine.videos else Engine.songs
                if (active.items.isEmpty() && active.status.isEmpty() && Engine.recent.isNotEmpty()) {
                    items(Engine.recent.groupBy { it.group }.toList(), key = { it.first }) { (group, songs) ->
                        Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp)).background(pal.card2.copy(alpha = 0.55f)).padding(10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            if (group.startsWith("yt-") || songs.all { it.trackId != null || it.error != null } && songs.count { it.trackId != null } > 1) BatchHeader(group, songs, ask)
                            songs.forEach { key(it.key) { BatchRow(it, ask) } }
                        }
                    }
                }
                feed(active)
            }
            else -> {
                val shown = if (s == ALL) Library.tracks.filter { !it.video && it.own.isEmpty() }
                else if (s == VIDEOS) Library.tracks.filter { it.video }
                else Library.lists[s].orEmpty().asReversed().mapNotNull { id -> Library.tracks.find { it.id == id } }
                items(shown, key = { it.id }) { t ->
                    Song(t, shown, s, ask, t.id in picked) { picked = if (t.id in picked) picked - t.id else picked + t.id }
                }
            }
        }
    }
}

private fun LazyListScope.feed(f: Feed) {
    if (f.status.isNotEmpty()) item { Text(f.status, color = pal.muted) }
    items(f.items) { found ->
        Column {
            FoundRow(found, f.video, "${f.cmd}-${f.request}")
            if (f.video && Engine.probed == found.url) Qualities()
        }
    }
    // з'являється на екрані лише внизу списку, тоді й підвантажує далі
    if (f.items.isNotEmpty() && !f.end) item(key = "more") {
        LaunchedEffect(f.items.size) { Engine.more(f) }
        LinearProgressIndicator(Modifier.fillMaxWidth())
    }
}

private val thumbs = java.util.concurrent.ConcurrentHashMap<String, ImageBitmap>()

@Composable
private fun Thumb(id: String, width: Int = 160, height: Int = 90) {
    val image by produceState(thumbs[id], id) {
        if (value == null) value = withContext(Dispatchers.IO) {
            runCatching { javax.imageio.ImageIO.read(java.net.URL("https://i.ytimg.com/vi/$id/mqdefault.jpg")).toComposeImageBitmap() }.getOrNull()
        }?.also { thumbs[id] = it }
    }
    Box(Modifier.size(width.dp, height.dp).clip(RoundedCornerShape(12.dp)).background(pal.card2)) {
        image?.let { Image(it, null, Modifier.fillMaxSize()) }
    }
}

@Composable
private fun FoundRow(f: Found, video: Boolean, group: String) {
    val loading = Engine.recent.firstOrNull { it.source == (if (video) f.url else f.id) && it.trackId == null && it.error == null && !it.done }
    Column(Modifier.clip(RoundedCornerShape(12.dp)).background(pal.card)) {
    Row(
        Modifier.fillMaxWidth()
            .clickable { if (video) Engine.probe(f.url) else Engine.preview(f) }.padding(horizontal = 12.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        if (video) Thumb(f.id)
        Column(Modifier.weight(1f)) {
            Text(f.title, color = if (Player.current?.id == f.id) live else pal.text, maxLines = 2, overflow = TextOverflow.Ellipsis)
            if (video) Text(f.channel, color = pal.muted, fontSize = 12.sp)
        }
        Text(clock(f.duration), color = pal.muted, fontSize = 12.sp)
        if (!video) {
            if (Engine.preparing == f.id) CircularProgressIndicator(Modifier.size(20.dp))
            if (Library.tracks.any { it.id == f.id }) Icon(Icons.Filled.Check, null, tint = btn)
            else Btn(Icons.Filled.Download) { Engine.download(f, group) }
        }
    }
    if (loading != null) Box(Modifier.padding(horizontal = 12.dp, vertical = 6.dp)) { Bar(loading.percent / 100f) }
    }
}

@Composable
private fun Qualities() {
    Column(Modifier.padding(top = 6.dp)) {
        if (Engine.heights.isEmpty()) Text(Engine.videoMessage, color = pal.muted)
        Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), Arrangement.SpaceBetween) {
            Engine.heights.forEach { h ->
                OutlinedButton(
                    { (if (Library.askVideo) pickFolder(Library.videoDir) else Library.videoDir)?.let { Engine.video(h, it) } },
                    Modifier.size(56.dp), shape = CircleShape, contentPadding = PaddingValues(0.dp),
                    border = BorderStroke(1.5.dp, pal.accent), colors = ButtonDefaults.outlinedButtonColors(contentColor = pal.text),
                ) { Text("${h}p", fontSize = 11.sp, maxLines = 1) }
            }
        }
    }
}

@Composable
private fun Song(t: Track, queue: List<Track>, screen: String, ask: (Pair<String, (String) -> Unit>) -> Unit, selected: Boolean = false, select: (() -> Unit)? = null) {
    val active = Player.current?.id == t.id
    val color by animateColorAsState(if (active) live else pal.text)
    var menu by remember { mutableStateOf(false) }
    var at by remember { mutableStateOf(IntOffset.Zero) }
    val userList = screen in Library.lists && screen != FAV
    val window = LocalWindowInfo.current
    Box(
        Modifier.border(2.dp, if (selected) pal.accent else Color.Transparent, RoundedCornerShape(12.dp)).pointerInput(t.id) {
            awaitPointerEventScope {
                while (true) {
                    val e = awaitPointerEvent()
                    if (e.type == PointerEventType.Press && e.buttons.isSecondaryPressed) {
                        val p = e.changes.first().position
                        at = IntOffset(p.x.toInt(), p.y.toInt())
                        menu = true
                    }
                }
            }
        },
    ) {
        Card(
            {
                if (select != null && window.keyboardModifiers.isCtrlPressed) select()
                else if (!t.video || (t.asSong && userList)) Player.play(t, queue) else java.awt.Desktop.getDesktop().open(File(t.file))
            },
            icon = if (t.video) Icons.Filled.Videocam else Icons.Filled.MusicNote,
            thumb = if (t.video) t.thumb else "",
            fill = if (active) activeFill() else pal.card,
        ) {
            Text(t.title, Modifier.weight(1f), color = color, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (active && Player.playing) Equalizer()
            if (t.video && t.asSong) Icon(Icons.Filled.MusicNote, null, Modifier.size(16.dp), tint = btn)
            if (t.id in Library.lists[FAV].orEmpty()) Icon(Icons.Filled.Favorite, null, Modifier.size(16.dp), tint = DANGER)
            Text(clock(Durations.of(t.audio)), color = pal.muted, fontSize = 12.sp)
        }
        if (menu) TrackMenu(at, listOf(t), screen, ask) { menu = false }
    }
}

@Composable
private fun Pill(value: String, change: (String) -> Unit, fill: Color = pal.card2, modifier: Modifier = Modifier, trailing: (@Composable () -> Unit)? = null, leading: (@Composable () -> Unit)? = null, go: () -> Unit) {
    TextField(
        value, change, modifier.fillMaxWidth(), singleLine = true, shape = RoundedCornerShape(28.dp), trailingIcon = trailing, leadingIcon = leading,
        colors = TextFieldDefaults.colors(focusedContainerColor = fill, unfocusedContainerColor = fill,
            focusedIndicatorColor = Color.Transparent, unfocusedIndicatorColor = Color.Transparent),
        keyboardActions = KeyboardActions(onSearch = { go() }),
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
    )
}

@Composable
private fun SearchFields() {
    val video = Engine.videoMode
    val fill by animateColorAsState(if (video) btn.copy(alpha = 0.35f) else pal.card2)
    fun photos(files: List<File>) {
        if (files.isEmpty()) return
        if (video) Engine.videoPhoto(files.first()) else Engine.batch(files.take(10))
    }
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Pill(
            if (video) Engine.videoUrl else Engine.songs.query,
            { Engine.type(it) }, fill, Modifier.pasteImage { photos(listOf(it)) },
            leading = {
                Box(Modifier.pointerHoverIcon(PointerIcon.Default, overrideDescendants = true)) {
                    Btn(Icons.Filled.Search, pal.muted) { Engine.enter() }
                }
            },
            trailing = {
                Row(Modifier.padding(end = 8.dp).pointerHoverIcon(PointerIcon.Default, overrideDescendants = true), horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
                    Btn(Icons.Filled.Close, pal.muted) { Engine.clearField() }
                    Btn(Icons.Filled.Image, pal.muted) { photos(pickPhotos()) }
                    Btn(Icons.Filled.Videocam, if (video) Color(0xFFFF1F1F) else btn) { Engine.toggleVideo() }
                }
            },
        ) { Engine.enter() }
        if (video && Engine.videos.items.none { it.url == Engine.probed } && (Engine.videoMessage.isNotEmpty() || Engine.heights.isNotEmpty())) {
            if (Engine.heights.isNotEmpty()) Text(Engine.videoMessage, color = pal.muted)
            Qualities()
        }
        if (Gemini.message.isNotEmpty()) Text(Gemini.message, color = live)
    }
}

@Composable
private fun BatchRow(item: BatchItem, ask: (Pair<String, (String) -> Unit>) -> Unit) {
    val track = Library.tracks.find { it.id == item.trackId }
    if (track != null) {
        Song(track, Engine.recent.mapNotNull { b -> Library.tracks.find { it.id == b.trackId } }, ALL, ask)
        return
    }
    val color = if (item.error != null) Color(0xFFE5484D) else pal.muted
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(pal.card).padding(12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(item.title, Modifier.weight(1f), color = color, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (item.done) Icon(Icons.Filled.Check, null, tint = btn)
            if (item.error != null) Btn(Icons.Filled.Delete, color) { Engine.removeRecent(item.key) }
        }
        if (item.error == null) if (item.trackId == null) {
            Text(if (item.done) "Завантажено" else "Завантаження ${item.percent}%", color = pal.muted, fontSize = 12.sp)
            if (!item.done) Bar(item.percent / 100f)
        }
    }
}

@Composable
private fun Btn(icon: ImageVector, tint: Color = btn, onClick: () -> Unit) {
    IconButton(onClick) { Icon(icon, null, tint = tint) }
}


@Composable
private fun Card(onClick: () -> Unit, icon: ImageVector = Icons.Filled.MusicNote, small: Boolean = true, thumb: String = "", fill: Color = pal.card, content: @Composable RowScope.() -> Unit) {
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(if (small) 12.dp else 20.dp)).background(fill)
            .clickable(onClick = onClick).padding(horizontal = 12.dp, vertical = if (small) 4.dp else 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        if (thumb.isNotEmpty()) Thumb(thumb, 96, 54) else Box(Modifier.size(if (small) 28.dp else 48.dp).clip(RoundedCornerShape(if (small) 8.dp else 14.dp)).background(pal.card2), contentAlignment = Alignment.Center) {
            Icon(icon, null, Modifier.size(if (small) 16.dp else 24.dp), tint = btn)
        }
        content()
    }
}


@Composable
private fun Folder(name: String, count: Int?, open: () -> Unit) = Card(open, small = false, icon = when (name) {
    "Вся музика" -> Icons.Filled.LibraryMusic
    FAV -> Icons.Filled.Favorite
    "Чарти" -> Icons.Filled.TrendingUp
    else -> Icons.Filled.QueueMusic
}) {
    Text(name, Modifier.weight(1f), color = pal.text)
    if (count != null) Text("$count", color = pal.muted)
}


@Composable
private fun Equalizer() {
    val anim = rememberInfiniteTransition()
    val bars = listOf(500, 700, 600).map { ms ->
        anim.animateFloat(0.2f, 1f, infiniteRepeatable(tween(ms), RepeatMode.Reverse))
    }
    val color = Color(0xFF00FFE1)
    Canvas(Modifier.size(13.dp, 18.dp)) {
        val w = 3.dp.toPx()
        bars.forEachIndexed { i, v ->
            val h = size.height * v.value
            drawRect(color, Offset(i * (w + 2.dp.toPx()), size.height - h), Size(w, h))
        }
    }
}


@Composable
private fun Dots(title: String, colors: List<Color>, chosen: Int, pick: (Int) -> Unit) {
    Column {
        Text(title, color = pal.muted)
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.padding(top = 8.dp)) {
            colors.forEachIndexed { i, c -> Box(Modifier.size(44.dp).border(2.dp, if (i == chosen) pal.text else Color.Transparent, CircleShape).padding(5.dp).clip(CircleShape).background(c).clickable { pick(i) }) }
        }
    }
}


@Composable
private fun Bar(value: Float, modifier: Modifier = Modifier, onChange: ((Float) -> Unit)? = null, onDone: () -> Unit = {}) {
    val color = btn
    val track = pal.card2
    val change by rememberUpdatedState(onChange)
    val input = if (onChange == null) Modifier else Modifier.pointerInput(Unit) {
        awaitEachGesture {
            var p = awaitFirstDown()
            while (p.pressed) {
                change?.invoke((p.position.x / size.width).coerceIn(0f, 1f))
                p.consume()
                p = awaitPointerEvent().changes.firstOrNull { it.id == p.id } ?: break
            }
            onDone()
        }
    }
    Canvas(modifier.fillMaxWidth().height(if (onChange == null) 6.dp else 28.dp).then(input)) {
        val h = 6.dp.toPx()
        val y = (size.height - h) / 2
        val x = size.width * value.coerceIn(0f, 1f)
        val round = CornerRadius(h / 2)
        drawRoundRect(track, Offset(0f, y), Size(size.width, h), round)
        drawRoundRect(color, Offset(0f, y), Size(x, h), round)
        if (onChange != null) {
            val w = 4.dp.toPx()
            drawRoundRect(color, Offset((x - w / 2).coerceIn(0f, size.width - w), 2.dp.toPx()), Size(w, size.height - 4.dp.toPx()), CornerRadius(w / 2))
        }
    }
}


@Composable
private fun Seek() {
    Bar(Player.position, onChange = { Player.seek(it) })
}


@Composable
private fun Section(title: String, content: @Composable ColumnScope.() -> Unit) {
    var open by remember { mutableStateOf(false) }
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(pal.card).animateContentSize()) {
        Row(Modifier.fillMaxWidth().clickable { open = !open }.padding(16.dp), Arrangement.SpaceBetween) {
            Text(title, color = pal.text)
            Icon(if (open) Icons.Filled.ExpandLess else Icons.Filled.ExpandMore, null, tint = btn)
        }
        if (open) Column(Modifier.padding(start = 16.dp, end = 16.dp, bottom = 16.dp), verticalArrangement = Arrangement.spacedBy(10.dp), content = content)
    }
}


@Composable
private fun Settings() {
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Section("Колір") {
            Dots("Тема", DOTS, Library.theme) { Library.theme = it; Library.save() }
            Dots("Кнопки", DOTS, (if (Library.button < 0) Library.theme else Library.button)) { Library.button = it; Library.save() }
            Dots("Активна пісня", DOTS, Library.bright) { Library.bright = it; Library.save() }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Неон", Modifier.weight(1f), color = pal.text)
                Switch(Library.neon, { Library.neon = it; Library.save() })
            }
        }
        Section("Папка завантажень") {
            Text("Папка для пісень", color = pal.text)
            Text(Library.dir.path, color = pal.muted)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button({ pickFolder(Library.dir)?.let { Library.dir = it; Library.save(); Library.scan() } }) { Text("Папка за замовчуванням") }
                Button({ Library.scan() }) { Text("Сканувати") }
            }
            Text("Папка для відео", color = pal.text)
            Text(Library.videoDir.path, color = pal.muted)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                Button({ pickFolder(Library.videoDir)?.let { Library.videoDir = it; Library.save() } }) { Text("Папка за замовчуванням") }
                Button({ Library.scanVideos() }) { Text("Сканувати") }
                Checkbox(Library.askVideo, { Library.askVideo = it; Library.save() })
                Text("Запитувати", color = pal.text)
            }
        }
        Section("Ключ Gemini") {
            var key by remember { mutableStateOf(Gemini.key) }
            var saved by remember { mutableStateOf(false) }
            OutlinedTextField(key, { key = it; saved = false }, Modifier.fillMaxWidth(), singleLine = true, visualTransformation = PasswordVisualTransformation())
            Button({ Gemini.saveKey(key); saved = true }) { Text(if (saved) "Збережено ✓" else "Зберегти") }
        }
        Section("Оновлення") {
            Button({ Engine.update() }) { Text("Оновити yt-dlp") }
            Text(Engine.updateMessage, color = pal.muted)
        }
    }
}

@Composable
private fun BatchHeader(group: String, songs: List<BatchItem>, ask: (Pair<String, (String) -> Unit>) -> Unit) {
    val done = songs.mapNotNull { item -> Library.tracks.find { it.id == item.trackId } }
    var menu by remember { mutableStateOf(false) }
    var sure by remember { mutableStateOf(false) }
    val yt = if (group.startsWith("yt-")) group.removePrefix("yt-") else null
    if (yt != null) Text(yt, color = pal.text, fontSize = 18.sp)
    if (done.size > 1) Row(verticalAlignment = Alignment.CenterVertically) {
        if (yt == null) Box {
            Btn(Icons.Filled.PlaylistAdd) { menu = true }
            DropdownMenu(menu, { menu = false }) {
                val ids = done.map { it.id }
                (listOf(FAV) + Library.lists.keys.filter { it != FAV && it !in Library.youtube }.sorted()).forEach { n ->
                    DropdownMenuItem({ Text(n) }, { menu = false; Library.addTo(n, ids) })
                }
                DropdownMenuItem({ Text("＋ Нова добірка") }, { menu = false; ask("Нова добірка" to { n -> Library.addTo(n, ids) }) })
            }
        }
        Btn(Icons.Filled.ContentCopy) { copyFiles(done.map { File(it.file) }) }
        Btn(if (sure) Icons.Filled.DeleteForever else Icons.Filled.Delete, DANGER) {
            if (!sure) sure = true else {
                if (yt != null) Library.removeList(yt, true) else {
                    if (done.any { it.id == Player.current?.id }) Player.stop()
                    done.forEach(Library::delete)
                }
                Engine.clearGroup(group)
            }
        }
    }
}

@Composable
private fun PlayerBar(onSettings: () -> Unit, onSearch: () -> Unit, onNew: () -> Unit, onNow: () -> Unit) {
    val ink = if (pal.card.luminance() > 0.5f) Color.Black else Color.White
    Column(Modifier.width(380.dp).fillMaxHeight().background(pal.card).padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween, Alignment.CenterVertically) {
            Btn(Icons.Filled.PlaylistAdd, ink, onNew)
            IconButton(onSearch, Modifier.size(56.dp)) { Icon(Icons.Filled.TravelExplore, null, Modifier.size(34.dp), tint = ink) }
            Btn(Icons.Filled.Settings, ink, onSettings)
        }
        Bar(Library.volume, onChange = { Player.volume(it) }, onDone = { Library.save() })
        Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
            Image(painterResource("cover.jpg"), null, Modifier.sizeIn(maxWidth = 280.dp, maxHeight = 280.dp).aspectRatio(1f).clip(RoundedCornerShape(24.dp)))
        }
        Text(
            Player.current?.title ?: "", color = if (pal.card.luminance() > 0.5f) Color.Black else Color.White,
            fontSize = 18.sp, maxLines = 1, modifier = Modifier.padding(top = 8.dp, bottom = 10.dp).basicMarquee(),
        )
        Seek()
        val total = Player.current?.let { Durations.of(it.audio) } ?: 0
        Row(Modifier.fillMaxWidth().offset(y = (-5).dp), Arrangement.SpaceBetween) {
            Text(if (total > 0) clock((Player.position * total).toInt()).ifEmpty { "0:00" } else "", color = pal.muted, fontSize = 12.sp)
            Text(clock(total), color = pal.muted, fontSize = 12.sp)
        }
        Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween, Alignment.CenterVertically) {
            Btn(Icons.Filled.Search) { Nav.go(FIND) }
            Btn(Icons.Filled.SkipPrevious) { Player.step(-1) }
            FilledIconButton({ Player.toggle() }, Modifier.size(64.dp)) {
                Icon(if (Player.playing) Icons.Filled.Pause else Icons.Filled.PlayArrow, null, Modifier.size(36.dp))
            }
            Btn(Icons.Filled.SkipNext) { Player.step(1) }
            Btn(Icons.Filled.QueueMusic, onClick = onNow)
        }
    }
}

/** Власна лінія: без крапки в кінці та без проміжків біля риски. */
