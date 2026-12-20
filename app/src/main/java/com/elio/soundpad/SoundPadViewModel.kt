package com.elio.soundpad

import android.app.Application
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import org.json.JSONArray
import org.json.JSONObject
import androidx.documentfile.provider.DocumentFile
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.audio.AudioSink
import androidx.media3.exoplayer.audio.DefaultAudioSink
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlin.math.max
import kotlin.math.min
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

data class Pad(val uri: Uri, val name: String)

/** Conjunto montado pelo usuário (o primeiro é sempre "Favoritos"). */
data class PadSet(val id: String, val name: String, val pads: List<Pad> = emptyList())

/** Uma aba = uma pasta de sons. */
data class SoundCollection(
    val treeUri: Uri,
    val name: String,
    val pads: List<Pad> = emptyList(),
    val loading: Boolean = true,
)

enum class PlayState { PLAYING, PAUSED }

class SoundPadViewModel(app: Application) : AndroidViewModel(app) {

    private val prefs = app.getSharedPreferences("soundpad", Context.MODE_PRIVATE)
    private val voices = LinkedHashMap<Uri, Voice>()
    private val analysisQueue = Channel<Uri>(Channel.UNLIMITED)
    private val queued = mutableSetOf<Uri>()

    val collections = mutableStateListOf<SoundCollection>()
    val sets = mutableStateListOf<PadSet>()
    /** Aba lateral selecionada: "f:<uri da pasta>" ou "s:<id do conjunto>". */
    val selection = mutableStateOf(prefs.getString("selection", "") ?: "")
    /** Volume geral (posição do slider; ver [Gain]). */
    val master = mutableFloatStateOf(prefs.getFloat("master", Gain.UNITY))
    /** Nivelamento automático: deixa todas as trilhas com a mesma intensidade. */
    val autoLevel = mutableStateOf(prefs.getBoolean("auto", true))
    /** Ganho de nivelamento calculado para cada trilha. */
    val normGains = mutableStateMapOf<Uri, Float>()
    /** Trilhas ainda sendo analisadas. */
    val analyzing = mutableIntStateOf(0)
    /** Nível do sinal que sai do app (0..1, 1 = máximo antes de distorcer). */
    val outLevel = mutableFloatStateOf(0f)

    /** Estado de reprodução de cada pad (ausente = parado). */
    val playState = mutableStateMapOf<Uri, PlayState>()
    val progress = mutableStateMapOf<Uri, Float>()
    val loops = mutableStateMapOf<Uri, Boolean>()
    /** Cor escolhida pelo usuário (índice na paleta); ausente = cor padrão pela posição. */
    val colors = mutableStateMapOf<Uri, Int>()
    /** Volume individual de cada pad (posição do slider); ausente = 0 dB. */
    val padVolumes = mutableStateMapOf<Uri, Float>()

    init {
        val cr = app.contentResolver
        val allowed = cr.persistedUriPermissions.filter { it.isReadPermission }.map { it.uri }.toSet()
        savedFolders().map(Uri::parse).filter { it in allowed }.forEach { addCollection(it) }
        loadSets()
        if (!selectionExists(selection.value)) {
            select(collections.firstOrNull()?.let { "f:${it.treeUri}" } ?: "s:$FAV")
        }
        prefs.all.forEach { (k, v) ->
            when {
                k.startsWith("color:") && v is Int -> colors[Uri.parse(k.removePrefix("color:"))] = v
                k.startsWith("loop:") && v == true -> loops[Uri.parse(k.removePrefix("loop:"))] = true
                k.startsWith("pvol:") && v is Float -> padVolumes[Uri.parse(k.removePrefix("pvol:"))] = v
                k.startsWith("norm:") && v is Float -> normGains[Uri.parse(k.removePrefix("norm:"))] = v
            }
        }
        startAnalysisWorker()
        enqueueAnalysis(sets.flatMap { it.pads })
        // Atualiza as barras de progresso dos pads tocando.
        viewModelScope.launch {
            while (true) {
                delay(60)
                var sum = 0f
                voices.forEach { (uri, v) ->
                    if (playState[uri] == PlayState.PLAYING) {
                        val d = v.player.duration
                        if (d > 0) progress[uri] = v.player.currentPosition.toFloat() / d
                        sum += v.proc.peak
                    }
                    v.proc.peak = 0f
                }
                outLevel.floatValue = max(min(sum, 1.2f), outLevel.floatValue * 0.8f)
            }
        }
    }

