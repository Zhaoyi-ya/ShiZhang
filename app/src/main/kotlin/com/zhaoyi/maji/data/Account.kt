package com.zhaoyi.maji.data

import androidx.room.Entity
import androidx.room.PrimaryKey
import java.util.UUID

/** 账户类型。仅用于选图标/做导入映射，不参与任何计算。 */
enum class AccountType { CASH, ALIPAY, WECHAT, BANK, OTHER }

/**
 * 一个账户（现金 / 支付宝 / 微信 / 银行卡 / 其它）。
 *
 * 只存"账户"这一层身份与初始余额，不存实时余额：
 * 余额 = initialBalance + 该账户下所有流水之和，实时算，避免两边不同步。
 */
@Entity(tableName = "accounts")
data class Account(
    @PrimaryKey val id: String = UUID.randomUUID().toString(),
    val name: String,
    val type: AccountType = AccountType.OTHER,
    /** 建账时的初始余额，用于算当前余额；不含在该账户的流水里。 */
    val initialBalance: Double = 0.0,
    /** 归档后不再出现在记账选择里，但历史数据与统计仍然保留。 */
    val archived: Boolean = false,
    val sortOrder: Int = 0,
)
