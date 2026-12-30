package app.lateral

import android.Manifest
import android.app.Activity
import android.app.SearchManager
import android.app.role.RoleManager
import android.appwidget.AppWidgetHost
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProviderInfo
import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.ComponentName
import android.content.ContentUris
import android.content.Intent
import android.content.pm.LauncherActivityInfo
import android.content.pm.PackageManager
import android.graphics.drawable.ColorDrawable
import android.net.Uri
import android.net.wifi.WifiNetworkSuggestion
import android.os.Build
import android.os.Bundle
import android.os.PersistableBundle
import android.os.SystemClock
import android.provider.CalendarContract
import android.provider.ContactsContract
import android.provider.ContactsContract.Intents.Insert
import android.provider.Settings
import android.util.Log
import android.view.View
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts.CreateDocument
import androidx.activity.result.contract.ActivityResultContracts.OpenDocument
import androidx.activity.result.contract.ActivityResultContracts.RequestPermission
import androidx.activity.result.contract.ActivityResultContracts.StartActivityForResult
import androidx.activity.result.contract.ActivityResultContracts.StartIntentSenderForResult
import androidx.annotation.RequiresApi
import androidx.annotation.StringRes
import app.lateral.core.DayEvent
import app.lateral.core.Lock
import app.lateral.core.MAX_WIDGET_DP
import app.lateral.core.MIN_WIDGET_DP
import app.lateral.core.SystemWidget
import app.lateral.core.Wifi
import app.lateral.core.linkIn
import app.lateral.core.newEventTime
import app.lateral.core.wifiIn
import app.lateral.data.AppEntry
import app.lateral.data.Notices
import app.lateral.data.Shortcut
import app.lateral.data.Store
import app.lateral.data.locationEnabled
import app.lateral.ui.Control
import app.lateral.ui.Host
import app.lateral.ui.LauncherScreen
import com.google.mlkit.common.MlKit
import com.google.mlkit.common.MlKitException
import com.google.mlkit.vision.barcode.common.Barcode
import com.google.mlkit.vision.codescanner.GmsBarcodeScannerOptions
import com.google.mlkit.vision.codescanner.GmsBarcodeScanning
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId

private const val TAG = "Lateral"
private const val HOST_ID = 1024
private const val CONFIGURE = 7

class MainActivity : ComponentActivity(), Host {
    private lateinit var store: Store
    private lateinit var ui: Control
    private lateinit var widgets: AppWidgetHost
    private lateinit var widgetManager: AppWidgetManager

    /** Widget a medio añadir, mientras el sistema pregunta. */
    private var pending: Pair<Int, AppWidgetProviderInfo>? = null
    private var askedAt = 0L

    private val calendar = registerForActivityResult(RequestPermission()) { granted ->
        store.refreshEvents()
        // Si Android ya no pregunta, la respuesta llega al instante: queda abrir los ajustes.
        if (!granted && SystemClock.elapsedRealtime() - askedAt < 400) openSettings()
    }
    private val location = registerForActivityResult(RequestPermission()) { granted ->
        if (granted) follow()
        else if (SystemClock.elapsedRealtime() - askedAt < 400) openSettings()
    }
    private val homeRole = registerForActivityResult(StartActivityForResult()) { store.checkHome() }
    private val bind = registerForActivityResult(StartActivityForResult()) { r ->
        if (r.resultCode == Activity.RESULT_OK) configure() else cancelWidget()
    }

    /** La respuesta de Android al ofrecerle una red wifi. Al cancelar no hace falta decir nada. */
    private val addNetwork = registerForActivityResult(StartActivityForResult()) { r ->
        if (Build.VERSION.SDK_INT >= 30 && r.resultCode == Activity.RESULT_OK) {
            when (r.data?.getIntegerArrayListExtra(Settings.EXTRA_WIFI_NETWORK_RESULT_LIST)?.firstOrNull()) {
                Settings.ADD_WIFI_RESULT_ADD_OR_UPDATE_FAILED -> say(R.string.wifi_failed)
                Settings.ADD_WIFI_RESULT_ALREADY_EXISTS -> say(R.string.wifi_known)
            }
        }
    }