    private fun savedFolders(): List<String> =
        (prefs.getString("folders", null) ?: prefs.getString("folder", null)) // "folder" = versão 1
            ?.split('\n')?.filter { it.isNotBlank() }.orEmpty()

    private fun saveFolders() {
        prefs.edit().putString("folders", collections.joinToString("\n") { it.treeUri.toString() }).apply()
    }

    // ---------- Abas ----------

    fun onFolderPicked(uri: Uri) {
        if (collections.any { it.treeUri == uri }) {
            select("f:$uri")
            reload(uri)
            return
        }
        runCatching {
            getApplication<Application>().contentResolver
                .takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        addCollection(uri)
        saveFolders()
        select("f:$uri")
    }

    fun select(key: String) {
        selection.value = key
        prefs.edit().putString("selection", key).apply()
    }

    private fun selectionExists(key: String) = when {
        key.startsWith("f:") -> collections.any { "f:${it.treeUri}" == key }
        key.startsWith("s:") -> sets.any { "s:${it.id}" == key }
        else -> false
    }

    private fun fallbackSelection() {
        if (!selectionExists(selection.value)) {
            select(collections.firstOrNull()?.let { "f:${it.treeUri}" } ?: "s:$FAV")
        }
    }

    fun removeFolder(treeUri: Uri) {
        val col = collections.firstOrNull { it.treeUri == treeUri } ?: return
        col.pads.forEach { release(it.uri) }
        collections.remove(col)
        // Mantém o acesso se algum conjunto ainda usa trilhas desta pasta.
        val prefix = "$treeUri/"
        val stillUsed = sets.any { s -> s.pads.any { it.uri.toString().startsWith(prefix) } }
        if (!stillUsed) runCatching {
            getApplication<Application>().contentResolver
                .releasePersistableUriPermission(treeUri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        saveFolders()
        fallbackSelection()
    }

    // ---------- Conjuntos e favoritos ----------

    private fun loadSets() {
        val arr = runCatching { JSONArray(prefs.getString("sets", "[]")) }.getOrElse { JSONArray() }
        val list = (0 until arr.length()).map { i ->
            val o = arr.getJSONObject(i)
            val items = o.getJSONArray("pads")
            PadSet(
                o.getString("id"), o.getString("name"),
                (0 until items.length()).map { j ->
                    val p = items.getJSONObject(j)
                    Pad(Uri.parse(p.getString("uri")), p.getString("name"))
                }
            )
        }
        sets.clear()
        sets.add(list.firstOrNull { it.id == FAV } ?: PadSet(FAV, "Favoritos"))
        sets.addAll(list.filter { it.id != FAV })
    }

    private fun saveSets() {
        val arr = JSONArray()
        sets.forEach { s ->
            arr.put(JSONObject().apply {
                put("id", s.id); put("name", s.name)
                put("pads", JSONArray().apply {
                    s.pads.forEach { put(JSONObject().put("uri", it.uri.toString()).put("name", it.name)) }
                })
            })
        }
        prefs.edit().putString("sets", arr.toString()).apply()
    }

    fun createSet(name: String) {
        val id = System.currentTimeMillis().toString(36)
        sets.add(PadSet(id, name.trim().ifEmpty { "Conjunto ${sets.size}" }))
        saveSets()
        select("s:$id")
    }

    /** Cria um conjunto já com esta trilha, sem trocar a aba atual. */
    fun createSetWith(name: String, pad: Pad) {
        val id = System.currentTimeMillis().toString(36)
        sets.add(PadSet(id, name.trim().ifEmpty { "Conjunto ${sets.size}" }, listOf(pad)))
        saveSets()
    }

    fun renameSet(id: String, name: String) {
        val i = sets.indexOfFirst { it.id == id }
        if (i < 0 || id == FAV || name.isBlank()) return
        sets[i] = sets[i].copy(name = name.trim())
        saveSets()
    }

    fun deleteSet(id: String) {
        if (id == FAV) return
        sets.removeAll { it.id == id }
        saveSets()
        fallbackSelection()
    }

    fun isInSet(id: String, uri: Uri) = sets.firstOrNull { it.id == id }?.pads?.any { it.uri == uri } == true

    /** Adiciona ou tira a trilha do conjunto. */
    fun toggleInSet(id: String, pad: Pad) {
        val i = sets.indexOfFirst { it.id == id }
        if (i < 0) return
        val s = sets[i]
        sets[i] = if (s.pads.any { it.uri == pad.uri }) s.copy(pads = s.pads.filter { it.uri != pad.uri })
                  else s.copy(pads = s.pads + pad)
        saveSets()
    }

    fun toggleFavorite(pad: Pad) = toggleInSet(FAV, pad)

    private fun addCollection(treeUri: Uri) {
        collections.add(SoundCollection(treeUri, treeUri.lastPathSegment?.substringAfterLast(':') ?: "Pasta"))
        load(treeUri)
    }

    fun reload(treeUri: Uri) = load(treeUri)

    private fun load(treeUri: Uri) {
        update(treeUri) { it.copy(loading = true) }
        viewModelScope.launch {
            val (name, pads) = withContext(Dispatchers.IO) {
                val root = DocumentFile.fromTreeUri(getApplication(), treeUri)
                val list = runCatching { root?.listFiles() }.getOrNull()
                    ?.filter { it.isFile && isAudio(it) }
                    ?.map { Pad(it.uri, prettyName(it.name ?: "?")) }
                    ?.sortedBy { it.name.lowercase() }
                    .orEmpty()
                root?.name to list
            }
            update(treeUri) { it.copy(name = name ?: it.name, pads = pads, loading = false) }
            enqueueAnalysis(pads)
        }
    }

    private fun update(treeUri: Uri, f: (SoundCollection) -> SoundCollection) {
        val i = collections.indexOfFirst { it.treeUri == treeUri }
        if (i >= 0) collections[i] = f(collections[i])
    }

    private fun isAudio(f: DocumentFile): Boolean {
        if (f.type?.startsWith("audio/") == true) return true
        val ext = f.name?.substringAfterLast('.', "")?.lowercase() ?: return false
        return ext in AUDIO_EXT
    }

    private fun prettyName(file: String) =
        file.substringBeforeLast('.').replace('_', ' ').replace('-', ' ').trim()

    // ---------- Reprodução ----------

    private class Voice(val player: ExoPlayer, val proc: GainProcessor)

    @androidx.annotation.OptIn(UnstableApi::class)
    private fun newVoice(pad: Pad): Voice {
        val proc = GainProcessor()
        val ctx = getApplication<Application>()
        val renderers = object : DefaultRenderersFactory(ctx) {
            override fun buildAudioSink(
                context: Context, enableFloatOutput: Boolean, enableAudioTrackPlaybackParams: Boolean,
            ): AudioSink = DefaultAudioSink.Builder(context).setAudioProcessors(arrayOf(proc)).build()
        }
        val player = ExoPlayer.Builder(ctx, renderers)
            .setAudioAttributes(
                androidx.media3.common.AudioAttributes.Builder()
                    .setUsage(C.USAGE_MEDIA).setContentType(C.AUDIO_CONTENT_TYPE_MUSIC).build(),
                false
            )
            .build()
        player.addListener(object : Player.Listener {
            override fun onPlaybackStateChanged(state: Int) {
                if (state == Player.STATE_ENDED) {
                    playState.remove(pad.uri); progress.remove(pad.uri)
                }
            }
            override fun onPlayerError(error: PlaybackException) = release(pad.uri)
        })
        player.setMediaItem(MediaItem.fromUri(pad.uri))
        player.prepare()
        return Voice(player, proc)
    }

    /** Toque no pad: sempre dispara o som do início (mesmo se já estiver tocando ou pausado). */
    fun trigger(pad: Pad) {
        val v = voices.remove(pad.uri) ?: run { trimPool(); newVoice(pad) }
        voices[pad.uri] = v // reinserido no fim = mais recente
        v.proc.targetGain = gainFor(pad.uri)
        v.player.repeatMode = if (loops[pad.uri] == true) Player.REPEAT_MODE_ONE else Player.REPEAT_MODE_OFF
        v.player.seekTo(0)
        v.player.play()
        playState[pad.uri] = PlayState.PLAYING
    }

    /** Mantém prontos os sons tocados recentemente (disparo instantâneo), mas sem acumular. */
    private fun trimPool() {
        if (voices.size < MAX_VOICES) return
        voices.entries.firstOrNull { playState[it.key] == null }?.key?.let { release(it) }
    }

    /** Pausa / continua o som do pad. */
    fun togglePause(pad: Pad) {
        val p = voices[pad.uri]?.player ?: return
        if (playState[pad.uri] == PlayState.PLAYING) {
            p.pause(); playState[pad.uri] = PlayState.PAUSED
        } else if (playState[pad.uri] == PlayState.PAUSED) {
            p.play(); playState[pad.uri] = PlayState.PLAYING
        }
    }

    fun stop(uri: Uri) {
        voices[uri]?.player?.let { it.pause(); it.seekTo(0) }
        playState.remove(uri)
        progress.remove(uri)
    }

    private fun release(uri: Uri) {
        voices.remove(uri)?.player?.release()
        playState.remove(uri)
        progress.remove(uri)
    }

    fun toggleLoop(pad: Pad) {
        val v = loops[pad.uri] != true
        if (v) loops[pad.uri] = true else loops.remove(pad.uri)
        voices[pad.uri]?.player?.repeatMode = if (v) Player.REPEAT_MODE_ONE else Player.REPEAT_MODE_OFF
        prefs.edit().putBoolean("loop:${pad.uri}", v).apply()
    }

    fun setColor(pad: Pad, colorIndex: Int) {
        colors[pad.uri] = colorIndex
        prefs.edit().putInt("color:${pad.uri}", colorIndex).apply()
    }

    // ---------- Volume ----------

    /** Ganho final aplicado no sinal = master × pad × nivelamento automático. */
    private fun gainFor(uri: Uri): Float {
        val norm = if (autoLevel.value) normGains[uri] ?: 1f else 1f
        return Gain.sliderToLinear(master.floatValue) *
            Gain.sliderToLinear(padVolumes[uri] ?: Gain.UNITY) * norm
    }

    private fun applyGains() = voices.forEach { (uri, v) -> v.proc.targetGain = gainFor(uri) }

    fun setMaster(x: Float) {
        master.floatValue = x
        prefs.edit().putFloat("master", x).apply()
        applyGains()
    }

    fun setPadVolume(pad: Pad, x: Float) {
        padVolumes[pad.uri] = x
        prefs.edit().putFloat("pvol:${pad.uri}", x).apply()
        voices[pad.uri]?.proc?.targetGain = gainFor(pad.uri)
    }

    fun resetPadVolume(pad: Pad) = setPadVolume(pad, Gain.UNITY)

    fun toggleAutoLevel() {
        autoLevel.value = !autoLevel.value
        prefs.edit().putBoolean("auto", autoLevel.value).apply()
        applyGains()
    }

    // ---------- Nivelamento automático ----------

    private fun enqueueAnalysis(pads: List<Pad>) {
        pads.forEach { p ->
            if (p.uri !in normGains && queued.add(p.uri)) {
                analysisQueue.trySend(p.uri)
                analyzing.intValue++
            }
        }
    }

    private fun startAnalysisWorker() = viewModelScope.launch {
        for (uri in analysisQueue) {
            val g = withContext(Dispatchers.Default) {
                LoudnessAnalyzer.normalizationGain(getApplication(), uri)
            } ?: 1f
            normGains[uri] = g
            prefs.edit().putFloat("norm:$uri", g).apply()
            voices[uri]?.proc?.targetGain = gainFor(uri)
            analyzing.intValue--
        }
    }

    fun stopAll() {
        voices.keys.toList().forEach { stop(it) }
    }

    override fun onCleared() {
        voices.keys.toList().forEach { release(it) }
        analysisQueue.close()
    }

    companion object {
        const val FAV = "fav"
        private const val MAX_VOICES = 24
        val AUDIO_EXT = setOf("mp3", "wav", "ogg", "oga", "m4a", "aac", "flac", "opus", "amr", "3gp", "mid", "midi")
    }
}
