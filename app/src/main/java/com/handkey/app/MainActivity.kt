package com.handkey.app

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.provider.Settings
import android.view.inputmethod.InputMethodManager
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.animation.Crossfade
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay

private val Scheme = darkColorScheme(
    primary = Color(0xFFFFC46B), onPrimary = Color(0xFF2A1B00),
    primaryContainer = Color(0xFF4A3510), onPrimaryContainer = Color(0xFFFFDFAE),
    secondaryContainer = Color(0xFF3B3222), onSecondaryContainer = Color(0xFFFFDFAE),
    background = Color(0xFF0F1215), onBackground = Color(0xFFECEEF0),
    surface = Color(0xFF0F1215), onSurface = Color(0xFFECEEF0),
    surfaceVariant = Color(0xFF23282D), onSurfaceVariant = Color(0xFFA3ABB3),
    surfaceContainer = Color(0xFF171B1F), outline = Color(0xFF4A5259), outlineVariant = Color(0xFF2C3238)
)
private val Card = RoundedCornerShape(24.dp)
private val Small = RoundedCornerShape(14.dp)

class History(start: List<Stroke>) {
    var cur by mutableStateOf(start)
    var undo by mutableStateOf(listOf<List<Stroke>>())
    var redo by mutableStateOf(listOf<List<Stroke>>())

    fun commit(before: List<Stroke>, after: List<Stroke>) {
        undo = (undo + listOf(before)).takeLast(60); redo = emptyList(); cur = after
    }
    fun back() { if (undo.isNotEmpty()) { redo = redo + listOf(cur); cur = undo.last(); undo = undo.dropLast(1) } }
    fun forward() { if (redo.isNotEmpty()) { undo = undo + listOf(cur); cur = redo.last(); redo = redo.dropLast(1) } }
}

class MainActivity : ComponentActivity() {
    private val tab = mutableIntStateOf(0)
    private val status = mutableIntStateOf(0)
    private val version = mutableIntStateOf(0)
    private var pending = false
    private val imm get() = getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager
    private val onStore: () -> Unit = { version.intValue++ }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Store.init(this)
        Store.listeners.add(onStore)
        val bar = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT)
        enableEdgeToEdge(bar, bar)
        setContent {
            MaterialTheme(colorScheme = Scheme) {
                LaunchedEffect(Unit) { while (true) { refresh(); delay(700) } }
                App(tab.intValue, { tab.intValue = it }, version.intValue, status.intValue, ::activate)
            }
        }
    }

    override fun onDestroy() {
        Store.listeners.remove(onStore)
        super.onDestroy()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        if (intent.getBooleanExtra("edit", false)) tab.intValue = 0
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (!hasFocus) return
        refresh()
        if (pending && status.intValue == 1) imm.showInputMethodPicker()
        pending = false
    }

    private fun refresh() {
        val current = Settings.Secure.getString(contentResolver, Settings.Secure.DEFAULT_INPUT_METHOD).orEmpty()
        status.intValue = when {
            current.startsWith("$packageName/") -> 2
            imm.enabledInputMethodList.any { it.packageName == packageName } -> 1
            else -> 0
        }
    }

    private fun activate() {
        refresh()
        if (status.intValue == 0) {
            pending = true
            startActivity(Intent(Settings.ACTION_INPUT_METHOD_SETTINGS))
        } else imm.showInputMethodPicker()
    }
}

@Composable
fun Icon24(d: String, color: Color, size: Dp = 24.dp) {
    val ink = remember { Ink() }
    Canvas(Modifier.size(size)) {
        drawIntoCanvas { ink.icon(it.nativeCanvas, d, this.size.width / 2, this.size.height / 2, this.size.width, color.toArgb()) }
    }
}

