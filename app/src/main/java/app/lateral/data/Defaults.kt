package app.lateral.data

import android.app.Application
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.net.Uri
import android.provider.MediaStore
import android.provider.Settings
import android.provider.Telephony
import android.telecom.TelecomManager
import app.lateral.R
import app.lateral.core.*

/** Dock e inicio del primer arranque, con lo que haya instalado. */
fun defaultLayout(app: Application, apps: List<AppEntry>): Layout {
    val pm = app.packageManager
    val own = apps.filter { it.main }
    val byPkg = own.groupBy { it.component.packageName }

    fun pkg(vararg names: String?) = names.firstNotNullOfOrNull { byPkg[it]?.firstOrNull() }
    fun handler(i: Intent): String? = pm.resolveActivity(i, 0)?.activityInfo?.packageName
    fun main(category: String) = handler(Intent.makeMainSelectorActivity(Intent.ACTION_MAIN, category))

    val phone = pkg(app.getSystemService(TelecomManager::class.java)?.defaultDialerPackage, handler(Intent(Intent.ACTION_DIAL)), "com.google.android.dialer")
    val web = pkg(handler(Intent(Intent.ACTION_VIEW, Uri.parse("https://example.com"))), "com.android.chrome", "org.mozilla.firefox")
    // Un paquete puede traer varias apps (cámara y galería, por ejemplo): se prefiere la actividad exacta.
    val camera = pm.resolveActivity(Intent(MediaStore.INTENT_ACTION_STILL_IMAGE_CAMERA), 0)?.activityInfo
        ?.let { a -> own.find { it.component.packageName == a.packageName && it.component.className == a.name } ?: pkg(a.packageName) }
        ?: pkg("com.motorola.camera3", "com.motorola.camera2", "com.google.android.GoogleCamera", "com.android.camera2")
    val messages = pkg("com.whatsapp", Telephony.Sms.getDefaultSmsPackage(app), "com.google.android.apps.messaging")
    val maps = pkg("com.google.android.apps.maps", main(Intent.CATEGORY_APP_MAPS))
    val mail = pkg(main(Intent.CATEGORY_APP_EMAIL), "com.google.android.gm")
    val music = pkg("com.spotify.music", main(Intent.CATEGORY_APP_MUSIC), "com.google.android.apps.youtube.music")
    val photos = pkg("com.google.android.apps.photos", main(Intent.CATEGORY_APP_GALLERY))
    val clock = pkg("com.google.android.deskclock", "com.android.deskclock")
    val calc = pkg("com.google.android.calculator", main(Intent.CATEGORY_APP_CALCULATOR))
    val settings = pkg(handler(Intent(Settings.ACTION_SETTINGS)), "com.android.settings")

    val alone = setOfNotNull(phone, web, camera)
    val taken = HashSet<String>()
    fun folder(id: String, name: String, color: Int, categories: Set<Int>, vararg known: String): DockItem? {
        val picks = (known.mapNotNull { pkg(it) } + own.filter { it.category in categories })
            .distinct().filter { it !in alone && it.key !in taken }.take(6)
        if (picks.size < 2) return null
        taken += picks.map { it.key }
        return DockItem(id, DockKind.FOLDER, name = name, color = color, apps = picks.map { it.key })
    }
    fun single(id: String, a: AppEntry?) = a?.let { DockItem(id, DockKind.APP, it.key) }

    val shop = folder(
        "shop", app.getString(R.string.folder_shopping), 3, emptySet(),
        "com.amazon.mShop.android.shopping", "com.wallapop", "fr.vinted", "com.alibaba.aliexpresshd",
        "com.paypal.android.p2pmobile", "es.mercadona.tienda", "com.google.android.apps.walletnfcrel", "com.android.vending",
    )
    val social = folder(
        "social", app.getString(R.string.folder_social), 0, setOf(ApplicationInfo.CATEGORY_SOCIAL),
        "com.whatsapp", "org.telegram.messenger", "com.instagram.android", "com.twitter.android", "com.discord",
        "com.google.android.apps.messaging", "com.google.android.contacts",
    )
    val media = folder(
        "media", app.getString(R.string.folder_media), 1, setOf(ApplicationInfo.CATEGORY_AUDIO, ApplicationInfo.CATEGORY_VIDEO, ApplicationInfo.CATEGORY_IMAGE),
        "com.spotify.music", "com.google.android.youtube", "com.google.android.apps.youtube.music", "com.netflix.mediaclient",
        "com.google.android.apps.photos",
    )
    val work = folder(
        "work", app.getString(R.string.folder_work), 2, setOf(ApplicationInfo.CATEGORY_PRODUCTIVITY),
        "com.google.android.gm", "com.google.android.calendar", "com.google.android.apps.docs", "com.google.android.keep",
        "com.trello", "com.google.android.apps.nbu.files",
    )

    fun row(id: String, vararg a: AppEntry?) = a.filterNotNull().map { it.key }.distinct().takeIf { it.isNotEmpty() }?.let { AppRow(id, it) }
    return Layout(
        dock = listOfNotNull(
            single("tel", phone), social, media, work, single("web", web), shop, single("cam", camera), DockItem(ALL_APPS_ID, DockKind.ALL),
        ),
        home = listOfNotNull(
            row("r1", messages, maps, mail),
            BuiltInWidget("agenda", BuiltIn.AGENDA),
            BuiltInWidget("weather", BuiltIn.WEATHER),
            row("r2", music, photos),
            BuiltInWidget("month", BuiltIn.MONTH),
            row("r3", clock, calc, settings),
        ),
    ).normalized()
}