    private val maker = registerForActivityResult(StartIntentSenderForResult()) { r -> if (r.resultCode == Activity.RESULT_OK) addMade(r.data) }

    private val copyTo = registerForActivityResult(CreateDocument("application/json")) { uri ->
        if (uri != null) store.saveCopy(uri) { say(if (it) R.string.copy_saved else R.string.copy_failed) }
    }
    private val copyFrom = registerForActivityResult(OpenDocument()) { uri ->
        if (uri != null) store.loadCopy(uri, { it in widgets.appWidgetIds && widgetManager.getAppWidgetInfo(it) != null }) {
            if (!it) say(R.string.not_a_copy)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        val dark = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT)
        enableEdgeToEdge(dark, dark)
        super.onCreate(savedInstanceState)
        store = (application as App).store
        ui = Control(store)
        widgetManager = AppWidgetManager.getInstance(this)
        widgets = AppWidgetHost(applicationContext, HOST_ID)
        dropOrphans()
        setContent { LauncherScreen(store, ui, this) }
    }

    override fun onStart() {
        super.onStart()
        try { widgets.startListening() } catch (e: RuntimeException) { Log.w(TAG, "Widgets", e) }
    }

    override fun onStop() {
        super.onStop()
        try { widgets.stopListening() } catch (e: RuntimeException) { Log.w(TAG, "Widgets", e) }
    }

    override fun onResume() {
        super.onResume()
        store.onResume()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        if (intent.hasCategory(Intent.CATEGORY_HOME) || intent.hasCategory(Intent.CATEGORY_LAUNCHER)) ui.reset()
    }

    // --- Lo que pide la pantalla

    private fun start(i: Intent): Boolean = try {
        startActivity(i)
        true
    } catch (e: ActivityNotFoundException) {
        Log.w(TAG, "Nadie abre $i", e)
        false
    }

    private fun say(@StringRes text: Int, vararg args: Any) = Toast.makeText(this, getString(text, *args), Toast.LENGTH_SHORT).show()

    override fun open(app: AppEntry) {
        if (!store.open(app)) say(R.string.cannot_open, app.label)
    }

    override fun open(shortcut: Shortcut) {
        if (!store.open(shortcut)) say(R.string.cannot_open_shortcut, shortcut.label)
    }

    override fun search(text: String): Boolean {
        val link = linkIn(text)
        if (link != null && start(Intent(Intent.ACTION_VIEW, Uri.parse(link)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))) return true
        // Cada navegador busca con el buscador que tenga elegido. Si el predeterminado no admite búsquedas, que decida Android.
        val ask = Intent(Intent.ACTION_WEB_SEARCH).putExtra(SearchManager.QUERY, text.trim()).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        val browser = packageManager.resolveActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://example.com")), 0)?.activityInfo?.packageName
        if (browser != null && start(Intent(ask).setPackage(browser))) return true
        return start(ask).also { if (!it) say(R.string.no_search_app) }
    }

    private var mlKit = false

    override fun scan() {
        try {
            if (!mlKit) MlKit.initialize(applicationContext)
            mlKit = true
            val options = GmsBarcodeScannerOptions.Builder().setBarcodeFormats(Barcode.FORMAT_QR_CODE).enableAutoZoom().build()
            GmsBarcodeScanning.getClient(this, options).startScan()
                .addOnSuccessListener { code -> if (code.contactInfo?.let(::addContact) != true) read(code.rawValue) }
                .addOnFailureListener(::scanFailed)
        } catch (e: RuntimeException) {
            scanFailed(e)
        }
    }

