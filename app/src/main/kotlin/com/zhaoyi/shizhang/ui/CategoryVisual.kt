package com.zhaoyi.shizhang.ui

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import com.composables.icons.lucide.ArrowDownLeft
import com.composables.icons.lucide.ArrowUpRight
import com.composables.icons.lucide.Baby
import com.composables.icons.lucide.Briefcase
import com.composables.icons.lucide.Bus
import com.composables.icons.lucide.CreditCard
import com.composables.icons.lucide.Dumbbell
import com.composables.icons.lucide.GraduationCap
import com.composables.icons.lucide.HandCoins
import com.composables.icons.lucide.Laptop
import com.composables.icons.lucide.PawPrint
import com.composables.icons.lucide.Percent
import com.composables.icons.lucide.Plane
import com.composables.icons.lucide.ReceiptText
import com.composables.icons.lucide.ShieldCheck
import com.composables.icons.lucide.Shirt
import com.composables.icons.lucide.Sparkles
import com.composables.icons.lucide.Trophy
import com.composables.icons.lucide.Undo2
import com.composables.icons.lucide.Zap
import com.composables.icons.lucide.ChartPie
import com.composables.icons.lucide.Ellipsis
import com.composables.icons.lucide.Gamepad2
import com.composables.icons.lucide.Gift
import com.composables.icons.lucide.House
import com.composables.icons.lucide.Lucide
import com.composables.icons.lucide.ShoppingCart
import com.composables.icons.lucide.Smartphone
import com.composables.icons.lucide.Stethoscope
import com.composables.icons.lucide.Utensils
import com.composables.icons.lucide.Wallet

/**
 * 分类的视觉标识。
 *
 * 图标来自 Lucide：24dp 网格、2px 描边、圆角端点，与 Miuix（HyperOS）的线性风格一致。
 * Miuix 自带的 extended / glass 两套图标只覆盖系统功能类，没有餐饮、购物、医疗这些
 * 生活类目，所以分类统一用 Lucide，导航栏/顶栏仍用 Miuix 原生图标。
 */
data class CategoryVisual(val icon: ImageVector, val color: Color)

fun categoryVisual(category: String): CategoryVisual =
    categoryIconVisual(com.zhaoyi.shizhang.data.CustomCategories.icon(category))

// 图标选择器直接读取原始图标，避免分类改图标以后覆盖原选项。
internal fun categoryIconVisual(key: String): CategoryVisual = when (key) {
    "餐饮" -> CategoryVisual(Lucide.Utensils, Color(0xFFF57C00))
    "交通" -> CategoryVisual(Lucide.Bus, Color(0xFF1E88E5))
    "购物" -> CategoryVisual(Lucide.ShoppingCart, Color(0xFFD81B60))
    "居家" -> CategoryVisual(Lucide.House, Color(0xFF43A047))
    "娱乐" -> CategoryVisual(Lucide.Gamepad2, Color(0xFF8E24AA))
    "医疗" -> CategoryVisual(Lucide.Stethoscope, Color(0xFF00ACC1))
    "通讯" -> CategoryVisual(Lucide.Smartphone, Color(0xFF607D8B))
    "转账" -> CategoryVisual(Lucide.ArrowUpRight, Color(0xFF795548))
    "其他" -> CategoryVisual(Lucide.Ellipsis, Color(0xFF757575))
    "转账收款" -> CategoryVisual(Lucide.ArrowDownLeft, Color(0xFF26A69A))
    "工资" -> CategoryVisual(Lucide.Wallet, Color(0xFFFFA000))
    "红包" -> CategoryVisual(Lucide.Gift, Color(0xFFE53935))
    "理财收益" -> CategoryVisual(Lucide.ChartPie, Color(0xFF3949AB))
    "教育" -> CategoryVisual(Lucide.GraduationCap, Color(0xFF5E35B1))
    "旅行" -> CategoryVisual(Lucide.Plane, Color(0xFF039BE5))
    "服饰" -> CategoryVisual(Lucide.Shirt, Color(0xFFC2185B))
    "运动" -> CategoryVisual(Lucide.Dumbbell, Color(0xFF00897B))
    "数码" -> CategoryVisual(Lucide.Laptop, Color(0xFF546E7A))
    "水电" -> CategoryVisual(Lucide.Zap, Color(0xFFF9A825))
    "保险" -> CategoryVisual(Lucide.ShieldCheck, Color(0xFF6D4C41))
    "美容" -> CategoryVisual(Lucide.Sparkles, Color(0xFFEC407A))
    "宠物" -> CategoryVisual(Lucide.PawPrint, Color(0xFF7CB342))
    "母婴" -> CategoryVisual(Lucide.Baby, Color(0xFFF06292))
    "还款" -> CategoryVisual(Lucide.CreditCard, Color(0xFF8D6E63))
    "奖金" -> CategoryVisual(Lucide.Trophy, Color(0xFFFB8C00))
    "退款" -> CategoryVisual(Lucide.Undo2, Color(0xFF4DB6AC))
    "兼职" -> CategoryVisual(Lucide.Briefcase, Color(0xFF5C6BC0))
    "报销" -> CategoryVisual(Lucide.ReceiptText, Color(0xFF29B6F6))
    "分红" -> CategoryVisual(Lucide.HandCoins, Color(0xFFAB47BC))
    "利息" -> CategoryVisual(Lucide.Percent, Color(0xFF66BB6A))
    else -> extraIconVisual(key) ?: CategoryVisual(Lucide.Ellipsis, Color(0xFF757575))
}
