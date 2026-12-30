package app.lateral.ui

import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.tween
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.pointer.AwaitPointerEventScope
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerId
import androidx.compose.ui.input.pointer.PointerInputChange
import androidx.compose.ui.input.pointer.PointerInputScope
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.unit.Velocity
import app.lateral.core.*
import app.lateral.data.Store
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import java.time.LocalDate
import kotlin.math.abs

enum class Mode { NORMAL, DOCK, HOME }

sealed interface Page {
    /** [folder]: carpeta desde la que se ha pedido, si la hay. */
    data class AppMenu(val app: String, val folder: String? = null) : Page
    data class Folder(val item: DockItem) : Page
    /** [row]: fila del inicio a la que va la app; null es el dock. */
    data class Pick(val row: String?) : Page
    data object AddHome : Page
    data object Widgets : Page
    data object Cities : Page
    data object WeatherSetup : Page
    data object AudioSetup : Page
    /** Elegir cuál de las apps de audio se abre. */
    data class AudioPick(val apps: List<String>) : Page
    /** Los eventos de un día. */
    data class Day(val date: LocalDate) : Page
    /** Qué calendarios se enseñan. */
    data object CalendarSetup : Page
    data object Hidden : Page
    data object HidePick : Page
    /** Modo oscuro y color de fondo. */
    data object Aspect : Page
    data class PieceColor(val item: DockItem) : Page
}

/** Dónde está cada pieza en pantalla ahora mismo. */
class Cells {
    private val at = HashMap<String, LayoutCoordinates>()
    var root: LayoutCoordinates? = null

    operator fun set(id: String, c: LayoutCoordinates) { at[id] = c }
    fun remove(id: String) { at.remove(id) }
    fun height(id: String) = at[id]?.takeIf { it.isAttached }?.size?.height ?: 0
    fun top(id: String): Float? {
        val r = root?.takeIf { it.isAttached } ?: return null
        val c = at[id]?.takeIf { it.isAttached } ?: return null
        return r.localPositionOf(c, Offset.Zero).y
    }
    fun center(id: String): Offset? {
        val r = root?.takeIf { it.isAttached } ?: return null
        val c = at[id]?.takeIf { it.isAttached } ?: return null
        return r.localPositionOf(c, Offset(c.size.width / 2f, c.size.height / 2f))
    }
    fun hit(p: Offset): String? {
        val r = root?.takeIf { it.isAttached } ?: return null
        return at.entries.firstOrNull { (_, c) -> c.isAttached && r.localBoundingBoxOf(c).contains(p) }?.key
    }
}

/** Lo que cede el buscador al tirar de él, y a partir de dónde se queda. */
private const val PULL = .6f
private const val PULLED = .7f

private val Settle = CubicBezierEasing(.2f, .8f, .2f, 1f)

/** Estado de la pantalla y todo lo que hace el dedo sobre ella. */
@Stable
class Control(private val store: Store) {
    /** 0 cerrado, 1 abierto. Leer solo al colocar o dibujar, para no recomponer en cada fotograma. */
    var progress by mutableFloatStateOf(0f); private set
    var openId by mutableStateOf(ALL_APPS_ID); private set
    var mode by mutableStateOf(Mode.NORMAL)
    var page by mutableStateOf<Page?>(null)
    var query by mutableStateOf("")
    var lifted by mutableStateOf<String?>(null); private set
    var liftX by mutableFloatStateOf(0f); private set
    var liftY by mutableFloatStateOf(0f); private set

    /** Día alrededor del que está el calendario; null es hoy. */
    var calendarDay by mutableStateOf<LocalDate?>(null)

    /** Cuánto asoma el buscador de internet: 0 nada, 1 entero. */
    var pull by mutableFloatStateOf(0f); private set
    /** El buscador se ha quedado abierto. */
    var searching by mutableStateOf(false); private set
    var webQuery by mutableStateOf("")