    /** Una dirección se abre y a una wifi se conecta. Cualquier otro texto se deja en el buscador, a la vista. */
    internal fun read(text: String?) {
        when {
            text.isNullOrBlank() -> say(R.string.qr_empty)
            linkIn(text) != null -> if (search(text)) ui.closeSearch()
            wifiIn(text) != null -> { ui.closeSearch(); join(wifiIn(text)!!) }
            else -> {
                ui.openSearch()
                ui.webQuery = text.trim().replace(Regex("\\s+"), " ")
            }
        }
    }

    /** Android pregunta si se guarda la red, y se conecta. Si no admite ese tipo de red, queda la clave copiada y se abren sus ajustes. */
    private fun join(wifi: Wifi) {
        if (Build.VERSION.SDK_INT >= 30) try {
            val networks = suggestion(wifi)?.let { arrayListOf(it) }
            if (networks != null) return addNetwork.launch(Intent(Settings.ACTION_WIFI_ADD_NETWORKS).putParcelableArrayListExtra(Settings.EXTRA_WIFI_NETWORK_LIST, networks))
        } catch (e: IllegalArgumentException) {
            // Una clave que Android no da por buena: no se apunta cuál es.
            Log.w(TAG, "Clave de wifi no admitida")
        } catch (e: ActivityNotFoundException) {
            Log.w(TAG, "Guardar wifi", e)
        }
        if (wifi.password.isNotEmpty()) {
            val clip = ClipData.newPlainText(getString(R.string.wifi_password), wifi.password)
            if (Build.VERSION.SDK_INT >= 33) clip.description.extras = PersistableBundle().apply { putBoolean(ClipDescription.EXTRA_IS_SENSITIVE, true) }
            getSystemService(ClipboardManager::class.java).setPrimaryClip(clip)
        }
        say(if (wifi.password.isEmpty()) R.string.wifi_choose else R.string.wifi_copied, wifi.name)
        start(Intent(Settings.ACTION_WIFI_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }

    @RequiresApi(30)
    private fun suggestion(wifi: Wifi): WifiNetworkSuggestion? {
        val b = WifiNetworkSuggestion.Builder().setSsid(wifi.name).setIsHiddenSsid(wifi.hidden)
        when (wifi.lock) {
            Lock.OPEN -> Unit
            // Android no mira la longitud hasta que intenta guardarla.
            Lock.WPA -> if (wifi.password.length in 8..63) b.setWpa2Passphrase(wifi.password) else return null
            Lock.WPA3 -> b.setWpa3Passphrase(wifi.password)
            Lock.OTHER -> return null
        }
        return b.build()
    }

    /** Abre la ficha de un contacto nuevo ya rellena, sin guardarla. */
    internal fun addContact(c: Barcode.ContactInfo): Boolean {
        val phones = c.phones.mapNotNull { it.number }
        val emails = c.emails.mapNotNull { it.address }
        val name = c.name?.formattedName?.ifBlank { null } ?: listOfNotNull(c.name?.first, c.name?.last).joinToString(" ")
        if (name.isBlank() && phones.isEmpty() && emails.isEmpty()) return false
        val i = Intent(Intent.ACTION_INSERT, ContactsContract.Contacts.CONTENT_URI).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            .putExtra(Insert.NAME, name)
            .putExtra(Insert.COMPANY, c.organization)
            .putExtra(Insert.JOB_TITLE, c.title)
        listOf(Insert.PHONE, Insert.SECONDARY_PHONE, Insert.TERTIARY_PHONE).zip(phones) { k, v -> i.putExtra(k, v) }
        listOf(Insert.EMAIL, Insert.SECONDARY_EMAIL, Insert.TERTIARY_EMAIL).zip(emails) { k, v -> i.putExtra(k, v) }
        return start(i).also { if (it) ui.closeSearch() }
    }

    private fun scanFailed(e: Exception) {
        Log.w(TAG, "Lector de QR", e)
        val waiting = (e as? MlKitException)?.errorCode == MlKitException.UNAVAILABLE
        say(if (waiting) R.string.qr_downloading else R.string.qr_failed)
    }

    override fun askNotices() {
        val me = ComponentName(this, Notices::class.java).flattenToString()
        val direct = Build.VERSION.SDK_INT >= 30 && start(
            Intent(Settings.ACTION_NOTIFICATION_LISTENER_DETAIL_SETTINGS).putExtra(Settings.EXTRA_NOTIFICATION_LISTENER_COMPONENT_NAME, me),
        )
        if (!direct && !start(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))) say(R.string.turn_on_in_settings)
    }

    override fun saveCopy() = pick { copyTo.launch("Lateral ${LocalDate.now()}.json") }

    // Cada app de archivos llama de una forma a los .json: mejor no filtrar.
    override fun loadCopy() = pick { copyFrom.launch(arrayOf("*/*")) }

    private fun pick(launch: () -> Unit) = try {
        launch()
    } catch (e: ActivityNotFoundException) {
        Log.w(TAG, "Archivos", e)
        say(R.string.no_files_app)
    }

    override fun uninstall(app: AppEntry) {
        start(Intent(Intent.ACTION_DELETE, Uri.fromParts("package", app.component.packageName, null)).putExtra(Intent.EXTRA_USER, app.user))
    }

    override fun openCalendar(day: LocalDate?) {
        val uri = CalendarContract.CONTENT_URI.buildUpon().appendPath("time").let {
            val at = day?.atTime(12, 0)?.atZone(ZoneId.systemDefault())?.toInstant()?.toEpochMilli() ?: System.currentTimeMillis()
            ContentUris.appendId(it, at).build()
        }
        startCalendar(Intent(Intent.ACTION_VIEW, uri))
    }

    override fun openEvent(event: DayEvent) {
        val uri = ContentUris.withAppendedId(CalendarContract.Events.CONTENT_URI, event.id)
        // Hay gestores de archivos y otras apps que dicen abrir cualquier cosa. Solo cuentan las que también crean eventos;
        // si queda una, va directo, y si hay varios calendarios, pregunta Android.
        fun who(i: Intent) = packageManager.queryIntentActivities(i, PackageManager.MATCH_DEFAULT_ONLY).mapTo(HashSet()) { it.activityInfo.packageName }
        val makers = who(Intent(Intent.ACTION_INSERT).setDataAndType(CalendarContract.Events.CONTENT_URI, "vnd.android.cursor.dir/event"))
        val only = who(Intent(Intent.ACTION_VIEW).setDataAndType(uri, "vnd.android.cursor.item/event")).filter { it in makers }.singleOrNull()
        // Con las horas, para que de uno que se repite se abra esa vez.
        startCalendar(
            Intent(Intent.ACTION_VIEW, uri).setPackage(only).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                .putExtra(CalendarContract.EXTRA_EVENT_BEGIN_TIME, event.begin).putExtra(CalendarContract.EXTRA_EVENT_END_TIME, event.end),
        )
    }

    override fun newEvent(day: LocalDate) {
        val at = newEventTime(day, LocalDateTime.now()).atZone(ZoneId.systemDefault())
        startCalendar(
            Intent(Intent.ACTION_INSERT, CalendarContract.Events.CONTENT_URI).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                .putExtra(CalendarContract.EXTRA_EVENT_BEGIN_TIME, at.toInstant().toEpochMilli())
                .putExtra(CalendarContract.EXTRA_EVENT_END_TIME, at.plusHours(1).toInstant().toEpochMilli()),
        )
    }

    private fun startCalendar(i: Intent) {
        if (!start(i)) say(R.string.no_calendar_app)
    }

    override fun askCalendar() {
        askedAt = SystemClock.elapsedRealtime()
        calendar.launch(Manifest.permission.READ_CALENDAR)
    }

    private fun openSettings() = start(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", packageName, null)))

    override fun askLocation() {
        if (store.canLocate) return follow()
        askedAt = SystemClock.elapsedRealtime()
        location.launch(Manifest.permission.ACCESS_COARSE_LOCATION)
    }

    private fun follow() {
        store.update { it.copy(autoCity = true) }
        if (locationEnabled(this)) store.locate(force = true)
        else {
            say(R.string.turn_on_location)
            start(Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS))
        }
    }

    override fun paintWindow(color: Int) = window.setBackgroundDrawable(ColorDrawable(color))

    override fun askHome() {
        val role = if (Build.VERSION.SDK_INT >= 29) getSystemService(RoleManager::class.java) else null
        if (role != null && Build.VERSION.SDK_INT >= 29 && role.isRoleAvailable(RoleManager.ROLE_HOME)) {
            homeRole.launch(role.createRequestRoleIntent(RoleManager.ROLE_HOME))
        } else {
            start(Intent(Settings.ACTION_HOME_SETTINGS))
        }
    }

    // --- Widgets de otras apps

    /** Identificadores que se quedaron a medias o cuyo widget ya no está en el inicio. */
    private fun dropOrphans() {
        val used = store.layout?.home?.filterIsInstance<SystemWidget>()?.map { it.widgetId } ?: return
        widgets.appWidgetIds.filter { it !in used }.forEach(widgets::deleteAppWidgetId)
    }

    override fun widgetView(id: Int): View? {
        val info = widgetManager.getAppWidgetInfo(id) ?: return null
        return widgets.createView(applicationContext, id, info).apply { setPadding(0, 0, 0, 0) }
    }

    override fun removeWidget(item: SystemWidget) {
        store.update { it.removeHome(item.id) }
        widgets.deleteAppWidgetId(item.widgetId)
    }

    override fun addWidget(info: AppWidgetProviderInfo) {
        cancelWidget()
        val id = widgets.allocateAppWidgetId()
        pending = id to info
        if (widgetManager.bindAppWidgetIdIfAllowed(id, info.profile, info.provider, null)) return configure()
        bind.launch(
            Intent(AppWidgetManager.ACTION_APPWIDGET_BIND)
                .putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, id)
                .putExtra(AppWidgetManager.EXTRA_APPWIDGET_PROVIDER, info.provider)
                .putExtra(AppWidgetManager.EXTRA_APPWIDGET_PROVIDER_PROFILE, info.profile),
        )
    }

