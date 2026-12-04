package com.zhaoyi.shizhang.ui

import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.symbol.Add
import top.yukonga.miuix.kmp.icon.symbol.AddCircle
import top.yukonga.miuix.kmp.icon.symbol.AfterSalesPolicy
import top.yukonga.miuix.kmp.icon.symbol.Ai
import top.yukonga.miuix.kmp.icon.symbol.Album1
import top.yukonga.miuix.kmp.icon.symbol.AppData
import top.yukonga.miuix.kmp.icon.symbol.AppSettings
import top.yukonga.miuix.kmp.icon.symbol.ChevronBackward
import top.yukonga.miuix.kmp.icon.symbol.ChevronForward
import top.yukonga.miuix.kmp.icon.symbol.Close1
import top.yukonga.miuix.kmp.icon.symbol.Delete
import top.yukonga.miuix.kmp.icon.symbol.ExpandLess
import top.yukonga.miuix.kmp.icon.symbol.ExpandMore1
import top.yukonga.miuix.kmp.icon.symbol.Lock
import top.yukonga.miuix.kmp.icon.symbol.Next
import top.yukonga.miuix.kmp.icon.symbol.Ok
import top.yukonga.miuix.kmp.icon.symbol.Search
import top.yukonga.miuix.kmp.icon.symbol.SelectAll
import top.yukonga.miuix.kmp.icon.symbol.Send
import top.yukonga.miuix.kmp.symbol.SymbolWeights
import top.yukonga.miuix.kmp.symbol.toImageVector

// 缓存 Symbol 的矢量图，供接收 ImageVector 的组件复用。
internal object AppIcons {
    val Add by lazy { MiuixIcons.Symbol.Add.toImageVector() }
    val AddCircle by lazy { MiuixIcons.Symbol.AddCircle.toImageVector() }
    val AfterSalesPolicy by lazy { MiuixIcons.Symbol.AfterSalesPolicy.toImageVector() }
    val Ai by lazy { MiuixIcons.Symbol.Ai.toImageVector() }
    val Album by lazy { MiuixIcons.Symbol.Album1.toImageVector() }
    val AppData by lazy { MiuixIcons.Symbol.AppData.toImageVector() }
    val AppSettings by lazy { MiuixIcons.Symbol.AppSettings.toImageVector() }
    val ChevronBackward by lazy { MiuixIcons.Symbol.ChevronBackward.toImageVector() }
    val ChevronForward by lazy { MiuixIcons.Symbol.ChevronForward.toImageVector() }
    val Close by lazy { MiuixIcons.Symbol.Close1.toImageVector() }
    val Delete by lazy { MiuixIcons.Symbol.Delete.toImageVector() }
    val ExpandLess by lazy { MiuixIcons.Symbol.ExpandLess.toImageVector() }
    val ExpandMore by lazy { MiuixIcons.Symbol.ExpandMore1.toImageVector() }
    val LightClose by lazy { MiuixIcons.Symbol.Close1.toImageVector(weight = SymbolWeights.Light) }
    val LightOk by lazy { MiuixIcons.Symbol.Ok.toImageVector(weight = SymbolWeights.Light) }
    val Lock by lazy { MiuixIcons.Symbol.Lock.toImageVector() }
    val PreferenceArrow by lazy { MiuixIcons.Symbol.Next.toImageVector(weight = SymbolWeights.Light) }
    val Search by lazy { MiuixIcons.Symbol.Search.toImageVector() }
    val SelectAll by lazy { MiuixIcons.Symbol.SelectAll.toImageVector() }
    val Send by lazy { MiuixIcons.Symbol.Send.toImageVector() }
}
