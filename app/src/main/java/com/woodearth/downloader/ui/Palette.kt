package com.woodearth.downloader.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.ui.graphics.Color

/**
 * 当前是不是深色。
 *
 * 由 MainActivity 按「跟随系统 / 浅色 / 深色」算好后 provide 下来，
 * 下面的颜色 getter 读它决定取哪一套值。
 */
val LocalDarkTheme = compositionLocalOf { false }

// ---------------------------------------------------------------- 浅色

private val LightBg = Color(0xFFF4F5F7)
private val LightCard = Color(0xFFFFFFFF)
private val LightTextMain = Color(0xFF16181D)
private val LightTextSub = Color(0xFF767E8C)
private val LightAccent = Color(0xFF2F6BFF)
private val LightDanger = Color(0xFFE5484D)
private val LightDone = Color(0xFF12A150)
private val LightWarn = Color(0xFFE8930C)
private val LightTrack = Color(0xFFEDEFF3)
private val LightDivider = Color(0xFFEDEFF3)
private val LightWarnBg = Color(0xFFFFF8E8)
private val LightWarnBorder = Color(0xFFF3E3BC)
private val LightWarnText = Color(0xFF8A6630)

// ---------------------------------------------------------------- 深色
//
// 不用纯黑：纯黑在 OLED 上滚动会有拖影，卡片和背景也分不出层次。
// 用带一点蓝的中性深灰，和品牌蓝是同一色系。

private val DarkBg = Color(0xFF0F1115)
private val DarkCard = Color(0xFF191C22)
private val DarkTextMain = Color(0xFFE9ECF2)
private val DarkTextSub = Color(0xFF8A93A3)

/** 深底上 #2F6BFF 对比度只有 3.4:1，看不清，提亮到 #6C95FF 才够。 */
private val DarkAccent = Color(0xFF6C95FF)

/** 语义色同样要提亮：原来的 #E5484D 在深底上发闷。 */
private val DarkDanger = Color(0xFFFF6B6F)
private val DarkDone = Color(0xFF3DD68C)
private val DarkWarn = Color(0xFFFFB020)
private val DarkTrack = Color(0xFF23272F)
private val DarkDivider = Color(0xFF2A2F38)
private val DarkWarnBg = Color(0xFF2A2416)
private val DarkWarnBorder = Color(0xFF4A3F22)
private val DarkWarnText = Color(0xFFE8C08A)

// ---------------------------------------------------------------- 对外
//
// 名字和之前一样，508 处引用一行都不用改；
// 值改成 @Composable getter，组合时按当前主题取。

val Bg: Color @Composable get() = if (LocalDarkTheme.current) DarkBg else LightBg
val CardBg: Color @Composable get() = if (LocalDarkTheme.current) DarkCard else LightCard
val TextMain: Color @Composable get() = if (LocalDarkTheme.current) DarkTextMain else LightTextMain
val TextSub: Color @Composable get() = if (LocalDarkTheme.current) DarkTextSub else LightTextSub
val Accent: Color @Composable get() = if (LocalDarkTheme.current) DarkAccent else LightAccent
val Danger: Color @Composable get() = if (LocalDarkTheme.current) DarkDanger else LightDanger
val Done: Color @Composable get() = if (LocalDarkTheme.current) DarkDone else LightDone
val Warn: Color @Composable get() = if (LocalDarkTheme.current) DarkWarn else LightWarn
val TrackColor: Color @Composable get() = if (LocalDarkTheme.current) DarkTrack else LightTrack
val DividerColor: Color @Composable get() = if (LocalDarkTheme.current) DarkDivider else LightDivider

/** 风险提示这类「注意」块：浅色是淡黄底，深色是暗黄底。 */
val WarnBg: Color @Composable get() = if (LocalDarkTheme.current) DarkWarnBg else LightWarnBg
val WarnBorder: Color @Composable get() = if (LocalDarkTheme.current) DarkWarnBorder else LightWarnBorder
val WarnText: Color @Composable get() = if (LocalDarkTheme.current) DarkWarnText else LightWarnText
