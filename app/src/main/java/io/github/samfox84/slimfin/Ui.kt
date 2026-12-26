package io.github.samfox84.slimfin

import android.app.Activity
import android.os.Handler
import android.os.Looper
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.TextView
import androidx.recyclerview.widget.RecyclerView
import java.util.concurrent.Executors

private val worker = Executors.newFixedThreadPool(2)
private val mainHandler = Handler(Looper.getMainLooper())

/** Runs [work] off the main thread, then [done] on it with the result or the error. */
fun <T> Activity.background(work: () -> T, done: (Result<T>) -> Unit) {
    worker.execute {
        val r = runCatching(work)
        mainHandler.post { if (!isFinishing && !isDestroyed) done(r) }
    }
}

fun formatTicks(ticks: Long): String {
    val s = ticks / 10_000_000
    return if (s >= 3600) "%d:%02d:%02d".format(s / 3600, s / 60 % 60, s % 60) else "%d:%02d".format(s / 60, s % 60)
}

fun minutes(ticks: Long) = if (ticks > 0) "${ticks / 600_000_000} min" else ""

/** Poster cards, for the main grid. */
class PosterAdapter(private val onClick: (Item) -> Unit) : RecyclerView.Adapter<PosterAdapter.Holder>() {
    init { setHasStableIds(true) }
    override fun getItemId(position: Int) = items[position].id.hashCode().toLong()
    var items: List<Item> = emptyList()
        set(value) { field = value; notifyDataSetChanged() }

    class Holder(v: View) : RecyclerView.ViewHolder(v) {
        val poster: ImageView = v.findViewById(R.id.poster)
        val title: TextView = v.findViewById(R.id.title)
        val sub: TextView = v.findViewById(R.id.sub)
        val progress: View = v.findViewById(R.id.progress)
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): Holder {
        val v = LayoutInflater.from(parent.context).inflate(R.layout.item_poster, parent, false)
        v.setOnFocusChangeListener { view, focused ->
            view.animate().scaleX(if (focused) 1.06f else 1f).scaleY(if (focused) 1.06f else 1f)
                .setDuration(90).start()
        }
        return Holder(v)
    }

    override fun getItemCount() = items.size

    override fun onBindViewHolder(h: Holder, position: Int) {
        val item = items[position]
        if (item.type == "Episode") {
            h.title.text = item.seriesName ?: item.name
            h.sub.text = "S${item.season ?: 0} E${item.episode ?: 0} · ${item.name}"
            Images.load(h.poster, Jf.image(item.seriesId ?: item.id, item.seriesImageTag ?: item.imageTag, 240))
        } else {
            h.title.text = item.name
            h.sub.text = listOfNotNull(item.year?.toString(), if (item.played) "Watched" else null).joinToString(" · ")
            Images.load(h.poster, Jf.image(item.id, item.imageTag, 240))
        }
        h.progress.post {
            val w = ((h.progress.parent as FrameLayout).width * item.progress).toInt()
            h.progress.layoutParams = h.progress.layoutParams.apply { width = w }
            h.progress.visibility = if (w > 0) View.VISIBLE else View.GONE
        }
        h.itemView.setOnClickListener { onClick(item) }
    }
}

/** Text rows, for seasons and episodes. */
class RowAdapter(
    private val label: (Item) -> Pair<String, String>,
    private val onFocus: ((Item) -> Unit)? = null,
    private val onClick: (Item) -> Unit,
) : RecyclerView.Adapter<RowAdapter.Holder>() {
    init { setHasStableIds(true) }
    override fun getItemId(position: Int) = items[position].id.hashCode().toLong()
    var items: List<Item> = emptyList()
        set(value) { field = value; notifyDataSetChanged() }
    var selected = -1
        set(value) { val old = field; field = value; if (old >= 0) notifyItemChanged(old); if (value >= 0) notifyItemChanged(value) }

    class Holder(v: View) : RecyclerView.ViewHolder(v) {
        val title: TextView = v.findViewById(R.id.title)
        val sub: TextView = v.findViewById(R.id.sub)
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int) =
        Holder(LayoutInflater.from(parent.context).inflate(R.layout.item_row, parent, false))

    override fun getItemCount() = items.size

    override fun onBindViewHolder(h: Holder, position: Int) {
        val item = items[position]
        val (t, s) = label(item)
        h.title.text = t
        h.sub.text = s
        h.sub.visibility = if (s.isEmpty()) View.GONE else View.VISIBLE
        h.itemView.isSelected = position == selected
        h.itemView.setOnClickListener { onClick(item) }
        h.itemView.setOnFocusChangeListener { _, focused -> if (focused) onFocus?.invoke(item) }
    }
}
