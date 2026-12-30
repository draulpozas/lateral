package app.lateral.data

import android.app.Application
import android.content.ComponentName
import android.media.MediaMetadata
import android.media.session.MediaController
import android.media.session.MediaSession
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.os.SystemClock
import android.util.Log
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import kotlinx.coroutines.awaitCancellation

/** Lo que suena, o lo último que sonaba si está en pausa. [length]: en milisegundos; 0 si no se sabe. */
class Playing(
    val app: String,
    val title: String,
    val by: String,
    val cover: ImageBitmap?,
    val on: Boolean,
    val length: Long,
    val canNext: Boolean,
    val canBack: Boolean,
    private val position: Long,
    private val at: Long,
    private val speed: Float,
) {
    /** Por dónde va, de 0 a 1. Las apps solo avisan de los cambios: entre uno y otro, se calcula. */
    fun progress(now: Long): Float {
        if (length <= 0) return 0f
        val p = position + if (on) ((now - at).coerceAtLeast(0) * speed).toLong() else 0L
        return (p.toFloat() / length).coerceIn(0f, 1f)
    }
}

/** El audio de cualquier app. Android solo lo enseña a quien tiene el permiso de las notificaciones. */
@Stable
class Audio(app: Application) {
    var now by mutableStateOf<Playing?>(null); private set

    private val manager = app.getSystemService(MediaSessionManager::class.java)
    private val me = ComponentName(app, Notices::class.java)
    private val watched = LinkedHashMap<MediaSession.Token, Pair<MediaController, MediaController.Callback>>()
    private var current: MediaController? = null

    /** Sigue el audio hasta que se cancela. */
    suspend fun listen() {
        val changed = MediaSessionManager.OnActiveSessionsChangedListener { watch(it.orEmpty()) }
        try {
            manager.addOnActiveSessionsChangedListener(changed, me)
            watch(manager.getActiveSessions(me))
        } catch (e: SecurityException) {
            Log.w("Lateral", "Audio", e)
            now = null
            return
        }
        try {
            awaitCancellation()
        } finally {
            manager.removeOnActiveSessionsChangedListener(changed)
            watched.values.forEach { (c, callback) -> c.unregisterCallback(callback) }
            watched.clear()
        }
    }

    /** [list] viene con lo más reciente primero. */
    private fun watch(list: List<MediaController>) {
        val old = LinkedHashMap(watched)
        watched.clear()
        for (c in list) watched[c.sessionToken] = old.remove(c.sessionToken) ?: (c to object : MediaController.Callback() {
            override fun onPlaybackStateChanged(state: PlaybackState?) = refresh()
            override fun onMetadataChanged(metadata: MediaMetadata?) = refresh()
            override fun onSessionDestroyed() {
                watched.remove(c.sessionToken)
                refresh()
            }
        }.also(c::registerCallback))
        old.values.forEach { (c, callback) -> c.unregisterCallback(callback) }
        refresh()
    }

    /** Manda lo que está sonando; si no suena nada, sigue lo que ya se enseñaba. */
    private fun refresh() {
        val all = watched.values.map { it.first }
        val c = all.firstOrNull { it.playbackState.on }
            ?: all.firstOrNull { it.sessionToken == current?.sessionToken && it.hasTitle }
            ?: all.firstOrNull { it.hasTitle }
        current = c
        now = c?.let(::read)
    }

    private val PlaybackState?.on get() = this != null && (state == PlaybackState.STATE_PLAYING || state == PlaybackState.STATE_BUFFERING)
    private val MediaController.hasTitle get() = !metadata?.description?.title.isNullOrBlank()

    private fun read(c: MediaController): Playing {
        val m = c.metadata
        val s = c.playbackState
        val can = s?.actions ?: 0L
        fun text(vararg keys: String) = keys.firstNotNullOfOrNull { k -> m?.getText(k)?.toString()?.ifBlank { null } }
        fun image(vararg keys: String) = keys.firstNotNullOfOrNull { k -> m?.getBitmap(k) }
        return Playing(
            app = c.packageName,
            title = text(MediaMetadata.METADATA_KEY_DISPLAY_TITLE, MediaMetadata.METADATA_KEY_TITLE).orEmpty(),
            by = text(MediaMetadata.METADATA_KEY_ARTIST, MediaMetadata.METADATA_KEY_DISPLAY_SUBTITLE, MediaMetadata.METADATA_KEY_ALBUM_ARTIST, MediaMetadata.METADATA_KEY_ALBUM).orEmpty(),
            cover = image(MediaMetadata.METADATA_KEY_ALBUM_ART, MediaMetadata.METADATA_KEY_ART, MediaMetadata.METADATA_KEY_DISPLAY_ICON)?.asImageBitmap(),
            on = s.on,
            length = m?.getLong(MediaMetadata.METADATA_KEY_DURATION) ?: 0L,
            canNext = can and NEXT != 0L,
            canBack = can and BACK != 0L,
            position = s?.position ?: 0L,
            at = s?.lastPositionUpdateTime?.takeIf { it > 0 } ?: SystemClock.elapsedRealtime(),
            speed = s?.playbackSpeed ?: 1f,
        )
    }

    fun toggle() {
        val c = current ?: return
        if (c.playbackState.on) c.transportControls.pause() else c.transportControls.play()
    }

    /** Lo siguiente o, si la app no pasa de pista (los pódcast, por ejemplo), un salto adelante. */
    fun next() {
        val c = current ?: return
        if ((c.playbackState?.actions ?: 0L) and PlaybackState.ACTION_SKIP_TO_NEXT != 0L) c.transportControls.skipToNext() else c.transportControls.fastForward()
    }

    fun back() {
        val c = current ?: return
        if ((c.playbackState?.actions ?: 0L) and PlaybackState.ACTION_SKIP_TO_PREVIOUS != 0L) c.transportControls.skipToPrevious() else c.transportControls.rewind()
    }

    private companion object {
        const val NEXT = PlaybackState.ACTION_SKIP_TO_NEXT or PlaybackState.ACTION_FAST_FORWARD
        const val BACK = PlaybackState.ACTION_SKIP_TO_PREVIOUS or PlaybackState.ACTION_REWIND
    }
}
