import androidx.compose.runtime.*
import org.json.JSONArray
import org.json.JSONObject
import org.json.JSONTokener
import java.io.File
import java.util.concurrent.Executors
import javax.swing.SwingUtilities
import kotlin.concurrent.thread

data class Found(val id: String, val title: String, val url: String, val duration: Int, val channel: String)
data class BatchItem(val key: Int, val title: String, val percent: Int = 0, val trackId: String? = null, val done: Boolean = false, val error: String? = null, val group: String = "", val source: String = "")

/** Один список результатів із підвантаженням. */
class Feed(val cmd: String, val video: Boolean = false) {
    var query by mutableStateOf("")
    var items by mutableStateOf(listOf<Found>())
    var status by mutableStateOf("")
    var end by mutableStateOf(false)
    var limit = 20
    var request = 0
    var busy = false
    var sent = ""
    fun clear() { request++; busy = false; items = emptyList(); status = ""; end = false }
}

private fun ui(block: () -> Unit) = SwingUtilities.invokeLater(block)
private fun safeId(id: String) = id.replace(Regex("[^\\w-]"), "")

private fun found(o: JSONObject): Found {
    val id = safeId(o.getString("id"))
    val url = o.optString("url").takeIf { it.startsWith("http") } ?: "https://www.youtube.com/watch?v=$id"
    return Found(id, o.optString("title", id), url, o.optDouble("duration", 0.0).toInt(), o.optString("channel", o.optString("uploader")))
}

private fun JSONArray.found() = List(length()) { found(getJSONObject(it)) }

object Engine {
    val songs = Feed("search")
    val videos = Feed("search", true)
    val charts = Feed("charts")
    var recent by mutableStateOf(listOf<BatchItem>())
        private set
    var preparing by mutableStateOf<String?>(null)
        private set
    var updateMessage by mutableStateOf("")
        private set
    var videoMode by mutableStateOf(false)
    var videoUrl by mutableStateOf("")
        private set
    var videoMessage by mutableStateOf("")
        private set
    var heights by mutableStateOf(listOf<Int>())
        private set
    var probed by mutableStateOf("")
        private set
    private var videoTitle = ""
    private var nextKey = 0
    private val pool = Executors.newFixedThreadPool(3) { r -> Thread(r).apply { isDaemon = true } }
    private val cache = File(System.getProperty("java.io.tmpdir"), "musicbox-preview").apply { mkdirs() }

    private fun run(cmd: JSONObject, progress: (Int) -> Unit = {}): Any {
        val res = System.getProperty("compose.application.resources.dir") ?: error("Немає папки рушія")
        val dir = File(res, "python")
        val process = ProcessBuilder(File(dir, "python.exe").path, "-X", "utf8", File(dir, "bridge.py").path)
            .redirectError(ProcessBuilder.Redirect.DISCARD).start()
        process.outputStream.bufferedWriter().use { it.write(cmd.put("dir", Library.home.path).toString() + "\n") }
        var result: Any? = null
        process.inputStream.bufferedReader().forEachLine { line ->
            if (line.length < 2) return@forEachLine
            val value = JSONTokener(line.substring(2)).nextValue()
            when (line[0]) {
                'P' -> progress(value as Int)
                'R' -> result = value
                'E' -> error(value.toString())
            }
        }
        return result ?: error("Рушій не відповів")
    }

    fun load(f: Feed, more: Boolean = false) {
        if (!more) {
            f.clear(); f.limit = 20
            f.sent = f.query.trim()
            f.status = "Шукаю…"
        } else if (f.busy || f.end) return else f.limit += 20
        f.busy = true
        val mine = f.request
        val cmd = JSONObject().put("cmd", f.cmd).put("q", f.sent).put("n", f.limit)
        thread(isDaemon = true) {
            val answer = runCatching { (run(cmd) as JSONArray).found() }
            ui {
                if (mine != f.request) return@ui
                f.busy = false
                answer.onSuccess { all ->
                    val old = f.items.map { it.id }.toSet()
                    val fresh = all.filter { it.id !in old }.distinctBy { it.id }
                    f.items = f.items + fresh
                    f.end = fresh.isEmpty()
                    f.status = if (f.items.isEmpty()) "Нічого не знайдено" else ""
                }.onFailure { f.end = true; f.status = "Помилка: ${it.message}" }
            }
        }
    }

    fun more(f: Feed) = load(f, true)

