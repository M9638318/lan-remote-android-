package com.example.lantouchpad

import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.EditText
import android.widget.TextView

/** Small dependency-free glass styling layer for the native XML UI. */
object GlassTheme {
    private const val BG = 0xFF0A101B.toInt()
    private const val TEXT = 0xFFEAF2FC.toInt()
    private const val MUTED = 0xFFA5B4C8.toInt()
    private const val TEAL = 0xFF55D6BE.toInt()

    fun apply(root: View) {
        root.background = GradientDrawable(GradientDrawable.Orientation.TL_BR,
            intArrayOf(0xFF0A101B.toInt(), 0xFF111D2D.toInt(), 0xFF0B1421.toInt()))
        if (root is ViewGroup) applyChildren(root)
    }

    private fun applyChildren(parent: ViewGroup) {
        for (index in 0 until parent.childCount) {
            val view = parent.getChildAt(index)
            when (view.id) {
                R.id.mainColumn, R.id.sidePanel -> view.background = glassSurface(view, 0xCC142033.toInt())
                R.id.quickPanel, R.id.keyboardPanel, R.id.leftMenuPanel, R.id.rightMenuPanel ->
                    view.background = glassSurface(view, 0xEE142033.toInt())
            }
            when (view) {
                is Button -> styleButton(view)
                is EditText -> styleEditText(view)
                is TextView -> {
                    if (view.currentTextColor == Color.WHITE || view.currentTextColor == 0xFFECF4FF.toInt()) {
                        view.setTextColor(TEXT)
                    }
                    view.setLinkTextColor(TEAL)
                }
            }
            if (view is ViewGroup) applyChildren(view)
        }
    }

    private fun glassSurface(view: View, fill: Int): GradientDrawable {
        val density = view.resources.displayMetrics.density
        return GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
            intArrayOf(fill, 0xDD101A29.toInt())).apply {
            cornerRadius = 16f * density
            setStroke(density.toInt().coerceAtLeast(1), 0x6655D6BE.toInt())
        }
    }

    private fun styleButton(button: Button) {
        val accent = button.id == R.id.btnConnect || button.id == R.id.btnSendText ||
            button.id == R.id.btnSendFile || button.id == R.id.btnKeyboard
        val colors = if (accent) {
            intArrayOf(0xFF1E756F.toInt(), 0xFF154D55.toInt())
        } else {
            intArrayOf(0xFF26364A.toInt(), 0xFF182638.toInt())
        }
        val shape = GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, colors).apply {
            cornerRadius = button.resources.displayMetrics.density * 12f
            setStroke(button.resources.displayMetrics.density.toInt().coerceAtLeast(1), 0x6655D6BE.toInt())
        }
        val mask = GradientDrawable().apply {
            cornerRadius = button.resources.displayMetrics.density * 12f
            setColor(Color.WHITE)
        }
        button.background = RippleDrawable(ColorStateList.valueOf(0x4455D6BE), shape, mask)
        button.setTextColor(TEXT)
        button.isAllCaps = false
        button.stateListAnimator = null
        button.elevation = button.resources.displayMetrics.density * 2f
    }

    private fun styleEditText(editText: EditText) {
        val density = editText.resources.displayMetrics.density
        editText.background = GradientDrawable().apply {
            cornerRadius = 10f * density
            setColor(0xCC111D2C.toInt())
            setStroke(density.toInt().coerceAtLeast(1), 0x6655D6BE.toInt())
        }
        editText.setTextColor(TEXT)
        editText.setHintTextColor(MUTED)
        editText.setPadding((12 * density).toInt(), (8 * density).toInt(), (12 * density).toInt(), (8 * density).toInt())
    }
}
