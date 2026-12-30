package app.lateral.data

import android.annotation.SuppressLint
import android.content.Context
import android.location.Geocoder
import android.location.Location
import android.location.LocationManager
import android.os.CancellationSignal
import android.util.Log
import androidx.core.location.LocationManagerCompat
import app.lateral.R
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.coroutines.resume

fun locationEnabled(context: Context) = LocationManagerCompat.isLocationEnabled(context.getSystemService(LocationManager::class.java))

/** Ubicación aproximada, o null si no se consigue. Requiere el permiso. */
@SuppressLint("MissingPermission")
suspend fun currentLocation(context: Context): Location? = try {
    val manager = context.getSystemService(LocationManager::class.java)
    val sources = listOf("fused", LocationManager.NETWORK_PROVIDER, LocationManager.GPS_PROVIDER)
        .filter { it in manager.allProviders && manager.isProviderEnabled(it) }
    val last = sources.mapNotNull { manager.getLastKnownLocation(it) }.maxByOrNull { it.time }
    if (last != null && System.currentTimeMillis() - last.time < 30 * 60_000L) last
    else sources.firstNotNullOfOrNull { ask(context, manager, it) } ?: last
} catch (e: SecurityException) {
    Log.w("Lateral", "Ubicación", e)
    null
}

@SuppressLint("MissingPermission")
private suspend fun ask(context: Context, manager: LocationManager, source: String): Location? = withTimeoutOrNull(15_000) {
    suspendCancellableCoroutine { wait ->
        val signal = CancellationSignal()
        wait.invokeOnCancellation { signal.cancel() }
        LocationManagerCompat.getCurrentLocation(manager, source, signal, context.mainExecutorCompat()) { if (wait.isActive) wait.resume(it) }
    }
}

private fun Context.mainExecutorCompat() = androidx.core.content.ContextCompat.getMainExecutor(this)

/** El nombre del sitio, si el móvil sabe decirlo. */
suspend fun placeName(context: Context, at: Location): String = withContext(Dispatchers.IO) {
    try {
        @Suppress("DEPRECATION")
        Geocoder(context, context.speech).getFromLocation(at.latitude, at.longitude, 1)?.firstOrNull()?.let { it.locality ?: it.subAdminArea }
    } catch (e: Exception) {
        Log.w("Lateral", "Nombre del sitio", e)
        null
    } ?: context.getString(R.string.your_location)
}
