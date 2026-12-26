package io.github.samfox84.slimfin

import android.app.Activity
import android.os.Bundle
import android.view.View
import android.widget.ImageView
import android.widget.TextView
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView

class SeriesActivity : Activity() {
    private lateinit var seriesId: String
    private lateinit var message: TextView
    private val seasons = RowAdapter(
        label = { it.name to "" },
        onFocus = { showSeason(it) },
        onClick = { showSeason(it, focusEpisodes = true) })
    private val episodes = RowAdapter(
        label = { e ->
            val num = "${e.episode ?: ""}. ".takeIf { e.episode != null } ?: ""
            val state = when {
                e.played -> "Watched"
                e.positionTicks > 0 -> "Resume at ${formatTicks(e.positionTicks)}"
                else -> ""
            }
            "$num${e.name}" to listOf(minutes(e.runTicks), state).filter { it.isNotEmpty() }.joinToString(" · ")
        },
        onClick = { MainActivity.play(this, it) })
    private var shownSeason: String? = null
    private lateinit var episodeList: RecyclerView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Jf.init(this)
        Images.init(this)
        setContentView(R.layout.activity_series)
        seriesId = intent.getStringExtra("id")!!
        message = findViewById(R.id.message)
        findViewById<TextView>(R.id.name).text = intent.getStringExtra("name")
        Images.load(findViewById<ImageView>(R.id.poster), Jf.image(seriesId, intent.getStringExtra("tag"), 360))
        findViewById<RecyclerView>(R.id.seasons).apply {
            layoutManager = LinearLayoutManager(this@SeriesActivity); adapter = seasons
        }
        episodeList = findViewById<RecyclerView>(R.id.episodes).apply {
            layoutManager = LinearLayoutManager(this@SeriesActivity); adapter = episodes
        }
        loadSeasons()
    }

    override fun onRestart() {
        super.onRestart()
        shownSeason?.let { id -> seasons.items.firstOrNull { it.id == id }?.let { shownSeason = null; showSeason(it) } }
    }

    private fun loadSeasons() {
        background({ Jf.seasons(seriesId) }) { r ->
            r.onSuccess { list ->
                seasons.items = list
                /* The first season not fully watched. */
                val start = list.indexOfFirst { !it.played }.takeIf { it >= 0 } ?: 0
                list.getOrNull(start)?.let { showSeason(it, focusEpisodes = true) }
                if (list.isEmpty()) { message.text = "No episodes found."; message.visibility = View.VISIBLE }
            }.onFailure { message.text = "Can't load this show (${it.message})"; message.visibility = View.VISIBLE }
        }
    }

    private fun showSeason(season: Item, focusEpisodes: Boolean = false) {
        if (shownSeason == season.id) {
            if (focusEpisodes) episodeList.getChildAt(0)?.requestFocus()
            return
        }
        shownSeason = season.id
        seasons.selected = seasons.items.indexOf(season)
        background({ Jf.episodes(seriesId, season.id) }) { r ->
            if (shownSeason != season.id) return@background
            r.onSuccess { list ->
                episodes.items = list
                if (focusEpisodes) {
                    val next = list.indexOfFirst { !it.played }.takeIf { it >= 0 } ?: 0
                    episodeList.scrollToPosition(next)
                    episodeList.post { episodeList.findViewHolderForAdapterPosition(next)?.itemView?.requestFocus() }
                }
            }
        }
    }
}
