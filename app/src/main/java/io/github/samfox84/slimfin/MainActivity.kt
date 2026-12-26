package io.github.samfox84.slimfin

import android.app.Activity
import android.app.AlertDialog
import android.app.ProgressDialog
import android.content.Intent
import android.os.Bundle
import android.view.View
import android.widget.TextView
import android.widget.Toast
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.RecyclerView

class MainActivity : Activity() {

    private enum class Tab { CONTINUE, FILMS, SHOWS }

    private lateinit var grid: RecyclerView
    private lateinit var message: TextView
    private lateinit var tabs: Map<Tab, TextView>
    private lateinit var updateButton: TextView
    private val adapter = PosterAdapter(::open)
    private var tab = Tab.CONTINUE
    private var update: Updater.Update? = null
    private var loaded = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Jf.init(this)
        Images.init(this)
        intent?.let { if (it.action == Updater.ACTION_STATUS) handleInstall(it) }
        if (!Jf.signedIn) {
            startActivity(Intent(this, LoginActivity::class.java))
            finish()
            return
        }
        setContentView(R.layout.activity_main)
        grid = findViewById(R.id.grid)
        message = findViewById(R.id.message)
        updateButton = findViewById(R.id.update)
        val columns = maxOf(4, (resources.configuration.screenWidthDp - 96) / 140)
        grid.layoutManager = GridLayoutManager(this, columns)
        grid.adapter = adapter
        grid.setItemViewCacheSize(30)
        tabs = mapOf(Tab.CONTINUE to findViewById(R.id.tab_continue),
                     Tab.FILMS to findViewById(R.id.tab_films),
                     Tab.SHOWS to findViewById(R.id.tab_shows))
        tab = Tab.entries[getPreferences(MODE_PRIVATE).getInt("tab", 0)]
        tabs.forEach { (t, v) ->
            v.setOnClickListener { select(t) }
            v.setOnFocusChangeListener { _, f -> if (f && t != tab) select(t) }
        }
        findViewById<View>(R.id.settings).setOnClickListener { settings() }
        updateButton.setOnClickListener { update?.let(::installUpdate) }
        select(tab)
        tabs[tab]?.requestFocus()
        checkForUpdate()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        if (intent.action == Updater.ACTION_STATUS) handleInstall(intent)
    }

    override fun onRestart() {
        super.onRestart()
        /* Back from playing: progress and the continue list changed. */
        if (Jf.signedIn) load()
    }

    private fun select(t: Tab) {
        tab = t
        getPreferences(MODE_PRIVATE).edit().putInt("tab", t.ordinal).apply()
        tabs.forEach { (k, v) -> v.isSelected = k == t }
        load()
    }

    private fun load() {
        val wanted = tab
        if (adapter.items.isEmpty()) showMessage("Loading...")
        background({
            when (wanted) {
                Tab.CONTINUE -> {
                    val resume = Jf.resume()
                    val ids = resume.map { it.seriesId ?: it.id }.toSet()
                    resume + Jf.nextUp().filter { (it.seriesId ?: it.id) !in ids }
                }
                Tab.FILMS -> Jf.films()
                Tab.SHOWS -> Jf.shows()
            }
        }) { r ->
            if (wanted != tab) return@background
            r.onSuccess { list ->
                adapter.items = list
                if (list.isEmpty()) showMessage(
                    if (wanted == Tab.CONTINUE) "Nothing in progress. Pick something from Films or TV Shows."
                    else "Nothing here yet.")
                else message.visibility = View.GONE
            }.onFailure {
                if (it.message == "HTTP 401") { Jf.signOut(); startActivity(Intent(this, LoginActivity::class.java)); finish() }
                else showMessage("Can't reach the server (${it.message}).\nCheck it's on, then press a tab to try again.")
            }
        }
    }

    private fun showMessage(text: String) {
        message.text = text
        message.visibility = View.VISIBLE
    }

    private fun open(item: Item) {
        if (item.isSeries) {
            startActivity(Intent(this, SeriesActivity::class.java)
                .putExtra("id", item.id).putExtra("name", item.name).putExtra("tag", item.imageTag))
            return
        }
        play(this, item)
    }

    private fun settings() {
        val options = arrayOf("Check for updates now", "Sign out", "About SlimFin ${BuildConfig.VERSION_NAME}")
        AlertDialog.Builder(this).setTitle("Settings").setItems(options) { _, which ->
            when (which) {
                0 -> checkForUpdate(manual = true)
                1 -> AlertDialog.Builder(this).setMessage("Sign out of ${Jf.server}?")
                    .setPositiveButton("Sign out") { _, _ ->
                        Jf.signOut(); startActivity(Intent(this, LoginActivity::class.java)); finish()
                    }.setNegativeButton("Cancel", null).show()
                2 -> AlertDialog.Builder(this).setTitle("SlimFin ${BuildConfig.VERSION_NAME}")
                    .setMessage("A fast, minimal Jellyfin client for Fire TV.\nServer: ${Jf.server}\n\nOpen source (GPL-3.0)\ngithub.com/Samfox84/SlimFin")
                    .setPositiveButton("OK", null).show()
            }
        }.show()
    }

    /** At every launch, and from the settings. */
    private fun checkForUpdate(manual: Boolean = false) {
        background({ Updater.check() }) { r ->
            update = r.getOrNull()
            updateButton.visibility = if (update != null) View.VISIBLE else View.GONE
            update?.let { updateButton.text = "Update to ${it.name}" }
            if (manual) {
                val u = update
                when {
                    r.isFailure -> Toast.makeText(this, "Couldn't check for updates", Toast.LENGTH_LONG).show()
                    u == null -> Toast.makeText(this, "SlimFin is up to date (${BuildConfig.VERSION_NAME})", Toast.LENGTH_LONG).show()
                    else -> installUpdate(u)
                }
            }
        }
    }

    @Suppress("DEPRECATION")
    private fun installUpdate(u: Updater.Update) {
        if (!Updater.canInstall(this)) {
            Toast.makeText(this, "Allow SlimFin to install apps, then press Update again", Toast.LENGTH_LONG).show()
            return
        }
        val dialog = ProgressDialog(this).apply {
            setTitle("Updating to ${u.name}"); setMessage("Downloading..."); isIndeterminate = false
            setProgressStyle(ProgressDialog.STYLE_HORIZONTAL); max = 100; setCancelable(false); show()
        }
        background({ Updater.install(applicationContext, u) { p -> runOnUiThread { dialog.progress = p } } }) { r ->
            dialog.dismiss()
            r.onFailure { Toast.makeText(this, "Update failed: ${it.message}", Toast.LENGTH_LONG).show() }
        }
    }

    private fun handleInstall(intent: Intent) {
        Updater.onStatus(this, intent)?.let { Toast.makeText(this, it, Toast.LENGTH_LONG).show() }
    }

    companion object {
        /** Plays a film or episode, asking first when it can resume. */
        fun play(activity: Activity, item: Item) {
            val start = Intent(activity, PlayerActivity::class.java).putExtra("id", item.id)
            if (item.positionTicks > 0 && !item.played) {
                AlertDialog.Builder(activity).setTitle(item.name)
                    .setItems(arrayOf("Resume from ${formatTicks(item.positionTicks)}", "Play from the start")) { _, w ->
                        activity.startActivity(start.putExtra("start", if (w == 0) item.positionTicks else 0L))
                    }.show()
            } else activity.startActivity(start.putExtra("start", 0L))
        }
    }
}
