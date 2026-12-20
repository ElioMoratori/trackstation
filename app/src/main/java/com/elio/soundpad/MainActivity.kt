package com.elio.soundpad

import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.viewmodel.compose.viewModel

/** Paleta neon sobre fundo grafite. */
val Palette = listOf(
    Color(0xFFFF2E63), // vermelho
    Color(0xFFFF8C00), // laranja
    Color(0xFFFFD60A), // amarelo
    Color(0xFF39FF14), // verde neon
    Color(0xFF00F5D4), // turquesa
    Color(0xFF00B4FF), // azul
    Color(0xFF7B5CFF), // violeta
    Color(0xFFFF4FD8), // rosa
    Color(0xFFECECEC), // branco
    Color(0xFF8D99AE), // cinza
)
private val Bg = Color(0xFF0D0F14)
private val Panel = Color(0xFF181B23)
private val Muted = Color(0xFF7A8194)
private val Accent = Color(0xFF00F5D4)

private const val ROWS = 4
private const val COLS = 4
private const val PER_PAGE = ROWS * COLS

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        setContent {
            MaterialTheme(
                colorScheme = darkColorScheme(primary = Accent, background = Bg, surface = Panel)
            ) { SoundPadScreen() }
        }
    }
}

@Composable
fun SoundPadScreen(vm: SoundPadViewModel = viewModel()) {
    val pickFolder = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocumentTree()
    ) { uri -> if (uri != null) vm.onFolderPicked(uri) }
    var showSidebar by rememberSaveable { mutableStateOf(true) }
    var folderMenu by remember { mutableStateOf<SoundCollection?>(null) }
    var setDialog by remember { mutableStateOf<PadSet?>(null) }   // editar conjunto
    var newSetDialog by remember { mutableStateOf(false) }

    Row(
        Modifier
            .fillMaxSize()
            .background(Bg)
            .systemBarsPadding()
            .padding(10.dp)
    ) {
        // ---- Abas laterais ----
        if (showSidebar) {
            Sidebar(
                vm = vm,
                onAddFolder = { pickFolder.launch(null) },
                onAddSet = { newSetDialog = true },
                onFolderLongPress = { folderMenu = it },
                onSetLongPress = { setDialog = it },
                modifier = Modifier.width(210.dp).fillMaxHeight()
            )
            Spacer(Modifier.width(10.dp))
        }

        Column(Modifier.weight(1f).fillMaxHeight()) {
            val sel = vm.selection.value
            val folder = vm.collections.firstOrNull { sel == "f:${it.treeUri}" }
            val set = vm.sets.firstOrNull { sel == "s:${it.id}" }

            // ---- Barra superior ----
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    Modifier
                        .clip(RoundedCornerShape(10.dp))
                        .background(Panel)
                        .clickable { showSidebar = !showSidebar }
                        .padding(horizontal = 12.dp, vertical = 6.dp)
                ) { Text("☰", color = Color.White, fontSize = 18.sp) }
                Spacer(Modifier.width(10.dp))
                Text(
                    when {
                        folder != null -> "📁 ${folder.name}"
                        set?.id == SoundPadViewModel.FAV -> "★ Favoritos"
                        set != null -> "♫ ${set.name}"
                        else -> ""
                    },
                    color = Color.White, fontSize = 18.sp, fontWeight = FontWeight.Bold,
                    maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f)
                )
                AutoLevelChip(vm)
                Spacer(Modifier.width(10.dp))
                Text("MASTER", color = Muted, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                Slider(
                    value = vm.master.floatValue,
                    onValueChange = { vm.setMaster(snapUnity(it)) },
                    modifier = Modifier.width(150.dp).padding(horizontal = 6.dp)
                )
                Text(
                    Gain.label(vm.master.floatValue), color = Color.White, fontSize = 12.sp,
                    modifier = Modifier.width(48.dp).clickable { vm.setMaster(Gain.UNITY) }
                )
                LevelMeter(vm.outLevel.floatValue, Modifier.width(110.dp).height(14.dp))
                Spacer(Modifier.width(10.dp))
                Button(
                    onClick = vm::stopAll,
                    colors = ButtonDefaults.buttonColors(containerColor = Palette[0], contentColor = Color.White),
                    contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp)
                ) { Text("■ PARAR TUDO", fontWeight = FontWeight.Bold, fontSize = 13.sp) }
            }

            Spacer(Modifier.height(10.dp))

            when {
                folder != null && folder.loading -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator(color = Accent)
                }
                folder != null && folder.pads.isEmpty() -> Centered("Nenhum arquivo de áudio em \"${folder.name}\".")
                folder != null -> key(sel) { PadPages(vm, folder.pads) }
                set != null && set.pads.isEmpty() -> Centered(
                    if (set.id == SoundPadViewModel.FAV)
                        "Nenhum favorito ainda.\nToque na ☆ de um pad para favoritá-lo."
                    else
                        "Conjunto vazio.\nNo menu ⋯ de qualquer pad, marque \"${set.name}\" para adicionar a trilha aqui."
                )
                set != null -> key(sel) { PadPages(vm, set.pads) }
                else -> Centered("Toque em \"+\" em PASTAS para adicionar uma coleção de sons.")
            }
        }
    }

    folderMenu?.let { c ->
        AlertDialog(
            onDismissRequest = { folderMenu = null },
            title = { Text(c.name) },
            text = { Text("${c.pads.size} sons. Remover a pasta não apaga os arquivos.") },
            confirmButton = {
                TextButton(onClick = { vm.removeFolder(c.treeUri); folderMenu = null }) {
                    Text("Remover", color = Palette[0])
                }
            },
            dismissButton = {
                TextButton(onClick = { vm.reload(c.treeUri); folderMenu = null }) { Text("Recarregar") }
            }
        )
    }

    if (newSetDialog) {
        NameDialog(
            title = "Novo conjunto",
            initial = "",
            onDismiss = { newSetDialog = false },
            onConfirm = { vm.createSet(it); newSetDialog = false }
        )
    }

    setDialog?.let { s ->
        NameDialog(
            title = "Editar conjunto",
            initial = s.name,
            onDismiss = { setDialog = null },
            onConfirm = { vm.renameSet(s.id, it); setDialog = null },
            onDelete = { vm.deleteSet(s.id); setDialog = null }
        )
    }
}

