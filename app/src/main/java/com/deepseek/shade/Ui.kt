package com.deepseek.shade

import android.content.Context
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.TextView

object Ui {

    fun dp(context: Context, value: Int): Int =
        (value * context.resources.displayMetrics.density + 0.5f).toInt()

    fun text(context: Context, value: String, sp: Float, color: Int): TextView =
        TextView(context).apply {
            text = value
            textSize = sp
            setTextColor(color)
        }

    fun matchWrap(): LinearLayout.LayoutParams =
        LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT,
        )
}
