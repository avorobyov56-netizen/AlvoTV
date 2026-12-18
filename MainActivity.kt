package com.m3uplayer.app

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.net.Uri
import android.os.Bundle
import android.text.Editable
import android.text.InputType
import android.text.TextUtils
import android.text.TextWatcher
import android.view.View
import android.view.ViewGroup
import android.widget.*
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.ui.PlayerView
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import kotlin.concurrent.thread

data class Ch(val name: String, val group: String, val url: String)

fun parseM3u(text: String): List<Ch> {
    val out = ArrayList<Ch>()
    val rx = Regex("group-title=\"([^\"]*)\"", RegexOption.IGNORE_CASE)
    var name: String? = null
    var group = ""
    for (raw in text.lineSequence()) {
        val l = raw.trim()
        if (l.isEmpty()) continue
        if (l.startsWith("#EXTINF")) {
            val i = l.lastIndexOf(',')
            name = if (i >= 0) l.substring(i + 1).trim() else ""
            group = rx.find(l)?.groupValues?.get(1) ?: ""
        } else if (l.startsWith("#EXTGRP:")) {
            group = l.substring(8).trim()
        } else if (!l.startsWith("#")) {
            out.add(Ch(if (name.isNullOrEmpty()) l else name, if (group.isEmpty()) "Без группы" else group, l))
            name = null
            group = ""
        }
    }
    return out
}

class MainActivity : Activity() {
    private lateinit var player: ExoPlayer
    private lateinit var pv: PlayerView
    private lateinit var nowTv: TextView
    private lateinit var urlEt: EditText
    private lateinit var searchEt: EditText
    private lateinit var spinner: Spinner
    private lateinit var countTv: TextView
    private lateinit var listView: ListView
    private var all: List<Ch> = emptyList()
    private var shown: List<Ch> = emptyList()
    private var groups: List<String> = emptyList()
    private var favs = mutableSetOf<String>()
    private var current: Ch? = null
    private var retried = false
    private val prefs by lazy { getSharedPreferences("m3u", Context.MODE_PRIVATE) }

    private fun dp(x: Int) = (x * resources.displayMetrics.density).toInt()
    private fun toast(s: String) = Toast.makeText(this, s, Toast.LENGTH_LONG).show()