    val dock = Cells()
    val home = Cells()
    val folder = Cells()
    val dockScroll = ScrollState(0)
    val homeScroll = ScrollState(0)
    /** El de la carpeta abierta. */
    var folderScroll = ScrollState(0)

    // Los pone la pantalla al componerse.
    lateinit var scope: CoroutineScope
    var span = 1f
    var dockWidth = 0f
    var dockGap = 0f
    var homeGap = 0f
    var edge = 0f
    /** Alto que ocupa el buscador de internet. */
    var searchRoom = 1f
    var buzz: () -> Unit = {}

    private var motion: Job? = null
    private var landing: Job? = null
    private var pullMotion: Job? = null
    private val left get() = store.layout?.dockLeft == true
    /** Sentido de abrir: −1 hacia la izquierda, 1 hacia la derecha. */
    private val inwardX get() = if (left) 1f else -1f

    private fun opens(id: String?) = id != null && store.layout?.dock?.find { it.id == id }?.opens == true

    private fun openFolder() = store.layout?.dock?.find { it.id == openId && it.kind == DockKind.FOLDER }

    fun toggle(id: String) {
        if (progress > 0f && openId == id) return settle(0f)
        closeSearch()
        if (openId != id) query = ""
        openId = id
        settle(1f)
    }

    fun close() = settle(0f)

    private fun settle(target: Float) {
        motion?.cancel()
        // El propio Compose acorta la animación si el sistema pide menos movimiento.
        motion = scope.launch {
            animate(progress, target, animationSpec = tween(340, easing = Settle)) { v, _ -> progress = v }
            if (target == 0f) query = ""
        }
    }

    /** Tirar del inicio hacia abajo cuando ya está arriba del todo saca el buscador. */
    val pulling = object : NestedScrollConnection {
        /** Devuelve lo que ha usado de [dy]. */
        private fun drag(dy: Float): Float {
            pullMotion?.cancel()
            val before = pull
            pull = (before + dy * PULL / searchRoom).coerceIn(0f, 1f)
            if (before < PULLED && pull >= PULLED) buzz()
            return (pull - before) * searchRoom / PULL
        }

        override fun onPreScroll(available: Offset, source: NestedScrollSource) =
            if (source == NestedScrollSource.UserInput && !searching && pull > 0f && available.y < 0) Offset(0f, drag(available.y)) else Offset.Zero

        override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource): Offset {
            // Solo con el dedo: llegar arriba con el impulso no lo saca.
            if (source != NestedScrollSource.UserInput || mode != Mode.NORMAL || searching || available.y <= 0) return Offset.Zero
            drag(available.y)
            return Offset(0f, available.y)
        }

