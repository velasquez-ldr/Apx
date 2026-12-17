package io.github.velasquez_ldr.apx

import android.content.ComponentName
import android.graphics.drawable.Drawable
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.TextView
import androidx.recyclerview.widget.RecyclerView

data class AppItem(
    val packageName: String,
    val label: CharSequence,
    val icon: Drawable,
    val frozen: Boolean = false,
    /** Actividad a abrir (solo para apps listadas con LauncherApps). */
    val launchComponent: ComponentName? = null,
)

class AppAdapter(
    private val style: Style,
    private val onClick: (AppItem) -> Unit,
    private val onAction: (AppItem) -> Unit = onClick,
    private val onLongClick: ((AppItem) -> Unit)? = null,
) : RecyclerView.Adapter<AppAdapter.Holder>() {

    enum class Style {
        /** Cuadrícula de iconos, como un launcher. */
        GRID,
        /** Fila con botón «Aislar». */
        INSTALL,
        /** Fila con estado y botón de opciones. */
        MANAGE,
    }

    private var items: List<AppItem> = emptyList()

    fun submit(newItems: List<AppItem>) {
        items = newItems
        @Suppress("NotifyDataSetChanged")
        notifyDataSetChanged()
    }

    override fun getItemCount() = items.size

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): Holder {
        val layout = if (style == Style.GRID) R.layout.item_app_grid else R.layout.item_app_row
        return Holder(LayoutInflater.from(parent.context).inflate(layout, parent, false))
    }

    override fun onBindViewHolder(holder: Holder, position: Int) {
        val item = items[position]
        holder.icon.setImageDrawable(item.icon)
        holder.icon.alpha = if (item.frozen) 0.45f else 1f
        holder.label.text = item.label
        holder.pkg?.text = item.packageName
        holder.badge?.visibility = if (item.frozen) View.VISIBLE else View.GONE
        holder.action?.visibility = if (style == Style.INSTALL) View.VISIBLE else View.GONE
        holder.more?.visibility = if (style == Style.MANAGE) View.VISIBLE else View.GONE
        holder.action?.setOnClickListener { onAction(item) }
        holder.more?.setOnClickListener { onAction(item) }
        holder.itemView.setOnClickListener { onClick(item) }
        holder.itemView.setOnLongClickListener(onLongClick?.let { cb -> View.OnLongClickListener { cb(item); true } })
    }

    class Holder(view: View) : RecyclerView.ViewHolder(view) {
        val icon: ImageView = view.findViewById(R.id.icon)
        val label: TextView = view.findViewById(R.id.label)
        val pkg: TextView? = view.findViewById(R.id.package_name)
        val badge: TextView? = view.findViewById(R.id.badge)
        val action: View? = view.findViewById(R.id.action)
        val more: View? = view.findViewById(R.id.more)
    }
}

/** Filtra por nombre o paquete. */
fun List<AppItem>.matching(query: String): List<AppItem> {
    val q = query.trim()
    if (q.isEmpty()) return this
    return filter { it.label.contains(q, ignoreCase = true) || it.packageName.contains(q, ignoreCase = true) }
}