    private val adapter = object : BaseAdapter() {
        override fun getCount() = shown.size
        override fun getItem(i: Int) = shown[i]
        override fun getItemId(i: Int) = i.toLong()
        override fun getView(i: Int, cv: View?, parent: ViewGroup?): View {
            val ctx = this@MainActivity
            val c = shown[i]
            val row = cv ?: LinearLayout(ctx).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = android.view.Gravity.CENTER_VERTICAL
                setPadding(dp(4), dp(8), dp(4), dp(8))
                val col = LinearLayout(ctx).apply {
                    orientation = LinearLayout.VERTICAL
                    layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                    addView(TextView(ctx).apply {
                        id = 1; textSize = 16f; setTextColor(Color.BLACK)
                        maxLines = 1; ellipsize = TextUtils.TruncateAt.END
                    })
                    addView(TextView(ctx).apply {
                        id = 2; textSize = 12f; setTextColor(Color.GRAY)
                        maxLines = 1; ellipsize = TextUtils.TruncateAt.END
                    })
                }
                addView(col)
                addView(TextView(ctx).apply { id = 3; textSize = 24f; setPadding(dp(12), 0, dp(12), 0) })
            }
            row.findViewById<TextView>(1).text = c.name
            row.findViewById<TextView>(2).text = c.group
            val st = row.findViewById<TextView>(3)
            val fav = favs.contains(c.url)
            st.text = if (fav) "★" else "☆"
            st.setTextColor(if (fav) Color.parseColor("#F5A524") else Color.GRAY)
            st.setOnClickListener { toggleFav(c) }
            return row
        }
    }

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        favs = prefs.getStringSet("favs", emptySet())!!.toMutableSet()
        val http = DefaultHttpDataSource.Factory()
            .setAllowCrossProtocolRedirects(true)
            .setUserAgent("Mozilla/5.0")
        player = ExoPlayer.Builder(this).setMediaSourceFactory(DefaultMediaSourceFactory(http)).build()
        player.addListener(object : Player.Listener {
            override fun onPlayerError(error: PlaybackException) {
                val c = current ?: return
                if (!retried) {
                    retried = true
                    play(c, true)
                } else {
                    toast("Не удалось воспроизвести: " + error.errorCodeName)
                }
            }
        })

        val M = ViewGroup.LayoutParams.MATCH_PARENT
        val W = ViewGroup.LayoutParams.WRAP_CONTENT
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(8), dp(8), dp(8), dp(8))
            setBackgroundColor(Color.WHITE)
            fitsSystemWindows = true
        }
        pv = PlayerView(this)
        pv.player = player
        pv.visibility = View.GONE
        root.addView(pv, LinearLayout.LayoutParams(M, dp(220)))
        nowTv = TextView(this).apply { setTextColor(Color.DKGRAY); visibility = View.GONE }
        root.addView(nowTv)

        urlEt = EditText(this).apply {
            hint = "Ссылка на m3u плейлист"
            isSingleLine = true
            inputType = InputType.TYPE_TEXT_VARIATION_URI
            setText(prefs.getString("url", ""))
        }
        root.addView(urlEt, LinearLayout.LayoutParams(M, W))

        val btns = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        btns.addView(Button(this).apply {
            text = "Загрузить"
            setOnClickListener { loadUrl() }
        })
        btns.addView(Button(this).apply {
            text = "Файл…"
            setOnClickListener {
                val i = Intent(Intent.ACTION_OPEN_DOCUMENT)
                i.addCategory(Intent.CATEGORY_OPENABLE)
                i.type = "*/*"
                startActivityForResult(i, 1)
            }
        })
        root.addView(btns)

        searchEt = EditText(this).apply { hint = "Поиск"; isSingleLine = true }
        searchEt.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun afterTextChanged(s: Editable?) { filter() }
        })
        root.addView(searchEt, LinearLayout.LayoutParams(M, W))

        spinner = Spinner(this)
        spinner.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(p: AdapterView<*>?, v: View?, pos: Int, id: Long) { filter() }
            override fun onNothingSelected(p: AdapterView<*>?) {}
        }
        root.addView(spinner, LinearLayout.LayoutParams(M, W))

        countTv = TextView(this).apply { setTextColor(Color.GRAY) }
        root.addView(countTv)

        listView = ListView(this)
        listView.adapter = adapter
        listView.setOnItemClickListener { _, _, pos, _ -> play(shown[pos]) }
        listView.setOnItemLongClickListener { _, _, pos, _ ->
            try {
                val i = Intent(Intent.ACTION_VIEW)
                i.setDataAndType(Uri.parse(shown[pos].url), "video/*")
                startActivity(Intent.createChooser(i, "Открыть в плеере"))
            } catch (e: Exception) {
                toast("Нет подходящего приложения")
            }
            true
        }
        root.addView(listView, LinearLayout.LayoutParams(M, 0, 1f))
        setContentView(root)

        val f = File(filesDir, "last.m3u")
        if (f.exists()) {
            try { setPlaylist(f.readText(), false) } catch (e: Exception) {}
        }
    }

    private fun play(c: Ch, asHls: Boolean = false) {
        if (!asHls) retried = false
        current = c
        nowTv.text = c.name
        nowTv.visibility = View.VISIBLE
        pv.visibility = View.VISIBLE
        val item = if (asHls)
            MediaItem.Builder().setUri(c.url).setMimeType(MimeTypes.APPLICATION_M3U8).build()
        else MediaItem.fromUri(c.url)
        player.setMediaItem(item)
        player.prepare()
        player.playWhenReady = true
    }

    private fun toggleFav(c: Ch) {
        if (!favs.remove(c.url)) favs.add(c.url)
        prefs.edit().putStringSet("favs", HashSet(favs)).apply()
        filter()
    }

    private fun filter() {
        val q = searchEt.text.toString().trim().lowercase()
        val sel = spinner.selectedItemPosition
        val g = if (sel >= 2 && sel - 2 < groups.size) groups[sel - 2] else null
        shown = all.filter { c ->
            (sel != 1 || favs.contains(c.url)) &&
                (g == null || c.group == g) &&
                (q.isEmpty() || c.name.lowercase().contains(q))
        }
        countTv.text = "Каналов: " + shown.size
        adapter.notifyDataSetChanged()
    }

    private fun setPlaylist(text: String, save: Boolean = true) {
        val list = parseM3u(text.removePrefix("\uFEFF"))
        if (list.isEmpty()) { toast("В плейлисте нет каналов"); return }
        all = list
        groups = list.map { it.group }.distinct().sorted()
        val items = listOf("Все группы (" + list.size + ")", "★ Избранное") + groups
        spinner.adapter = ArrayAdapter(this, android.R.layout.simple_spinner_dropdown_item, items)
        if (save) {
            try { File(filesDir, "last.m3u").writeText(text) } catch (e: Exception) {}
        }
        filter()
    }

    private fun loadUrl() {
        val u = urlEt.text.toString().trim()
        if (u.isEmpty()) return
        toast("Загрузка…")
        thread {
            try {
                val c = URL(u).openConnection() as HttpURLConnection
                c.connectTimeout = 15000
                c.readTimeout = 30000
                c.setRequestProperty("User-Agent", "Mozilla/5.0")
                val t = c.inputStream.use { it.readBytes().toString(Charsets.UTF_8) }
                runOnUiThread {
                    prefs.edit().putString("url", u).apply()
                    setPlaylist(t)
                }
            } catch (e: Exception) {
                runOnUiThread { toast("Ошибка загрузки: " + e.message) }
            }
        }
    }

    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == 1 && resultCode == RESULT_OK) {
            val u = data?.data ?: return
            thread {
                try {
                    val t = contentResolver.openInputStream(u)!!.use { it.readBytes().toString(Charsets.UTF_8) }
                    runOnUiThread { setPlaylist(t) }
                } catch (e: Exception) {
                    runOnUiThread { toast("Не удалось прочитать файл") }
                }
            }
        }
    }

    override fun onStop() {
        super.onStop()
        player.pause()
    }

    override fun onDestroy() {
        super.onDestroy()
        player.release()
    }
}