@Composable
private fun NameDialog(
    title: String,
    initial: String,
    onDismiss: () -> Unit,
    onConfirm: (String) -> Unit,
    onDelete: (() -> Unit)? = null,
) {
    var text by remember { mutableStateOf(initial) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column {
                OutlinedTextField(
                    value = text, onValueChange = { text = it },
                    singleLine = true, label = { Text("Nome") }
                )
                if (onDelete != null) {
                    TextButton(onClick = onDelete, modifier = Modifier.padding(top = 8.dp)) {
                        Text("Excluir conjunto", color = Palette[0])
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = { onConfirm(text) }) { Text("Salvar") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancelar") } }
    )
}

@Composable
private fun Sidebar(
    vm: SoundPadViewModel,
    onAddFolder: () -> Unit,
    onAddSet: () -> Unit,
    onFolderLongPress: (SoundCollection) -> Unit,
    onSetLongPress: (PadSet) -> Unit,
    modifier: Modifier,
) {
    val sel = vm.selection.value
    LazyColumn(
        modifier
            .clip(RoundedCornerShape(14.dp))
            .background(Panel)
            .padding(8.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        item {
            val fav = vm.sets.first()
            SideItem("★", "Favoritos", fav.pads.size, sel == "s:${fav.id}", Palette[2],
                onClick = { vm.select("s:${fav.id}") }, onLongClick = {})
        }
        item { SectionHeader("CONJUNTOS", onAddSet) }
        items(vm.sets.drop(1), key = { "s:" + it.id }) { s ->
            SideItem("♫", s.name, s.pads.size, sel == "s:${s.id}", Palette[7],
                onClick = { vm.select("s:${s.id}") }, onLongClick = { onSetLongPress(s) })
        }
        item { SectionHeader("PASTAS", onAddFolder) }
        items(vm.collections, key = { "f:" + it.treeUri }) { c ->
            SideItem("📁", c.name, c.pads.size, sel == "f:${c.treeUri}", Accent,
                onClick = { vm.select("f:${c.treeUri}") }, onLongClick = { onFolderLongPress(c) })
        }
        item {
            Text(
                "Toque longo numa aba para editar ou remover.",
                color = Muted, fontSize = 11.sp, modifier = Modifier.padding(top = 12.dp, start = 4.dp)
            )
        }
    }
}

@Composable
private fun SectionHeader(title: String, onAdd: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().padding(top = 14.dp, bottom = 2.dp, start = 6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(title, color = Muted, fontSize = 12.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
        Box(
            Modifier
                .clip(CircleShape)
                .border(1.5.dp, Accent, CircleShape)
                .clickable(onClick = onAdd)
                .size(28.dp),
            contentAlignment = Alignment.Center
        ) { Text("+", color = Accent, fontWeight = FontWeight.Bold, fontSize = 16.sp) }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun SideItem(
    icon: String, label: String, count: Int, selected: Boolean, color: Color,
    onClick: () -> Unit, onLongClick: () -> Unit,
) {
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .background(if (selected) color.copy(alpha = 0.22f) else Color.Transparent)
            .border(if (selected) 1.5.dp else 0.dp, if (selected) color else Color.Transparent, RoundedCornerShape(10.dp))
            .combinedClickable(onClick = onClick, onLongClick = onLongClick)
            .padding(horizontal = 10.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(icon, color = color, fontSize = 15.sp)
        Spacer(Modifier.width(8.dp))
        Text(
            label, color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.SemiBold,
            maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f)
        )
        Text("$count", color = Muted, fontSize = 12.sp)
    }
}

@Composable
private fun Centered(msg: String) {
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Text(msg, color = Muted, textAlign = TextAlign.Center, fontSize = 16.sp)
    }
}

@Composable
private fun PadPages(vm: SoundPadViewModel, pads: List<Pad>) {
    val pages = (pads.size + PER_PAGE - 1) / PER_PAGE
    val pager = rememberPagerState(pageCount = { pages })
    Column(Modifier.fillMaxSize()) {
        HorizontalPager(state = pager, modifier = Modifier.weight(1f), pageSpacing = 16.dp) { page ->
            val start = page * PER_PAGE
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                for (r in 0 until ROWS) {
                    Row(Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        for (c in 0 until COLS) {
                            val idx = start + r * COLS + c
                            val pad = pads.getOrNull(idx)
                            val m = Modifier.weight(1f).fillMaxHeight()
                            if (pad == null) EmptySlot(m)
                            else PadCell(vm, pad, vm.colors[pad.uri] ?: (idx % Palette.size), m)
                        }
                    }
                }
            }
        }
        if (pages > 1) {
            Row(
                Modifier.fillMaxWidth().padding(top = 8.dp),
                horizontalArrangement = Arrangement.Center
            ) {
                repeat(pages) { p ->
                    Box(
                        Modifier
                            .padding(horizontal = 4.dp)
                            .size(if (p == pager.currentPage) 10.dp else 7.dp)
                            .clip(CircleShape)
                            .background(if (p == pager.currentPage) Accent else Muted)
                    )
                }
            }
        }
    }
}

@Composable
private fun EmptySlot(modifier: Modifier) {
    Box(
        modifier
            .clip(RoundedCornerShape(14.dp))
            .background(Panel.copy(alpha = 0.4f))
    )
}

@Composable
private fun PadCell(vm: SoundPadViewModel, pad: Pad, colorIndex: Int, modifier: Modifier) {
    val haptic = LocalHapticFeedback.current
    val color = Palette[colorIndex % Palette.size]
    val state = vm.playState[pad.uri]
    val looping = vm.loops[pad.uri] == true
    val progress = vm.progress[pad.uri] ?: 0f
    val shape = RoundedCornerShape(14.dp)
    var menu by remember { mutableStateOf(false) }
    var newSet by remember { mutableStateOf(false) }
    val favorite = vm.sets.firstOrNull()?.pads?.any { it.uri == pad.uri } == true

    val fill = when (state) {
        PlayState.PLAYING -> color
        PlayState.PAUSED -> color.copy(alpha = 0.45f)
        null -> color.copy(alpha = 0.12f)
    }
    val textColor = if (state == PlayState.PLAYING) Bg else Color.White

    Column(
        modifier
            .clip(shape)
            .background(Panel)
            .background(fill)
            .border(2.dp, color, shape)
    ) {
        // Área principal: cada toque dispara o som do início.
        Box(
            Modifier
                .weight(1f)
                .fillMaxWidth()
                .clickable {
                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    vm.trigger(pad)
                }
                .padding(8.dp),
            contentAlignment = Alignment.Center
        ) {
            Text(
                pad.name, color = textColor,
                fontWeight = FontWeight.Bold, fontSize = 15.sp,
                textAlign = TextAlign.Center, maxLines = 3, overflow = TextOverflow.Ellipsis
            )
        }

        // Volume individual do pad
        val padVol = vm.padVolumes[pad.uri] ?: Gain.UNITY
        Row(
            Modifier.fillMaxWidth().height(30.dp).padding(horizontal = 8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text("VOL", color = textColor.copy(alpha = 0.7f), fontSize = 10.sp, fontWeight = FontWeight.Bold)
            Slider(
                value = padVol,
                onValueChange = { vm.setPadVolume(pad, snapUnity(it)) },
                modifier = Modifier.weight(1f).padding(horizontal = 4.dp),
                colors = SliderDefaults.colors(
                    thumbColor = if (state == PlayState.PLAYING) Bg else color,
                    activeTrackColor = if (state == PlayState.PLAYING) Bg else color,
                    inactiveTrackColor = Color.Black.copy(alpha = 0.35f)
                )
            )
            // Toque no valor volta para 0 dB.
            Text(
                Gain.label(padVol), color = textColor.copy(alpha = 0.85f),
                fontSize = 11.sp, textAlign = TextAlign.End,
                modifier = Modifier.width(44.dp).clickable { vm.resetPadVolume(pad) }
            )
        }

        // Barra de progresso
        Box(Modifier.fillMaxWidth().height(3.dp).background(Color.Black.copy(alpha = 0.25f))) {
            Box(
                Modifier.fillMaxHeight().fillMaxWidth(progress.coerceIn(0f, 1f))
                    .background(if (state == PlayState.PLAYING) Bg else color)
            )
        }

        // Controles individuais
        Row(
            Modifier.fillMaxWidth().background(Color.Black.copy(alpha = 0.35f)),
            horizontalArrangement = Arrangement.SpaceEvenly,
            verticalAlignment = Alignment.CenterVertically
        ) {
            PadControl(
                if (state == PlayState.PAUSED) "▶" else "❚❚",
                enabled = state != null
            ) { vm.togglePause(pad) }
            PadControl("■", enabled = state != null) { vm.stop(pad.uri) }
            PadControl("↻", enabled = true, active = looping, activeColor = color) { vm.toggleLoop(pad) }
            PadControl(
                if (favorite) "★" else "☆", enabled = true,
                tint = if (favorite) Palette[2] else Color.White
            ) { vm.toggleFavorite(pad) }
            Box {
                PadControl("⋯", enabled = true, tint = color) { menu = true }
                DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                    Text("Cor", color = Muted, fontSize = 12.sp, modifier = Modifier.padding(horizontal = 12.dp))
                    Row(
                        Modifier.padding(horizontal = 8.dp, vertical = 6.dp),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Palette.forEachIndexed { i, c ->
                            Box(
                                Modifier
                                    .size(30.dp)
                                    .clip(CircleShape)
                                    .background(c)
                                    .border(if (i == colorIndex % Palette.size) 3.dp else 0.dp, Color.White, CircleShape)
                                    .clickable { vm.setColor(pad, i); menu = false }
                            )
                        }
                    }
                    HorizontalDivider()
                    Text(
                        "Conjuntos", color = Muted, fontSize = 12.sp,
                        modifier = Modifier.padding(start = 12.dp, top = 6.dp)
                    )
                    vm.sets.forEach { set ->
                        val inSet = set.pads.any { it.uri == pad.uri }
                        DropdownMenuItem(
                            text = { Text(if (set.id == SoundPadViewModel.FAV) "★ Favoritos" else set.name) },
                            leadingIcon = { Checkbox(checked = inSet, onCheckedChange = null) },
                            onClick = { vm.toggleInSet(set.id, pad) }
                        )
                    }
                    DropdownMenuItem(
                        text = { Text("+ Novo conjunto com esta trilha", color = Accent) },
                        onClick = { menu = false; newSet = true }
                    )
                }
            }
        }
    }

    if (newSet) {
        NameDialog(
            title = "Novo conjunto",
            initial = "",
            onDismiss = { newSet = false },
            onConfirm = { vm.createSetWith(it, pad); newSet = false }
        )
    }
}

@Composable
private fun PadControl(
    symbol: String,
    enabled: Boolean,
    active: Boolean = false,
    activeColor: Color = Accent,
    tint: Color? = null,
    onClick: () -> Unit,
) {
    val c = when {
        tint != null -> tint
        active -> activeColor
        enabled -> Color.White
        else -> Color.White.copy(alpha = 0.3f)
    }
    Box(
        Modifier
            .clip(RoundedCornerShape(8.dp))
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = 6.dp, vertical = 6.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(symbol, color = c, fontSize = 16.sp, fontWeight = FontWeight.Bold)
    }
}


/** Gruda o slider em 0 dB quando passa perto. */
private fun snapUnity(x: Float) = if (kotlin.math.abs(x - Gain.UNITY) < 0.025f) Gain.UNITY else x

@Composable
private fun AutoLevelChip(vm: SoundPadViewModel) {
    val on = vm.autoLevel.value
    val shape = RoundedCornerShape(50)
    Box(
        Modifier
            .clip(shape)
            .background(if (on) Accent.copy(alpha = 0.18f) else Color.Transparent)
            .border(1.5.dp, if (on) Accent else Muted, shape)
            .clickable { vm.toggleAutoLevel() }
            .padding(horizontal = 12.dp, vertical = 6.dp)
    ) {
        val n = vm.analyzing.intValue
        Text(
            if (on && n > 0) "AUTO NÍVEL · analisando $n" else if (on) "AUTO NÍVEL ✓" else "AUTO NÍVEL ✗",
            color = if (on) Accent else Muted, fontSize = 12.sp, fontWeight = FontWeight.Bold
        )
    }
}

/** Medidor do sinal que sai do app (é o que chega no PC). Escala em dB: -48 a 0. */
@Composable
private fun LevelMeter(level: Float, modifier: Modifier) {
    val db = Gain.linearToDb(level)
    val frac = ((db + 48f) / 48f).coerceIn(0f, 1f)
    val c = when {
        db > -1f -> Palette[0]    // perto de distorcer
        db > -9f -> Palette[2]    // forte
        else -> Palette[3]        // ok
    }
    Box(modifier.clip(RoundedCornerShape(4.dp)).background(Color.Black)) {
        Box(Modifier.fillMaxHeight().fillMaxWidth(frac).background(c))
        // marcas de -18 e -6 dB
        Row(Modifier.fillMaxSize()) {
            Spacer(Modifier.weight(30f)); Box(Modifier.width(1.dp).fillMaxHeight().background(Muted))
            Spacer(Modifier.weight(12f)); Box(Modifier.width(1.dp).fillMaxHeight().background(Muted))
            Spacer(Modifier.weight(6f))
        }
    }
}
