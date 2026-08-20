package app.grammarfloat.pro

import android.content.Intent
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService

/** Opens the explicit manual checker without requiring accessibility access. */
class GrammarCheckTileService : TileService() {

    companion object {
        private const val CHANNEL_ID = "manual_checker_bubble"
        private const val NOTIFICATION_ID = 2001
        private const val SHORTCUT_ID = "manual_grammar_checker"
        private const val SHORTCUT_CATEGORY = "app.grammarfloat.pro.category.MANUAL_CHECK"
    }

    override fun onStartListening() {
        super.onStartListening()
        qsTile?.apply {
            state = Tile.STATE_ACTIVE
            updateTile()
        }
    }

    override fun onClick() {
        super.onClick()

        try {
            val serviceIntent = Intent(this, ChatHeadService::class.java)
            if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.O) {
                startForegroundService(serviceIntent)
            } else {
                startService(serviceIntent)
            }
        } catch (e: Exception) {
            android.util.Log.e("GrammarCheckTile", "Failed to start chat head", e)
        }
    }
}
