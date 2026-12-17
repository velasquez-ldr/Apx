package io.github.velasquez_ldr.apx

import android.view.View
import android.widget.ImageView
import android.widget.TextView
import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat

/** Deja espacio para las barras del sistema (edge-to-edge es obligatorio en SDK 35+). */
fun View.applySystemBarPadding() {
    ViewCompat.setOnApplyWindowInsetsListener(this) { v, insets ->
        val bars = insets.getInsets(
            WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout()
        )
        v.setPadding(bars.left, bars.top, bars.right, bars.bottom)
        insets
    }
}

/** Rellena el estado vacío incluido con `@layout/view_empty`. */
fun View.showEmpty(
    visible: Boolean,
    @DrawableRes icon: Int = R.drawable.ic_box,
    @StringRes title: Int = 0,
    @StringRes body: Int = 0,
) {
    visibility = if (visible) View.VISIBLE else View.GONE
    if (!visible) return
    findViewById<ImageView>(R.id.empty_icon).setImageResource(icon)
    findViewById<TextView>(R.id.empty_title).apply {
        visibility = if (title != 0) View.VISIBLE else View.GONE
        if (title != 0) setText(title)
    }
    findViewById<TextView>(R.id.empty_body).apply {
        visibility = if (body != 0) View.VISIBLE else View.GONE
        if (body != 0) setText(body)
    }
}

fun View.onTextChanged(action: (String) -> Unit) {
    (this as TextView).addTextChangedListener(object : android.text.TextWatcher {
        override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
        override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
        override fun afterTextChanged(s: android.text.Editable?) = action(s?.toString().orEmpty())
    })
}
