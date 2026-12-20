package com.elio.soundpad

import android.app.Application
import android.content.Context
import android.content.Intent
import android.media.AudioAttributes
import android.media.MediaPlayer
import android.net.Uri
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import org.json.JSONArray
import org.json.JSONObject
import androidx.documentfile.provider.DocumentFile
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Dispatchers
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
    private val players = mutableMapOf<Uri, MediaPlayer>()

    val collections = mutableStateListOf<SoundCollection>()
    val sets = mutableStateListOf<PadSet>()
    /** Aba lateral selecionada: "f:<uri da pasta>" ou "s:<id do conjunto>". */
    val selection = mutableStateOf(prefs.getString("selection", "") ?: "")
    val volume = mutableFloatStateOf(prefs.getFloat("volume", 1f))

    /** Estado de reprodução de cada pad (ausente = parado). */
    val playState = mutableStateMapOf<Uri, PlayState>()
    val progress = mutableStateMapOf<Uri, Float>()
    val loops = mutableStateMapOf<Uri, Boolean>()
    /** Cor escolhida pelo usuário (índice na paleta); ausente = cor padrão pela posição. */
    val colors = mutableStateMapOf<Uri, Int>()
    /** Volume individual de cada pad (0..1); ausente = 100%. */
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
                k.startsWith("vol:") && v is Float -> padVolumes[Uri.parse(k.removePrefix("vol:"))] = v
            }
        }
        // Atualiza as barras de progresso dos pads tocando.
        viewModelScope.launch {
            while (true) {
                delay(80)
                players.forEach { (uri, mp) ->
                    runCatching {
                        val d = mp.duration
                        if (d > 0) progress[uri] = mp.currentPosition.toFloat() / d
                    }
                }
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
        col.pads.forEach { stop(it.uri) }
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

    /** Toque no pad: sempre dispara o som do início (mesmo se já estiver tocando ou pausado). */
    fun trigger(pad: Pad) {
        players[pad.uri]?.let { mp ->
            runCatching {
                mp.seekTo(0)
                mp.start()
                playState[pad.uri] = PlayState.PLAYING
                return
            }
            release(pad.uri)
        }
        val mp = MediaPlayer()
        try {
            mp.setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                    .build()
            )
            mp.setDataSource(getApplication(), pad.uri)
            mp.isLooping = loops[pad.uri] == true
            val v = effectiveVolume(pad.uri)
            mp.setVolume(v, v)
            mp.setOnCompletionListener { release(pad.uri) }
            mp.setOnErrorListener { _, _, _ -> release(pad.uri); true }
            mp.prepare()
            mp.start()
            players[pad.uri] = mp
            playState[pad.uri] = PlayState.PLAYING
        } catch (e: Exception) {
            mp.release()
        }
    }

    /** Pausa / continua o som do pad. */
    fun togglePause(pad: Pad) {
        val mp = players[pad.uri] ?: return
        runCatching {
            if (mp.isPlaying) {
                mp.pause(); playState[pad.uri] = PlayState.PAUSED
            } else {
                mp.start(); playState[pad.uri] = PlayState.PLAYING
            }
        }
    }

    fun stop(uri: Uri) {
        players[uri]?.let { runCatching { it.stop() } }
        release(uri)
    }

    private fun release(uri: Uri) {
        players.remove(uri)?.release()
        playState.remove(uri)
        progress.remove(uri)
    }

    fun toggleLoop(pad: Pad) {
        val v = loops[pad.uri] != true
        if (v) loops[pad.uri] = true else loops.remove(pad.uri)
        players[pad.uri]?.isLooping = v
        prefs.edit().putBoolean("loop:${pad.uri}", v).apply()
    }

    fun setColor(pad: Pad, colorIndex: Int) {
        colors[pad.uri] = colorIndex
        prefs.edit().putInt("color:${pad.uri}", colorIndex).apply()
    }

    /** Volume final = volume geral × volume do pad. */
    private fun effectiveVolume(uri: Uri) = volume.floatValue * (padVolumes[uri] ?: 1f)

    fun setVolume(v: Float) {
        volume.floatValue = v
        prefs.edit().putFloat("volume", v).apply()
        players.forEach { (uri, mp) ->
            val e = effectiveVolume(uri)
            runCatching { mp.setVolume(e, e) }
        }
    }

    fun setPadVolume(pad: Pad, v: Float) {
        padVolumes[pad.uri] = v
        prefs.edit().putFloat("vol:${pad.uri}", v).apply()
        players[pad.uri]?.let { mp ->
            val e = effectiveVolume(pad.uri)
            runCatching { mp.setVolume(e, e) }
        }
    }

    fun stopAll() {
        players.keys.toList().forEach { stop(it) }
    }

    override fun onCleared() {
        stopAll()
    }

    companion object {
        const val FAV = "fav"
        val AUDIO_EXT = setOf("mp3", "wav", "ogg", "oga", "m4a", "aac", "flac", "opus", "amr", "3gp", "mid", "midi")
    }
}
