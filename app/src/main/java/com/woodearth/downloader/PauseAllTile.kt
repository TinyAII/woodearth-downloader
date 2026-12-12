package com.woodearth.downloader


import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import com.woodearth.downloader.core.TaskManager
import com.woodearth.downloader.core.TaskStatus

/**
 * 快捷设置磁贴：下拉通知栏点一下，暂停或继续全部任务。
 *
 * 磁贴显示什么由当前队列决定——有活跃任务就是「暂停全部」（亮），
 * 没有就是「继续全部」（暗）。不用打开 App 就能控，省得为了一件事切来切去。
 */
class PauseAllTile : TileService() {

    override fun onStartListening() {
        refresh()
    }

    override fun onClick() {
        val hasActive = TaskManager.tasks.value.any {
            it.status == TaskStatus.Running || it.status == TaskStatus.Queued
        }
        if (hasActive) TaskManager.pauseAll() else TaskManager.resumeAll()
        // 动作要立刻反映到磁贴，否则用户点完看不到变化，会以为没生效
        refresh()
    }

    /** 磁贴可能被系统随时问状态，这里统一算一次。 */
    private fun refresh() {
        val tile = qsTile ?: return
        val active = TaskManager.tasks.value.count {
            it.status == TaskStatus.Running || it.status == TaskStatus.Queued
        }
        tile.state = if (active > 0) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
        tile.label = if (active > 0) getString(R.string.tile_pause) else getString(R.string.tile_resume)
        tile.updateTile()
    }

    /** 部分 ROM 要求 tile 点击后能落到设置页，这里给一个可用的入口。 */
    override fun onTileAdded() {
        super.onTileAdded()
        refresh()
    }
}
