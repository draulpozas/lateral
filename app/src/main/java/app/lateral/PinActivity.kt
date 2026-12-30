package app.lateral

import android.graphics.Color
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import app.lateral.ui.PinScreen

/** La abre Android cuando otra app quiere poner un acceso directo. Sin ella, las apps creen que Lateral no los admite. */
class PinActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        val dark = SystemBarStyle.dark(Color.TRANSPARENT)
        enableEdgeToEdge(dark, dark)
        super.onCreate(savedInstanceState)
        val store = (application as App).store
        val offer = store.offer(intent) ?: return finish()
        setContent {
            PinScreen(offer, store, ::finish) { toDock ->
                val done = store.accept(offer, toDock)
                Toast.makeText(this, if (done) R.string.shortcut_added else R.string.shortcut_failed, Toast.LENGTH_SHORT).show()
                finish()
            }
        }
    }
}
