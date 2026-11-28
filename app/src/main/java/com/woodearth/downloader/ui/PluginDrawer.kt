package com.woodearth.downloader.ui

import androidx.activity.compose.BackHandler
import androidx.compose.material3.Icon
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material.icons.Icons
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.woodearth.downloader.core.plugin.Plugin
import com.woodearth.downloader.core.plugin.PluginManager

/**
 * 插件工作台的共享状态。
 *
 * 抽屉必须画在 Scaffold **外面**，否则它和遮罩只能盖住内容区，
 * 底部导航栏会白亮着——那正是之前看起来「两个层割裂」的原因。
 * 提到这里之后，AppRoot 能把抽屉画在最上层，覆盖包括导航栏在内的整屏。
 */
object WorkspaceState {
    var selectedId by mutableStateOf<String?>(null)
    var drawerOpen by mutableStateOf(false)
}

private val DRAWER_WIDTH = 252.dp

/** 全屏抽屉：遮罩 + 左侧面板。由 AppRoot 在 Scaffold 之后调用。 */
@Composable
fun PluginDrawer(onManagePlugins: () -> Unit) {
    val plugins by PluginManager.plugins.collectAsStateWithLifecycle()
    val enabled = plugins.filter { it.enabled }

    // 抽屉开着时，返回键先收抽屉，而不是直接退出 App
    BackHandler(enabled = WorkspaceState.drawerOpen) {
        WorkspaceState.drawerOpen = false
    }

    // 遮罩（点击关闭）
    AnimatedVisibility(
        visible = WorkspaceState.drawerOpen,
        enter = fadeIn(),
        exit = fadeOut()
    ) {
        Box(
            Modifier
                .fillMaxSize()
                .background(Color.Black.copy(alpha = 0.42f))
                .clickable(
                    interactionSource = null,
                    indication = null
                ) { WorkspaceState.drawerOpen = false }
        )
    }

    // 抽屉面板：外层只负责铺底（连系统栏一起铺），内层负责让内容避让系统栏
    AnimatedVisibility(
        visible = WorkspaceState.drawerOpen,
        enter = slideInHorizontally(initialOffsetX = { -it }),
        exit = slideOutHorizontally(targetOffsetX = { -it })
    ) {
        Column(
            Modifier
                .width(DRAWER_WIDTH)
                .fillMaxHeight()
                .background(CardBg)
        ) {
            Column(
                Modifier
                    .fillMaxSize()
                    .statusBarsPadding()
                    .navigationBarsPadding()
                    .padding(vertical = 10.dp)
            ) {
                Column(Modifier.padding(start = 20.dp, top = 10.dp, bottom = 14.dp)) {
                    Text(
                        text = "插件",
                        fontSize = 20.sp,
                        fontWeight = FontWeight.Bold,
                        color = TextMain,
                        letterSpacing = (-0.4).sp
                    )
                    Spacer(Modifier.height(2.dp))
                    Text(
                        text = "${enabled.size} 个已启用",
                        fontSize = 11.sp,
                        color = TextSub
                    )
                }

                if (enabled.isEmpty()) {
                    Text(
                        text = "还没有启用的插件",
                        fontSize = 12.sp,
                        color = TextSub,
                        modifier = Modifier.padding(horizontal = 20.dp, vertical = 12.dp)
                    )
                } else {
                    LazyColumn(
                        modifier = Modifier.weight(1f),
                        contentPadding = PaddingValues(horizontal = 10.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        items(enabled, key = { it.id }) { plugin ->
                            DrawerItem(
                                plugin = plugin,
                                selected = plugin.id == WorkspaceState.selectedId,
                                onClick = {
                                    WorkspaceState.selectedId = plugin.id
                                    WorkspaceState.drawerOpen = false
                                }
                            )
                        }
                    }
                }

                Box(
                    Modifier
                        .fillMaxWidth()
                        .height(1.dp)
                        .background(DividerColor)
                )

                Row(
                    Modifier
                        .fillMaxWidth()
                        .clickable {
                            WorkspaceState.drawerOpen = false
                            onManagePlugins()
                        }
                        .padding(horizontal = 20.dp, vertical = 16.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Box(
                        Modifier
                            .size(32.dp)
                            .clip(RoundedCornerShape(10.dp))
                            .background(Accent.copy(alpha = 0.1f)),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Tune,
                            contentDescription = null,
                            tint = Accent,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                    Spacer(Modifier.width(12.dp))
                    Text(
                        text = "管理插件",
                        fontSize = 13.sp,
                        color = Accent,
                        fontWeight = FontWeight.Medium
                    )
                }
            }
        }
    }
}

@Composable
private fun DrawerItem(
    plugin: Plugin,
    selected: Boolean,
    onClick: () -> Unit,
) {
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(if (selected) Accent.copy(alpha = 0.1f) else Color.Transparent)
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            Modifier
                .size(38.dp)
                .clip(RoundedCornerShape(12.dp))
                .background(if (selected) Accent else Accent.copy(alpha = 0.09f)),
            contentAlignment = Alignment.Center
        ) {
            Text(
                text = plugin.name.take(1),
                fontSize = 15.sp,
                fontWeight = FontWeight.SemiBold,
                color = if (selected) Color.White else Accent
            )
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(
                text = plugin.name,
                fontSize = 13.sp,
                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                color = if (selected) Accent else TextMain,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Spacer(Modifier.height(2.dp))
            Text(
                text = if (plugin.type == Plugin.Type.WEB) "网页" else "规则",
                fontSize = 10.sp,
                color = TextSub
            )
        }
        if (selected) {
            Box(
                Modifier
                    .size(6.dp)
                    .clip(RoundedCornerShape(3.dp))
                    .background(Accent)
            )
        }
    }
}
