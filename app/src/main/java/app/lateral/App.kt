package app.lateral

import android.app.Application
import app.lateral.data.Store

class App : Application() {
    lateinit var store: Store
        private set

    override fun onCreate() {
        super.onCreate()
        store = Store(this)
    }
}