    fun type(text: String) {
        if (videoMode) { videoUrl = text; if (text.isBlank()) videos.clear() }
        else { songs.query = text; if (text.isBlank()) songs.clear() }
    }

    fun toggleVideo() {
        videoMode = !videoMode
        if (videoMode) { videoUrl = songs.query; videos.clear() } else { songs.query = videoUrl; songs.clear() }
        heights = emptyList(); videoMessage = ""; probed = ""
    }

    fun clearField() {
        type("")
        if (videoMode) { heights = emptyList(); videoMessage = ""; probed = "" }
        Gemini.message = ""
    }

    fun reset() {
        songs.query = ""; songs.clear()
        videoUrl = ""; videos.query = ""; videos.clear()
        heights = emptyList(); videoMessage = ""; probed = ""; videoMode = false
        Gemini.message = ""
        recent = recent.filter { !it.done && it.trackId == null && it.error == null }
    }

    fun enter() {
        if (!videoMode) {
            val link = songs.query.trim()
            val list = Regex("[?&]list=([\\w-]+)").find(link)?.groupValues?.get(1)
            if (link.startsWith("http") && list != null && !list.startsWith("RD")) importPlaylist(list) else load(songs)
            return
        }
        val text = videoUrl.trim()
        if (text.startsWith("http")) probe(text) else if (text.isNotEmpty()) { videos.query = text; load(videos) }
    }

    private fun importPlaylist(list: String) {
        songs.query = ""; songs.clear()
        songs.status = "Читаю плейлист…"
        thread(isDaemon = true) {
            val answer = runCatching { run(JSONObject().put("cmd", "playlist").put("list", list)) as JSONObject }
            ui {
                songs.status = answer.exceptionOrNull()?.let { "Помилка: ${it.message}" } ?: ""
                val data = answer.getOrNull() ?: return@ui
                val all = data.getJSONArray("entries").found().distinctBy { it.id }
                if (all.isEmpty()) { songs.status = "Плейлист порожній"; return@ui }
                val name = Library.newYoutube(data.optString("title"))
                val folder = File(Library.youtube.getValue(name))
                // окремі копії, щоб видалення плейлиста не зачепило Всю музику
                val items = all.map { it.copy(id = "${it.id}_${name.hashCode().toUInt()}") to it }
                Library.setList(name, items.map { it.first.id }.asReversed())
                items.asReversed().forEach { (copy, original) ->
                    val key = add(copy.title, "yt-$name", copy.id)
                    pool.execute {
                        if (name in Library.youtube) runCatching { fetch(copy, key, folder, name, original.url) }.onFailure { failed(key, it) }
                    }
                }
            }
        }
    }

    /** Дізнається якості відео; посилання після цього прибирається з поля. */
    fun probe(url: String) {
        probed = url
        heights = emptyList()
        videoMessage = "Перевіряю…"
        thread(isDaemon = true) {
            val answer = runCatching { run(JSONObject().put("cmd", "formats").put("url", url)) as JSONObject }
            ui {
                if (probed != url) return@ui
                answer.onSuccess { o ->
                    videoTitle = o.getString("title")
                    val a = o.getJSONArray("heights")
                    heights = List(a.length()) { a.getInt(it) }
                    videoMessage = videoTitle
                    if (videoUrl.trim() == url) videoUrl = ""
                }.onFailure { videoMessage = "Помилка: ${it.message}" }
            }
        }
    }

    private fun search(name: Pair<String, String>) =
        (run(JSONObject().put("cmd", "match").put("title", name.first).put("channel", name.second)) as JSONArray).found()

    private fun match(photo: File) = search(Gemini.recognize(photo))

    fun videoPhoto(photo: File) {
        videos.clear()
        heights = emptyList()
        videoMessage = "Читаю зображення…"
        thread(isDaemon = true) {
            val answer = runCatching { match(photo).first() }
            ui { answer.onSuccess { probe(it.url) }.onFailure { videoMessage = "Не знайдено: ${it.message}" } }
        }
    }

    private fun add(title: String, group: String, source: String = ""): Int {
        val key = nextKey++
        recent = listOf(BatchItem(key, title, group = group, source = source)) + recent
        return key
    }

    private fun change(key: Int, edit: (BatchItem) -> BatchItem) = ui { recent = recent.map { if (it.key == key) edit(it) else it } }
    fun removeRecent(key: Int) { recent = recent.filter { it.key != key } }
    fun clearGroup(group: String) { recent = recent.filter { it.group != group } }

