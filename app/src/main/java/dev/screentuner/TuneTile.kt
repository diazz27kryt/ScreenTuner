package dev.screentuner

import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import android.widget.Toast
import kotlin.concurrent.thread

/** Плитка в шторке: включает/выключает сохранённый профиль «Блэк Раша». */
class TuneTile : TileService() {

    override fun onStartListening() {
        refresh()
    }

    override fun onClick() {
        if (!Shell.granted()) {
            Toast.makeText(this, "Откройте приложение и выдайте доступ Shizuku", Toast.LENGTH_LONG).show()
            return
        }
        val ctx = applicationContext
        thread {
            if (Tuner.isActive(ctx)) {
                Tuner.reset(ctx)
            } else {
                Tuner.apply(ctx, Tuner.load(ctx))
            }
            qsTile?.let { refresh() }
        }
    }

    private fun refresh() {
        val t = qsTile ?: return
        t.state = if (Tuner.isActive(applicationContext)) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
        t.label = "Блэк Раша"
        t.updateTile()
    }
}