@Composable
fun App(tab: Int, setTab: (Int) -> Unit, version: Int, status: Int, activate: () -> Unit) {
    var sym by rememberSaveable { mutableStateOf('A') }
    val histories = remember { HashMap<Char, History>() }
    Scaffold(
        bottomBar = {
            NavigationBar {
                listOf("Редактор" to Icons.EDIT, "Живое превью" to Icons.EYE).forEachIndexed { i, (name, icon) ->
                    NavigationBarItem(
                        selected = tab == i,
                        onClick = { setTab(i) },
                        icon = { Icon24(icon, if (tab == i) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant) },
                        label = { Text(name) }
                    )
                }
            }
        }
    ) { pad ->
        Crossfade(tab, Modifier.padding(pad).consumeWindowInsets(pad).fillMaxSize(), label = "tab") {
            if (it == 0) Editor(sym, { c -> sym = c }, histories, version) else Preview(version, status, activate)
        }
    }
}

@Composable
fun Editor(sym: Char, setSym: (Char) -> Unit, histories: HashMap<Char, History>, version: Int) {
    val h = histories.getOrPut(sym) { History(Store[sym]?.strokes ?: emptyList()) }
    var width by rememberSaveable { mutableFloatStateOf(.065f) }
    var eraser by rememberSaveable { mutableStateOf(false) }
    val scheme = MaterialTheme.colorScheme
    val gi = Sym.groupOf(sym)
    val group = Sym.groups[gi]
    val done = remember(version) { Sym.all.count { Store[it] != null } }

    Column(Modifier.fillMaxSize().padding(top = 12.dp, bottom = 12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 20.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("Мой почерк", fontSize = 24.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
            Text("$done из ${Sym.all.length}", color = scheme.primary, fontSize = 15.sp)
        }
        LazyRow(contentPadding = PaddingValues(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            items(Sym.groups) { g ->
                FilterChip(selected = g === group, onClick = { setSym(g.chars.firstOrNull { Store[it] == null } ?: g.chars[0]) }, label = { Text(g.title) })
            }
        }
        val list = rememberLazyListState()
        LaunchedEffect(sym) { list.animateScrollToItem((group.chars.indexOf(sym) - 2).coerceAtLeast(0)) }
        LazyRow(state = list, contentPadding = PaddingValues(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            items(group.chars.toList()) { c -> Cell(c, c == sym, version) { setSym(c) } }
        }
        Box(Modifier.weight(1f).fillMaxWidth().padding(horizontal = 16.dp), contentAlignment = Alignment.Center) {
            Board(sym, h, width, eraser)
        }
        Text(
            "Работает сразу на: ${group.langs}  ·  сохраняется само", color = scheme.onSurfaceVariant, fontSize = 13.sp,
            modifier = Modifier.padding(horizontal = 20.dp)
        )
        Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            fun save() = Store.put(sym, h.cur)
            val m = Modifier.weight(1f)
            Tool(Icons.EDIT, "Перо", !eraser, true, m) { eraser = false }
            Tool(Icons.ERASER, "Ластик", eraser, true, m) { eraser = true }
            Tool(Icons.UNDO, "Назад", false, h.undo.isNotEmpty(), m) { h.back(); save() }
            Tool(Icons.REDO, "Вперёд", false, h.redo.isNotEmpty(), m) { h.forward(); save() }
            Tool(Icons.TRASH, "Стереть", false, h.cur.isNotEmpty(), m) { h.commit(h.cur, emptyList()); save() }
        }
        Row(Modifier.fillMaxWidth().padding(horizontal = 20.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(36.dp), contentAlignment = Alignment.Center) {
                Canvas(Modifier.size(36.dp)) { drawCircle(scheme.primary, radius = width * 130.dp.toPx()) }
            }
            Slider(value = width, onValueChange = { width = it }, valueRange = .02f..0.12f, modifier = Modifier.weight(1f).padding(horizontal = 12.dp))
            Button(onClick = { setSym(next(sym)) }, shape = Small) { Text("Дальше") }
        }
    }
}

private fun next(c: Char): Char {
    val a = Sym.all
    val i = a.indexOf(c)
    for (k in 1 until a.length) a[(i + k) % a.length].let { if (Store[it] == null) return it }
    return a[(i + 1) % a.length]
}

@Composable
fun Tool(icon: String, name: String, active: Boolean, enabled: Boolean, modifier: Modifier, onClick: () -> Unit) {
    val s = MaterialTheme.colorScheme
    val bg by animateColorAsState(if (active) s.primaryContainer else s.surfaceContainer, label = "tool")
    val fg = if (active) s.primary else if (enabled) s.onSurface else s.outline
    Column(
        modifier.clip(Small).background(bg).clickable(enabled = enabled, onClick = onClick).padding(vertical = 9.dp),
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        Icon24(icon, fg, 22.dp)
        Text(name, color = fg, fontSize = 11.sp, maxLines = 1)
    }
}

@Composable
fun Cell(c: Char, selected: Boolean, version: Int, onClick: () -> Unit) {
    val s = MaterialTheme.colorScheme
    val ink = remember { Ink() }
    val sc by animateFloatAsState(if (selected) 1f else .92f, label = "cell")
    val line by animateColorAsState(if (selected) s.primary else Color.Transparent, label = "line")
    val drawn = remember(version, c) { Store[c] != null }
    Canvas(
        Modifier.size(52.dp).scale(sc).clip(Small).background(if (drawn) s.surfaceVariant else s.surfaceContainer)
            .border(2.dp, line, Small).clickable(onClick = onClick)
    ) {
        ink.color((if (drawn) s.primary else s.onSurfaceVariant).toArgb())
        if (version >= 0) drawIntoCanvas { ink.centered(it.nativeCanvas, c, size.width / 2, size.height / 2, 17.dp.toPx(), size.width * .8f) }
    }
}

@Composable
@OptIn(ExperimentalComposeUiApi::class)
fun Board(sym: Char, h: History, width: Float, eraser: Boolean) {
    val s = MaterialTheme.colorScheme
    val ink = remember { Ink() }
    val live = remember(sym) { ArrayList<Float>() }
    var tick by remember { mutableIntStateOf(0) }
    var rub by remember(sym) { mutableStateOf<Offset?>(null) }
    val glyph = remember(h.cur) { Glyph(h.cur) }
    val dash = remember { PathEffect.dashPathEffect(floatArrayOf(14f, 12f)) }
    Canvas(
        Modifier.aspectRatio(1f).clip(Card).background(s.surfaceContainer).border(1.dp, s.outlineVariant, Card)
            .pointerInput(sym, eraser, width) {
                awaitEachGesture {
                    val d = awaitFirstDown()
                    d.consume()
                    val k = size.width.toFloat()
                    val before = h.cur
                    var last = d.position / k
                    live.clear()
                    fun add(p: Offset) {
                        val q = Offset((p.x / k).coerceIn(0f, 1f), (p.y / k).coerceIn(0f, 1f))
                        if (eraser) { h.cur = Vec.erase(h.cur, last.x, last.y, q.x, q.y, .035f); rub = q * k }
                        else { live.add(q.x); live.add(q.y) }
                        last = q
                    }
                    add(d.position)
                    tick++
                    while (true) {
                        val ch = awaitPointerEvent().changes.firstOrNull { it.id == d.id } ?: break
                        ch.historical.forEach { add(it.position) }
                        add(ch.position)
                        ch.consume()
                        tick++
                        if (!ch.pressed) break
                    }
                    rub = null
                    val after = if (eraser) h.cur else before + Stroke(width, Vec.finish(live))
                    live.clear()
                    tick++
                    if (after !== before) { h.commit(before, after); Store.put(sym, after) }
                }
            }
    ) {
        val k = size.width
        fun guide(y: Float, c: Color, solid: Boolean) =
            drawLine(c, Offset(0f, y * k), Offset(k, y * k), 1.5.dp.toPx(), pathEffect = if (solid) null else dash)
        guide(Ink.TOP, s.outline, false)
        guide(Ink.MID, s.outlineVariant, false)
        guide(Ink.BASE, s.primary.copy(alpha = .55f), true)
        drawIntoCanvas {
            val cv = it.nativeCanvas
            ink.text.color = s.onSurface.copy(alpha = if (h.cur.isEmpty()) .13f else .05f).toArgb()
            ink.text.textSize = k * Ink.FALLBACK
            cv.drawText(sym.toString(), (k - ink.text.measureText(sym.toString())) / 2, Ink.BASE * k, ink.text)
            ink.text.color = s.onSurfaceVariant.toArgb()
            ink.text.textSize = 11.sp.toPx()
            val x = 12.dp.toPx()
            val up = 5.dp.toPx()
            cv.drawText("верх", x, Ink.TOP * k - up, ink.text)
            cv.drawText("середина", x, Ink.MID * k - up, ink.text)
            cv.drawText("база", x, Ink.BASE * k - up, ink.text)
            ink.stroke.color = s.onSurface.toArgb()
            glyph.draw(cv, 0f, 0f, k, ink.stroke)
            if (tick >= 0 && live.isNotEmpty()) {
                ink.stroke.strokeWidth = width * k
                cv.drawPath(smoothPath(live.toFloatArray(), k), ink.stroke)
            }
        }
        rub?.let { drawCircle(s.primary.copy(alpha = .35f), .035f * k, it) }
    }
}

@Composable
fun HandText(text: String, box: Dp, version: Int, color: Color = MaterialTheme.colorScheme.onSurface) {
    val ink = remember { Ink() }
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val d = LocalDensity.current
        val b = with(d) { box.toPx() }
        val w = with(d) { maxWidth.toPx() }
        val lines = remember(text, version, b, w) { ink.wrap(text, b, w) }
        Canvas(Modifier.fillMaxWidth().height(box * (lines.size * .95f + .1f))) {
            ink.color(color.toArgb())
            drawIntoCanvas {
                lines.forEachIndexed { i, l ->
                    var x = 0f
                    for (c in l) x += ink.draw(it.nativeCanvas, c, x, b * (i * .95f + .75f), b)
                }
            }
        }
    }
}

@Composable
fun Panel(title: String, content: @Composable () -> Unit) {
    val s = MaterialTheme.colorScheme
    Column(Modifier.fillMaxWidth().clip(Card).background(s.surfaceContainer).padding(18.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(title, color = s.onSurfaceVariant, fontSize = 13.sp)
        content()
    }
}

@Composable
fun Preview(version: Int, status: Int, activate: () -> Unit) {
    val s = MaterialTheme.colorScheme
    var text by rememberSaveable { mutableStateOf("") }
    val tint by animateColorAsState(if (status == 2) s.surfaceContainer else s.primaryContainer, label = "tint")
    Column(
        Modifier.fillMaxSize().imePadding().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        Column(Modifier.fillMaxWidth().clip(Card).background(tint).padding(18.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon24(if (status == 2) Icons.CHECK else Icons.KEYS, s.primary)
                Spacer(Modifier.width(12.dp))
                Text(
                    when (status) {
                        2 -> "Твоя клавиатура работает"
                        1 -> "Включена — осталось выбрать её в списке"
                        else -> "Включи «Мой почерк» в списке клавиатур"
                    }, fontSize = 16.sp, modifier = Modifier.weight(1f)
                )
            }
            Button(
                onClick = activate, shape = Small, modifier = Modifier.fillMaxWidth().height(54.dp),
                colors = if (status == 2) ButtonDefaults.buttonColors(containerColor = s.surfaceVariant, contentColor = s.onSurface) else ButtonDefaults.buttonColors()
            ) { Text(if (status == 2) "Сменить клавиатуру" else "Поставить мою клавиатуру", fontSize = 16.sp, fontWeight = FontWeight.SemiBold) }
        }
        Panel("Попробуй") {
            OutlinedTextField(
                value = text, onValueChange = { text = it }, shape = Small,
                placeholder = { Text("Нажми и печатай") },
                modifier = Modifier.fillMaxWidth().onFocusChanged { if (it.isFocused && status != 2) activate() }
            )
            if (text.isNotEmpty()) HandText(text, 46.dp, version, s.primary)
        }
        Panel("Русский") { HandText("Съешь ещё этих мягких французских булок, да выпей чаю!", 42.dp, version) }
        Panel("Українська") { HandText("Щастям б'єш жук їх глицю в фон й ґедзь пріч.", 42.dp, version) }
        Panel("English") { HandText("The quick brown fox jumps over the lazy dog, 0123456789", 42.dp, version) }
        Panel("Тема клавиатуры") {
            var theme by remember { mutableIntStateOf(Store.theme) }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf("Как в системе", "Тёмная", "Светлая").forEachIndexed { i, n ->
                    FilterChip(selected = theme == i, onClick = { theme = i; Store.theme = i }, label = { Text(n) })
                }
            }
        }
    }
}
