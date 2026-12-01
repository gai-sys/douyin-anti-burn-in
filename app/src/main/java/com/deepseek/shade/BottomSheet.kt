package com.deepseek.shade

import android.app.Dialog
import android.content.Context
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.Drawable
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView

/** 底部抽屉：只显示应用图标与名称（不显示包名），点击即启动。 */
class BottomSheet(context: Context) : Dialog(context, R.style.Theme_Shade_Sheet) {

    private var onPick: ((String) -> Unit)? = null

    private val sheet = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        setBackgroundResource(R.drawable.bg_sheet)
    }

    init {
        val scrim = View(context).apply {
            setBackgroundColor(Color.TRANSPARENT)
            isClickable = true
            setOnClickListener { dismiss() }
        }
        val root = FrameLayout(context)
        root.addView(
            scrim,
            FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT,
            ),
        )
        root.addView(
            sheet,
            FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.BOTTOM,
            ),
        )
        setContentView(root)
        window?.apply {
            setGravity(Gravity.BOTTOM)
            setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
            setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
            addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND)
            setDimAmount(0.45f)
        }
        setCanceledOnTouchOutside(true)
    }

    fun bind(title: String, apps: List<AppEntry>, onPick: (String) -> Unit) {
        this.onPick = onPick
        val ctx = context
        sheet.removeAllViews()
        sheet.setPadding(Ui.dp(ctx, 18), Ui.dp(ctx, 14), Ui.dp(ctx, 18), Ui.dp(ctx, 18))

        sheet.addView(
            Ui.text(ctx, title, 16f, ctx.getColor(R.color.text)).apply {
                setPadding(Ui.dp(ctx, 6), Ui.dp(ctx, 4), Ui.dp(ctx, 6), Ui.dp(ctx, 8))
            },
        )

        for (app in apps) {
            sheet.addView(buildRow(app))
        }

        val cancel = Ui.text(ctx, "取消", 15f, ctx.getColor(R.color.text_weak)).apply {
            gravity = Gravity.CENTER
            setPadding(0, Ui.dp(ctx, 16), 0, Ui.dp(ctx, 6))
            setBackgroundResource(selectableItemBackground(ctx))
            setOnClickListener {
                this@BottomSheet.onPick = null
                dismiss()
            }
        }
        sheet.addView(cancel, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, Ui.dp(ctx, 48)))
    }

    private fun buildRow(app: AppEntry): LinearLayout {
        val ctx = context
        val row = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(Ui.dp(ctx, 6), Ui.dp(ctx, 10), Ui.dp(ctx, 6), Ui.dp(ctx, 10))
            setBackgroundResource(selectableItemBackground(ctx))
            isClickable = true
            isFocusable = true
            setOnClickListener {
                onPick?.invoke(app.pkg)
                dismiss()
            }
        }

        val icon = ImageView(ctx).apply {
            setImageDrawable(iconFor(app.pkg))
            layoutParams = LinearLayout.LayoutParams(Ui.dp(ctx, 44), Ui.dp(ctx, 44))
        }
        row.addView(icon)

        row.addView(
            Ui.text(ctx, app.label, 16f, ctx.getColor(R.color.text)).apply {
                setPadding(Ui.dp(ctx, 16), 0, 0, 0)
            },
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f),
        )

        if (!app.installed) {
            row.addView(Ui.text(ctx, "未安装", 11f, ctx.getColor(R.color.text_weak)))
        }
        return row
    }

    private fun iconFor(pkg: String): Drawable? {
        val pm = context.packageManager
        return try {
            pm.getApplicationIcon(pkg)
        } catch (t: Throwable) {
            try {
                pm.defaultActivityIcon
            } catch (t2: Throwable) {
                null
            }
        }
    }

    private fun selectableItemBackground(ctx: Context): Int {
        val out = TypedValue()
        ctx.theme.resolveAttribute(android.R.attr.selectableItemBackground, out, true)
        return out.resourceId
    }
}