    /** Завантажує пісню; викликати лише з фонового потоку. */
    private fun fetch(f: Found, key: Int, folder: File = File(Library.dir, "Music"), own: String = "", url: String = f.url) {
        val track = Library.tracks.find { it.id == f.id } ?: run {
            val cmd = JSONObject().put("cmd", "download").put("url", url).put("id", f.id)
            val path = File(run(cmd) { p -> change(key) { it.copy(percent = p) } } as String)
            val safe = f.title.replace(Regex("[<>:\"/\\\\|?*\\x00-\\x1f]"), "").take(120).trim(' ', '.')
            folder.mkdirs()
            val target = File(folder, "$safe [${f.id}].mp3")
            check(path.renameTo(target) || target.isFile) { "Не вдалося зберегти файл" }
            Track(f.id, f.title, target.path, own = own)
        }
        ui {
            if (own.isNotEmpty() && own !in Library.youtube) File(track.file).delete()
            else if (Library.tracks.none { it.id == track.id }) Library.add(track)
        }
        change(key) { it.copy(trackId = track.id, title = track.title) }
    }

    private fun failed(key: Int, e: Throwable) = change(key) { it.copy(error = e.message ?: "Не вдалося") }

    fun download(f: Found, group: String) {
        if (recent.any { it.title == f.title && it.error == null && it.trackId == null }) return
        val key = add(f.title, group, f.id)
        pool.execute { runCatching { fetch(f, key) }.onFailure { failed(key, it) } }
    }

    fun batch(photos: List<File>) {
        songs.query = ""; songs.clear()
        Gemini.message = ""
        val group = "photo-${nextKey}"
        photos.forEach { photo ->
            val key = add("Розпізнаю…", group)
            pool.execute {
                runCatching {
                    val name = Gemini.recognize(photo)
                    change(key) { it.copy(title = "${name.first} ${name.second}".trim()) }
                    val best = search(name).first()
                    change(key) { it.copy(title = best.title) }
                    fetch(best, key)
                }.onFailure { e ->
                    change(key) { if (it.title == "Розпізнаю…") it.copy(title = photo.nameWithoutExtension) else it }
                    failed(key, e)
                }
            }
        }
    }

    fun video(height: Int, folder: File) {
        val key = add(videoTitle, "video-$nextKey", probed)
        val cmd = JSONObject().put("cmd", "video").put("url", probed).put("height", height).put("out", folder.path)
        heights = emptyList()
        videoMessage = ""
        probed = ""
        pool.execute {
            runCatching { run(cmd) { p -> change(key) { it.copy(percent = p) } } as JSONObject }
                .onSuccess { o ->
                    val source = o.optString("id")
                    val path = o.getString("file")
                    val track = Track("v-$source-$height", o.getString("title"), path, video = true, thumb = source)
                    ui { Library.add(track) }
                    change(key) { it.copy(trackId = track.id, done = true) }
                }
                .onFailure { failed(key, it) }
        }
    }

    /** Прослуховування без збереження: тимчасовий mp3, потім звичайний плеєр. */
    fun preview(f: Found) {
        Library.tracks.find { it.id == f.id }?.let { Player.play(it, Library.tracks); return }
        preparing = f.id
        thread(isDaemon = true) {
            val answer = runCatching {
                val ready = File(cache, "${f.id}.mp3")
                if (!ready.isFile) {
                    val temp = File(cache, "part-${f.id}-${System.nanoTime()}")
                    val cmd = JSONObject().put("cmd", "download").put("url", f.url).put("id", f.id).put("out", temp.path)
                    check(File(run(cmd) as String).renameTo(ready) || ready.isFile)
                    temp.deleteRecursively()
                }
                ready
            }
            ui {
                if (preparing != f.id) return@ui
                preparing = null
                answer.onSuccess { val t = Track(f.id, f.title, it.absolutePath); Player.play(t, listOf(t)) }
                    .onFailure { Gemini.message = "Помилка: ${it.message}" }
            }
        }
    }

    fun update() {
        updateMessage = "Оновлюю…"
        thread(isDaemon = true) {
            val r = runCatching { run(JSONObject().put("cmd", "update")).toString() }
            ui { updateMessage = r.getOrElse { "Помилка: ${it.message}" } }
        }
    }
}