        override suspend fun onPreFling(available: Velocity): Velocity {
            if (pull == 0f || searching) return Velocity.Zero
            if (pull >= PULLED) openSearch() else closeSearch()
            return available
        }
    }

    fun openSearch() {
        searching = true
        slidePull(1f)
    }

    fun closeSearch() {
        searching = false
        webQuery = ""
        if (pull > 0f) slidePull(0f)
    }

    private fun slidePull(target: Float) {
        pullMotion?.cancel()
        pullMotion = scope.launch { animate(pull, target, animationSpec = tween(240, easing = Settle)) { v, _ -> pull = v } }
    }

    /** Al pulsar inicio: todo a su sitio. */
    fun reset() {
        page = null
        calendarDay = null
        val idle = mode == Mode.NORMAL && progress == 0f && !searching
        closeSearch()
        mode = Mode.NORMAL
        settle(0f)
        if (idle) scope.launch { homeScroll.animateScrollTo(0) }
    }

    suspend fun PointerInputScope.gestures() = awaitEachGesture {
        val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
        val inDock = if (left) down.position.x < dockWidth else down.position.x > size.width - dockWidth
        val piece = if (inDock) dock.hit(down.position) else null
        val p0 = progress
        val onHome = !inDock && p0 == 0f && mode != Mode.DOCK && !searching
        val app = if (!inDock && p0 >= 1f && mode == Mode.NORMAL && openFolder() != null) folder.hit(down.position) else null
        val holds = app != null || (piece != null && mode != Mode.DOCK) || onHome
        val tracker = VelocityTracker().apply { addPosition(down.uptimeMillis, down.position) }
        var held = true
        val limit = viewConfiguration.longPressTimeoutMillis
        val c = if (holds) withTimeoutOrNull(limit) { firstMove(down, tracker).also { held = false } }
        else firstMove(down, tracker).also { held = false }
        if (held) return@awaitEachGesture if (app != null) holdApp(down, app) else hold(down, piece)
        if (c == null) return@awaitEachGesture

        val d = c.position - down.position
        if (mode == Mode.DOCK) {
            if (piece != null && piece != ALL_APPS_ID) carry(down.id, down.position.y, c.position.y, piece, inDock = true)
            return@awaitEachGesture
        }
        if (mode == Mode.HOME || abs(d.x) <= abs(d.y)) return@awaitEachGesture
        when (swipeAction(p0, opens(piece), d.x * inwardX > 0)) {
            Swipe.IGNORE -> Unit
            Swipe.SWITCH -> {
                closeSearch()
                if (openId != piece) query = ""
                openId = piece!!
                follow(down.id) {}
            }
            Swipe.DRAG -> {
                closeSearch()
                if (p0 == 0f) { openId = piece!!; query = "" }
                motion?.cancel()
                val from = progress
                val x0 = c.position.x
                follow(down.id) {
                    tracker.addPosition(it.uptimeMillis, it.position)
                    progress = (from + (it.position.x - x0) * inwardX / span).coerceIn(0f, 1f)
                }
                val v = tracker.calculateVelocity().x * inwardX / span
                settle(if (settlesOpen(p0, progress, v)) 1f else 0f)
            }
        }
    }

    /** El primer movimiento que cuenta como tal, o null si el dedo se levanta antes. */
    private suspend fun AwaitPointerEventScope.firstMove(down: PointerInputChange, tracker: VelocityTracker): PointerInputChange? {
        while (true) {
            val c = awaitPointerEvent(PointerEventPass.Initial).changes.firstOrNull { it.id == down.id } ?: return null
            if (!c.pressed) return null
            tracker.addPosition(c.uptimeMillis, c.position)
            if ((c.position - down.position).getDistance() > viewConfiguration.touchSlop) return c
        }
    }

    /** Se queda con el dedo hasta que se levanta: nadie más recibe el gesto. */
    private suspend fun AwaitPointerEventScope.follow(id: PointerId, move: (PointerInputChange) -> Unit) {
        currentEvent.changes.forEach { it.consume() }
        while (true) {
            val e = awaitPointerEvent(PointerEventPass.Initial)
            e.changes.forEach { it.consume() }
            val c = e.changes.firstOrNull { it.id == id } ?: return
            if (!c.pressed) return
            move(c)
        }
    }

    /** Pulsación larga: entra a ordenar y ya lleva la pieza en el dedo. */
    private suspend fun AwaitPointerEventScope.hold(down: PointerInputChange, piece: String?) {
        buzz()
        closeSearch()
        val y = down.position.y
        if (piece != null) {
            close()
            mode = Mode.DOCK
            // «Apps» no se mueve: siempre va abajo.
            if (piece == ALL_APPS_ID) follow(down.id) {} else carry(down.id, y, y, piece, inDock = true)
        } else {
            val item = home.hit(down.position)
            mode = Mode.HOME
            if (item == null) follow(down.id) {} else carry(down.id, y, y, item, inDock = false)
        }
    }

    /** Pulsación larga en una app de la carpeta: si el dedo se mueve, se recoloca; si no, sale su menú. */
    private suspend fun AwaitPointerEventScope.holdApp(down: PointerInputChange, app: String) {
        buzz()
        val open = openFolder() ?: return
        val scroll = folderScroll
        val scroll0 = scroll.value
        // Las que no se ven ahora (suspendidas, por ejemplo) se quedan al final.
        val (seen, rest) = open.apps.partition { folder.center(it) != null }
        // Todas las celdas miden igual, así que los huecos no cambian al reordenar.
        val slots = seen.map { folder.center(it)!! }
        val order = seen.toMutableList()
        val from = order.indexOf(app)
        var at = from
        var finger by mutableStateOf(down.position)
        var moved = false

        fun step() {
            val center = slots[from] + (finger - down.position) + Offset(0f, (scroll.value - scroll0).toFloat())
            val to = slots.indices.minBy { (slots[it] - center).getDistanceSquared() }
            if (to != at) {
                order.add(to, order.removeAt(at))
                at = to
                store.update { l -> l.dock.find { it.id == open.id }?.let { l.putDock(it.copy(apps = order + rest)) } ?: l }
            }
            liftX = center.x - slots[at].x
            liftY = center.y - slots[at].y
        }

        lift(app)
        val auto = autoScroll(scroll, size.height.toFloat(), down.position.y, { finger.y }, ::step)
        try {
            follow(down.id) {
                finger = it.position
                if ((finger - down.position).getDistance() > viewConfiguration.touchSlop) moved = true
                if (moved) step()
            }
        } finally {
            auto.cancel()
            land()
        }
        if (!moved) page = Page.AppMenu(app, open.id)
    }

    private fun lift(id: String) {
        landing?.cancel()
        liftX = 0f
        liftY = 0f
        lifted = id
    }

    private fun land() {
        val x = liftX
        val y = liftY
        landing = scope.launch {
            animate(1f, 0f, animationSpec = tween(140)) { v, _ -> liftX = x * v; liftY = y * v }
            lifted = null
        }
    }

    /** Cerca de un borde, la lista avanza sola. Lejos de él, no hace nada. [y] tiene que leer un estado. */
    private fun autoScroll(scroll: ScrollState, bottom: Float, y0: Float, y: () -> Float, step: () -> Unit) = scope.launch {
        fun push() = when {
            abs(y() - y0) <= edge / 4 -> 0f
            y() < edge -> (y() - edge) / edge
            y() > bottom - edge -> (y() - bottom + edge) / edge
            else -> 0f
        }.coerceIn(-1f, 1f)
        snapshotFlow { push() != 0f }.collectLatest { near ->
            while (near) {
                withFrameNanos {}
                if (scroll.dispatchRawDelta(push() * edge / 6) != 0f) step()
            }
        }
    }

    private suspend fun AwaitPointerEventScope.carry(finger: PointerId, y0: Float, now: Float, id: String, inDock: Boolean) {
        val cells = if (inDock) dock else home
        val scroll = if (inDock) dockScroll else homeScroll
        val gap = if (inDock) dockGap else homeGap
        val scroll0 = scroll.value
        var y by mutableFloatStateOf(now)
        var shift = 0f

        fun step() {
            val l = store.layout ?: return
            val order = if (inDock) l.dock.map { it.id } else l.home.map { it.id }
            val dragged = y - y0 + (scroll.value - scroll0) - shift
            val r = reorder(order, id, dragged) { n -> cells.height(n).let { if (it == 0) 0f else it + gap } }
            shift += r.shift
            liftY = r.offset
            if (r.order != order) store.update { if (inDock) it.orderDock(r.order) else it.orderHome(r.order) }
        }

        motion?.cancel()
        progress = 0f
        lift(id)
        step()
        val bottom = size.height - if (inDock) dock.height(ALL_APPS_ID) else 0
        val auto = autoScroll(scroll, bottom.toFloat(), y0, { y }, ::step)
        try {
            follow(finger) { y = it.position.y; step() }
        } finally {
            auto.cancel()
            land()
        }
    }
}
