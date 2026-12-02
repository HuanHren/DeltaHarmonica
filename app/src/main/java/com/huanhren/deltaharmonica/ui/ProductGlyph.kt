package com.huanhren.deltaharmonica.ui

import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.symbol.Add
import top.yukonga.miuix.kmp.icon.symbol.ChevronBackward
import top.yukonga.miuix.kmp.icon.symbol.Close1
import top.yukonga.miuix.kmp.icon.symbol.Close2
import top.yukonga.miuix.kmp.icon.symbol.ExpandMore1
import top.yukonga.miuix.kmp.icon.symbol.Filter
import top.yukonga.miuix.kmp.icon.symbol.HomeScreen
import top.yukonga.miuix.kmp.icon.symbol.Info
import top.yukonga.miuix.kmp.icon.symbol.More
import top.yukonga.miuix.kmp.icon.symbol.Pause
import top.yukonga.miuix.kmp.icon.symbol.Play
import top.yukonga.miuix.kmp.icon.symbol.Playlist
import top.yukonga.miuix.kmp.icon.symbol.Scan
import top.yukonga.miuix.kmp.icon.symbol.Search
import top.yukonga.miuix.kmp.icon.symbol.Security1
import top.yukonga.miuix.kmp.icon.symbol.Settings
import top.yukonga.miuix.kmp.icon.symbol.SmallWindow
import top.yukonga.miuix.kmp.icon.symbol.SoundWave
import top.yukonga.miuix.kmp.symbol.Symbol
import top.yukonga.miuix.kmp.symbol.VariableSymbol

internal enum class ProductIcon(val symbol: VariableSymbol) {
    Home(MiuixIcons.Symbol.HomeScreen),
    Library(MiuixIcons.Symbol.Playlist),
    Play(MiuixIcons.Symbol.Play),
    Settings(MiuixIcons.Symbol.Settings),
    Wave(MiuixIcons.Symbol.SoundWave),
    Search(MiuixIcons.Symbol.Search),
    Add(MiuixIcons.Symbol.Add),
    More(MiuixIcons.Symbol.More),
    Close(MiuixIcons.Symbol.Close1),
    Down(MiuixIcons.Symbol.ExpandMore1),
    Stop(MiuixIcons.Symbol.Close2),
    Pause(MiuixIcons.Symbol.Pause),
    Filter(MiuixIcons.Symbol.Filter),
    Overlay(MiuixIcons.Symbol.SmallWindow),
    Calibration(MiuixIcons.Symbol.Scan),
    Shield(MiuixIcons.Symbol.Security1),
    Info(MiuixIcons.Symbol.Info),
    Back(MiuixIcons.Symbol.ChevronBackward),
}

@Composable
internal fun ProductGlyph(
    icon: ProductIcon,
    tint: Color,
    modifier: Modifier = Modifier.size(21.dp),
    weight: Float = 400f,
) {
    Symbol(icon.symbol, contentDescription = null, modifier = modifier, weight = weight, tint = tint)
}
