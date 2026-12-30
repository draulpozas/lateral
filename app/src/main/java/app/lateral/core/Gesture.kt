package app.lateral.core

enum class Swipe { IGNORE, SWITCH, DRAG }

/**
 * Qué hace un deslizamiento horizontal que empieza en una pieza del dock.
 * [inward]: el dedo va del dock hacia el centro de la pantalla.
 */
fun swipeAction(progress: Float, opens: Boolean, inward: Boolean): Swipe = when {
    progress >= 1f -> if (!inward) Swipe.DRAG else if (opens) Swipe.SWITCH else Swipe.IGNORE
    progress > 0f -> Swipe.DRAG
    opens && inward -> Swipe.DRAG
    else -> Swipe.IGNORE
}

/** Al soltar: ¿queda abierto? [velocity] en anchos de panel por segundo, positiva hacia abrir. */
fun settlesOpen(from: Float, progress: Float, velocity: Float): Boolean = when {
    velocity > 1.2f -> true
    velocity < -1.2f -> false
    from < 0.5f -> progress > 0.3f
    else -> progress > 0.7f
}

data class Reordered(val order: List<String>, val offset: Float, val shift: Float)

/**
 * Mueve [id] dentro de [order] según lo que se ha arrastrado.
 * Cambia de sitio al pasar la mitad del vecino. [offset] es lo que queda por
 * dibujar y [shift] lo que ya ha absorbido el cambio de posición.
 */
fun reorder(order: List<String>, id: String, dragged: Float, size: (String) -> Float): Reordered {
    val list = order.toMutableList()
    var i = list.indexOf(id)
    if (i < 0) return Reordered(order, 0f, 0f)
    var off = dragged
    while (i < list.lastIndex && off > size(list[i + 1]) / 2) {
        off -= size(list[i + 1]); list[i] = list[i + 1]; list[++i] = id
    }
    while (i > 0 && -off > size(list[i - 1]) / 2) {
        off += size(list[i - 1]); list[i] = list[i - 1]; list[--i] = id
    }
    return Reordered(list, off, dragged - off)
}