    override fun addShortcut(maker: LauncherActivityInfo) {
        val ask = store.makerIntent(maker) ?: return say(R.string.shortcut_failed)
        this.maker.launch(IntentSenderRequest.Builder(ask).build())
    }

    /** [data]: lo que devuelve la otra app, con el acceso directo ya hecho. */
    internal fun addMade(data: Intent?) {
        val offer = data?.let(store::offer)
        if (offer == null || !store.accept(offer, toDock = false)) say(R.string.shortcut_failed)
    }

    private fun configure() {
        val (id, info) = pending ?: return
        val optional = Build.VERSION.SDK_INT >= 28 &&
            info.widgetFeatures and AppWidgetProviderInfo.WIDGET_FEATURE_CONFIGURATION_OPTIONAL != 0 &&
            info.widgetFeatures and AppWidgetProviderInfo.WIDGET_FEATURE_RECONFIGURABLE != 0
        if (info.configure == null || optional) return place()
        try {
            widgets.startAppWidgetConfigureActivityForResult(this, id, 0, CONFIGURE, null)
        } catch (e: Exception) {
            Log.w(TAG, "Configurar widget", e)
            say(R.string.widget_failed)
            cancelWidget()
        }
    }

    @Deprecated("La configuración de widgets no tiene contrato propio")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        @Suppress("DEPRECATION")
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == CONFIGURE) if (resultCode == Activity.RESULT_OK) place() else cancelWidget()
    }

    private fun place() {
        val (id, info) = pending ?: return
        pending = null
        val height = (info.minHeight / resources.displayMetrics.density).toInt().coerceIn(MIN_WIDGET_DP, MAX_WIDGET_DP)
        store.update { it.copy(home = it.home + SystemWidget(store.newId(), id, height)) }
    }

    private fun cancelWidget() {
        pending?.let { widgets.deleteAppWidgetId(it.first) }
        pending = null
    }
}
