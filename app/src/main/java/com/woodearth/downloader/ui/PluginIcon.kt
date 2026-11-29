package com.woodearth.downloader.ui

import android.graphics.BitmapFactory
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Link
import androidx.compose.material.icons.rounded.Public
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.woodearth.downloader.core.plugin.Plugin
import com.woodearth.downloader.core.plugin.PluginManager

/**
 * 插件图标：插件包里带了 icon.png 就显示图，没带就回落到默认的类型图标。
 *
 * 图标文件按 `<id>.icon.png` 放在插件目录里，所以「重新导入一个带图标的包」
 * 能让同一个 id 换图——这里用 lastModified 当 remember 的 key 就是为了这一刻。
 */
@Composable
fun PluginIcon(
    plugin: Plugin,
    size: Dp,
    corner: Dp = size / 3,
    enabled: Boolean = true,
) {
    val web = plugin.type == Plugin.Type.WEB
    val file = remember(plugin.id) { PluginManager.iconFile(plugin.id) }
    val stamp = file?.lastModified() ?: 0L
    val bitmap = remember(plugin.id, stamp) {
        file?.let {
            runCatching {
                BitmapFactory.decodeFile(it.path)?.asImageBitmap()
            }.getOrNull()
        }
    }

    Box(
        Modifier
            .size(size)
            .clip(RoundedCornerShape(corner))
            .background(
                if (bitmap != null) Color.White
                else if (enabled) Accent.copy(alpha = 0.1f)
                else Color(0xFFEDEFF3)
            ),
        contentAlignment = Alignment.Center
    ) {
        if (bitmap != null) {
            Image(
                bitmap = bitmap,
                contentDescription = null,
                modifier = Modifier.fillMaxSize(),
                contentScale = ContentScale.Crop
            )
        } else {
            Icon(
                imageVector = if (web) Icons.Rounded.Public else Icons.Rounded.Link,
                contentDescription = null,
                tint = if (enabled) Accent else TextSub,
                modifier = Modifier.size(size * 0.48f)
            )
        }
    }
}
