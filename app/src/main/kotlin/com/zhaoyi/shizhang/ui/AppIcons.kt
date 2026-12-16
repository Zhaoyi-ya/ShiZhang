package com.zhaoyi.shizhang.ui

import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.symbol.Add
import top.yukonga.miuix.kmp.icon.symbol.AddCircle
import top.yukonga.miuix.kmp.icon.symbol.AfterSalesPolicy
import top.yukonga.miuix.kmp.icon.symbol.Ai
import top.yukonga.miuix.kmp.icon.symbol.Album1
import top.yukonga.miuix.kmp.icon.symbol.AppData
import top.yukonga.miuix.kmp.icon.symbol.ChevronBackward
import top.yukonga.miuix.kmp.icon.symbol.ChevronForward
import top.yukonga.miuix.kmp.icon.symbol.Close1
import top.yukonga.miuix.kmp.icon.symbol.Profile
import top.yukonga.miuix.kmp.icon.symbol.Settings
import top.yukonga.miuix.kmp.icon.symbol.Filter
import top.yukonga.miuix.kmp.icon.symbol.Reset
import top.yukonga.miuix.kmp.icon.symbol.Date
import top.yukonga.miuix.kmp.icon.symbol.Delete
import top.yukonga.miuix.kmp.icon.symbol.ExpandLess
import top.yukonga.miuix.kmp.icon.symbol.ExpandMore1
import top.yukonga.miuix.kmp.icon.symbol.Lock
import top.yukonga.miuix.kmp.icon.symbol.Next
import top.yukonga.miuix.kmp.icon.symbol.Ok
import top.yukonga.miuix.kmp.icon.symbol.Search
import top.yukonga.miuix.kmp.icon.symbol.Send
import top.yukonga.miuix.kmp.symbol.SymbolWeights
import top.yukonga.miuix.kmp.symbol.toImageVector

// 缓存 Symbol 的矢量图，供接收 ImageVector 的组件复用。
internal object AppIcons {
    val Profile by lazy { MiuixIcons.Symbol.Profile.toImageVector() }
    val Settings by lazy { MiuixIcons.Symbol.Settings.toImageVector() }
    val Filter by lazy { MiuixIcons.Symbol.Filter.toImageVector() }
    val Reset by lazy { MiuixIcons.Symbol.Reset.toImageVector() }
    val Add by lazy { MiuixIcons.Symbol.Add.toImageVector() }
    val AddCircle by lazy { MiuixIcons.Symbol.AddCircle.toImageVector() }
    val AfterSalesPolicy by lazy { MiuixIcons.Symbol.AfterSalesPolicy.toImageVector() }
    val Ai by lazy { MiuixIcons.Symbol.Ai.toImageVector() }
    val Album by lazy { MiuixIcons.Symbol.Album1.toImageVector() }
    val AppData by lazy { MiuixIcons.Symbol.AppData.toImageVector() }
    val ChevronBackward by lazy { MiuixIcons.Symbol.ChevronBackward.toImageVector() }
    val ChevronForward by lazy { MiuixIcons.Symbol.ChevronForward.toImageVector() }
    val Close by lazy { MiuixIcons.Symbol.Close1.toImageVector() }
    val Calendar by lazy { MiuixIcons.Symbol.Date.toImageVector() }
    val Delete by lazy { MiuixIcons.Symbol.Delete.toImageVector() }
    val ExpandLess by lazy { MiuixIcons.Symbol.ExpandLess.toImageVector() }
    val ExpandMore by lazy { MiuixIcons.Symbol.ExpandMore1.toImageVector() }
    val Ok by lazy { MiuixIcons.Symbol.Ok.toImageVector() }
    val Lock by lazy { MiuixIcons.Symbol.Lock.toImageVector() }
    val PreferenceArrow by lazy { MiuixIcons.Symbol.Next.toImageVector(weight = SymbolWeights.Light) }
    val Search by lazy { MiuixIcons.Symbol.Search.toImageVector() }
    val Send by lazy { MiuixIcons.Symbol.Send.toImageVector() }
}
