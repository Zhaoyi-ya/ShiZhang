package com.zhaoyi.shizhang.island

/** Only offer channels explicitly listed for this login. The order can vary. */
enum class XiaomiVerification(val flag: Int, val channel: String) {
    SMS(4, "Phone"),
    EMAIL(8, "Email");

    companion object {
        fun select(options: List<Int>): XiaomiVerification? = when {
            SMS.flag in options -> SMS
            EMAIL.flag in options -> EMAIL
            else -> null
        }
    }
}
