package com.woodearth.downloader.ui

import androidx.compose.foundation.background
import androidx.compose.material3.Icon
import androidx.compose.material.icons.rounded.Menu
import androidx.compose.material.icons.rounded.Link
import androidx.compose.material.icons.rounded.Extension
import androidx.compose.material.icons.Icons
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.woodearth.downloader.core.plugin.Plugin
import com.woodearth.downloader.core.plugin.PluginManager

/**
 * 插件工作台。
 *
 * 结构：一条细顶栏（含抽屉入口）+ 内容区。
 * 抽屉本身**不在这里画**——它由 AppRoot 画在 Scaffold 之后，
 * 这样遮罩才能连底部导航栏一起盖住（内嵌在这里只能盖住内容区）。
 */
@Composable
fun PluginWorkspaceScreen(
    onManagePlugins: () -> Unit = {},
    /** 切到「管理」并打开这个插件的详情（登录、导入导出都在那儿）。 */
    onOpenDetail: (Plugin) -> Unit = {},
) {
    val plugins by PluginManager.plugins.collectAsStateWithLifecycle()
    val enabled = plugins.filter { it.enabled }

    // 选中项失配（插件被删 / 被禁用）时自动落到第一个
    LaunchedEffect(enabled.map { it.id }) {
        if (WorkspaceState.selectedId == null ||
            enabled.none { it.id == WorkspaceState.selectedId }
        ) {
            WorkspaceState.selectedId = enabled.firstOrNull()?.id
        }
    }

    val current = enabled.firstOrNull { it.id == WorkspaceState.selectedId }

    // WebView 初始化实测 148ms，而且和顶栏在同一帧里跑——横杠会被它拖住。
    // 所以先让顶栏单独出一帧，下一帧再挂页面：脏活挪到用户已经在看顶栏之后。
    var mounted by remember { mutableStateOf(false) }
    LaunchedEffect(current?.id) {
        mounted = false
        withFrameNanos { }
        mounted = true
    }

    Column(Modifier.fillMaxSize()) {
        // 顶栏：抽屉入口 + 当前插件名
        Row(
            Modifier
                .fillMaxWidth()
                .height(46.dp)
                .background(CardBg)
                .padding(horizontal = 6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                Modifier
                    .size(36.dp)
                    .clip(CircleShape)
                    .clickable { WorkspaceState.drawerOpen = true },
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = Icons.Rounded.Menu,
                    contentDescription = "插件列表",
                    tint = TextMain,
                    modifier = Modifier.size(21.dp)
                )
            }
            Spacer(Modifier.width(2.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    text = current?.name ?: "插件",
                    fontSize = 14.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = TextMain,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                if (current != null) {
                    Text(
                        text = if (current.type == Plugin.Type.WEB) "网页" else "规则",
                        fontSize = 9.sp,
                        color = TextSub
                    )
                }
            }
            if (current != null) {
                Box(
                    Modifier
                        .clip(RoundedCornerShape(8.dp))
                        .clickable { onOpenDetail(current) }
                        .padding(horizontal = 10.dp, vertical = 6.dp)
                ) {
                    Text("详情", fontSize = 12.sp, color = TextSub)
                }
            }
        }

        Box(
            Modifier
                .fillMaxWidth()
                .height(1.dp)
                .background(DividerColor)
        )

        Box(
            Modifier
                .weight(1f)
                .fillMaxWidth()
        ) {
            when {
                current == null -> NoPluginHint(onManagePlugins)
                !mounted -> Box(
                    Modifier
                        .fillMaxSize()
                        .background(CardBg)
                )
                current.ui != null -> key(current.id) { ScriptPluginScreen(current) }
                current.type == Plugin.Type.WEB -> key(current.id) { WebContent(current) }
                else -> key(current.id) { PluginPageScreen(plugin = current) }
            }
        }
    }
}

@Composable
private fun NoPluginHint(onManagePlugins: () -> Unit) {
    Column(
        Modifier.fillMaxSize(),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Box(
            Modifier
                .size(60.dp)
                .clip(RoundedCornerShape(20.dp))
                .background(Accent.copy(alpha = 0.1f)),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = Icons.Rounded.Extension,
                contentDescription = null,
                tint = Accent,
                modifier = Modifier.size(28.dp)
            )
        }
        Spacer(Modifier.height(16.dp))
        Text("还没有插件", fontSize = 14.sp, fontWeight = FontWeight.Medium, color = TextMain)
        Spacer(Modifier.height(6.dp))
        Text("添加一个插件开始使用", fontSize = 11.sp, color = TextSub)
        Spacer(Modifier.height(14.dp))
        Box(
            Modifier
                .clip(RoundedCornerShape(12.dp))
                .background(Accent)
                .clickable { onManagePlugins() }
                .padding(horizontal = 20.dp, vertical = 10.dp)
        ) {
            Text("去添加", fontSize = 12.sp, color = Color.White, fontWeight = FontWeight.Medium)
        }
    }
}

