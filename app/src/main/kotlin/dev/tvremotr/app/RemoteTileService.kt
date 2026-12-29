package dev.tvremotr.app

import android.annotation.SuppressLint
import android.app.PendingIntent
import android.app.StatusBarManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.drawable.Icon
import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import androidx.annotation.RequiresApi

/** A quick settings tile that opens the remote. */
class RemoteTileService : TileService() {
    override fun onStartListening() {
        val tile = qsTile ?: return
        val store = (application as TvRemoteApp).store
        val tvName = store.tvs.value.firstOrNull { it.id == store.lastTvId }?.name
        // It's a shortcut rather than a switch, so it never looks turned on.
        tile.state = Tile.STATE_INACTIVE
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) tile.subtitle = tvName
        tile.updateTile()
    }

    override fun onClick() {
        if (isLocked) unlockAndRun(::openRemote) else openRemote()
    }

    @SuppressLint("StartActivityAndCollapseDeprecated") // Only used where the replacement is missing.
    private fun openRemote() {
        val intent = Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            startActivityAndCollapse(PendingIntent.getActivity(this, 0, intent, PendingIntent.FLAG_IMMUTABLE))
        } else {
            @Suppress("DEPRECATION")
            startActivityAndCollapse(intent)
        }
    }

    companion object {
        /** Asks Android to offer the tile, which saves the user from digging through the editor. */
        @RequiresApi(Build.VERSION_CODES.TIRAMISU)
        fun offer(context: Context) {
            context.getSystemService(StatusBarManager::class.java).requestAddTileService(
                ComponentName(context, RemoteTileService::class.java),
                context.getString(R.string.tile_label),
                Icon.createWithResource(context, R.drawable.ic_remote),
                context.mainExecutor,
            ) {}
        }
    }
}
