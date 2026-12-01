package com.woodearth.downloader.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.woodearth.downloader.core.plugin.PluginPack

/**
 * 装代码插件前的确认框。
 *
 * 从文件导入、从插件源安装都走这一个——装完再后悔的成本比读一遍高得多。
 * 纯数据插件（没有界面、没有权限）不该弹这个，那种装了也做不了什么。
 */
@Composable
internal fun PluginPermissionDialog(
    pack: PluginPack.Package,
    onCancel: () -> Unit,
    onConfirm: () -> Unit,
) {
    val caps = pack.plugin.permissions
    AlertDialog(
        onDismissRequest = onCancel,
        containerColor = CardBg,
        title = {
            Text(
                text = "安装「${pack.plugin.name}」",
                fontSize = 16.sp,
                fontWeight = FontWeight.SemiBold,
                color = TextMain
            )
        },
        text = {
            Column {
                val author = pack.plugin.author
                val home = pack.plugin.homepage
                if (author != null || home != null) {
                    Text(
                        text = listOfNotNull(author?.let { "作者 $it" }, home).joinToString(" · "),
                        fontSize = 11.sp,
                        color = TextSub
                    )
                    Spacer(Modifier.height(8.dp))
                }
                Text(
                    text = "这个插件会自己执行代码，并要求以下能力：",
                    fontSize = 12.sp,
                    color = TextMain
                )
                Spacer(Modifier.height(6.dp))
                if (caps.isEmpty()) {
                    Text("（没有声明任何能力）", fontSize = 11.sp, color = TextSub)
                } else {
                    caps.forEach { cap ->
                        Text(
                            text = "· " + permissionText(cap),
                            fontSize = 11.5.sp,
                            color = TextSub,
                            lineHeight = 17.sp
                        )
                    }
                }
                Spacer(Modifier.height(10.dp))
                Text(
                    text = "只装你信任来源的插件。它能用这些能力把你的链接和登录态发出去。",
                    fontSize = 11.sp,
                    color = Danger
                )
            }
        },
        confirmButton = {
            TextButton(onClick = onConfirm) {
                Text("安装", fontSize = 13.sp, color = Accent)
            }
        },
        dismissButton = {
            TextButton(onClick = onCancel) {
                Text("取消", fontSize = 13.sp, color = TextSub)
            }
        }
    )
}
