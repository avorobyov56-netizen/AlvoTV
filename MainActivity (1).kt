package com.m3uplayer.app

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Bundle
import android.text.Editable
import android.text.InputType
import android.text.TextUtils
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.ViewOutlineProvider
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

private val BG = 0xFF0F1115.toInt()
private val SURF = 0xFF1A1D23.toInt()
private val SURF2 = 0xFF262A33.toInt()
private val PLAYING = 0xFF243056.toInt()
private val ACC = 0xFF5B8CFF.toInt()
private val TXT = 0xFFECEFF3.toInt()
private val MUT = 0xFF9AA3AF.toInt()
private val STAR = 0xFFF5A524.toInt()
private val PALETTE = intArrayOf(
    0xFF5B8CFF.toInt(), 0xFF7A4DFF.toInt(), 0xFF2BB8A6.toInt(),
    0xFFE8743B.toInt(), 0xFFD9467A.toInt(), 0xFF3FA34D.toInt()
)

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
    private lateinit var chipRow: LinearLayout
    private lateinit var countTv: TextView
    private lateinit var listView: ListView
    private var all: List<Ch> = emptyList()
    private var shown: List<Ch> = emptyList()
    private var groups: List<String> = emptyList()
    private var selGroup = -1
    private var favs = mutableSetOf<String>()
    private var current: Ch? = null
    private var retried = false
    private val prefs by lazy { getSharedPreferences("m3u", Context.MODE_PRIVATE) }
    private val M = ViewGroup.LayoutParams.MATCH_PARENT
    private val W = ViewGroup.LayoutParams.WRAP_CONTENT

    private fun dp(x: Int) = (x * resources.displayMetrics.density).toInt()
    private fun toast(s: String) = Toast.makeText(this, s, Toast.LENGTH_LONG).show()

    private fun rounded(color: Int, r: Int): GradientDrawable {
        val d = GradientDrawable()
        d.setColor(color)
        d.cornerRadius = dp(r).toFloat()
        return d
    }

    private fun oval(color: Int): GradientDrawable {
        val d = GradientDrawable()
        d.shape = GradientDrawable.OVAL
        d.setColor(color)
        return d
    }

    private fun pill(label: String, bg: Int, fg: Int, onClick: () -> Unit): TextView {
        val t = TextView(this)
        t.text = label
        t.setTextColor(fg)
        t.textSize = 14f
        t.typeface = Typeface.DEFAULT_BOLD
        t.gravity = Gravity.CENTER
        t.setPadding(dp(16), dp(11), dp(16), dp(11))
        t.background = rounded(bg, 14)
        t.setOnClickListener { onClick() }
        return t
    }

    private fun field(h: String): EditText {
        val e = EditText(this)
        e.hint = h
        e.setHintTextColor(MUT)
        e.setTextColor(TXT)
        e.textSize = 15f
        e.isSingleLine = true
        e.background = rounded(SURF, 14)
        e.setPadding(dp(14), dp(12), dp(14), dp(12))
        return e
    }

    private val adapter = object : BaseAdapter() {
        override fun getCount() = shown.size
        override fun getItem(i: Int) = shown[i]
        override fun getItemId(i: Int) = i.toLong()
        override fun getView(i: Int, cv: View?, parent: ViewGroup?): View {
            val ctx = this@MainActivity
            val c = shown[i]
            val row: LinearLayout
            if (cv is LinearLayout) {
                row = cv
            } else {
                row = LinearLayout(ctx)
                row.orientation = LinearLayout.HORIZONTAL
                row.gravity = Gravity.CENTER_VERTICAL
                row.setPadding(dp(10), dp(10), dp(4), dp(10))
                val av = TextView(ctx)
                av.id = 4
                av.gravity = Gravity.CENTER
                av.textSize = 17f
                av.typeface = Typeface.DEFAULT_BOLD
                av.setTextColor(Color.WHITE)
                val alp = LinearLayout.LayoutParams(dp(42), dp(42))
                alp.rightMargin = dp(12)
                row.addView(av, alp)
                val col = LinearLayout(ctx)
                col.orientation = LinearLayout.VERTICAL
                col.layoutParams = LinearLayout.LayoutParams(0, W, 1f)
                val n = TextView(ctx)
                n.id = 1
                n.textSize = 16f
                n.setTextColor(TXT)
                n.maxLines = 1
                n.ellipsize = TextUtils.TruncateAt.END
                col.addView(n)
                val g = TextView(ctx)
                g.id = 2
                g.textSize = 12f
                g.setTextColor(MUT)
                g.maxLines = 1
                g.ellipsize = TextUtils.TruncateAt.END
                col.addView(g)
                row.addView(col)
                val s = TextView(ctx)
                s.id = 3
                s.textSize = 24f
                s.setPadding(dp(12), dp(4), dp(12), dp(4))
                row.addView(s)
            }
            row.background = rounded(if (current?.url == c.url) PLAYING else SURF, 14)
            row.findViewById<TextView>(1).text = c.name
            row.findViewById<TextView>(2).text = c.group
            val av = row.findViewById<TextView>(4)
            val letter = c.name.firstOrNull { it.isLetterOrDigit() }
            av.text = if (letter != null) letter.uppercaseChar().toString() else "•"
            av.background = oval(PALETTE[Math.abs(c.name.hashCode()) % PALETTE.size])
            val st = row.findViewById<TextView>(3)
            val fav = favs.contains(c.url)
            st.text = if (fav) "★" else "☆"
            st.setTextColor(if (fav) STAR else MUT)
            st.setOnClickListener { toggleFav(c) }
            return row
        }
    }

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        window.statusBarColor = BG
        window.navigationBarColor = BG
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

        val root = LinearLayout(this)
        root.orientation = LinearLayout.VERTICAL
        root.setBackgroundColor(BG)
        root.setPadding(dp(14), dp(10), dp(14), 0)
        root.fitsSystemWindows = true

        val head = LinearLayout(this)
        head.orientation = LinearLayout.HORIZONTAL
        head.gravity = Gravity.CENTER_VERTICAL
        val logo = ImageView(this)
        logo.setImageResource(R.drawable.ic_launcher)
        head.addView(logo, LinearLayout.LayoutParams(dp(36), dp(36)))
        val title = TextView(this)
        title.text = "M3U Плеер"
        title.textSize = 22f
        title.typeface = Typeface.DEFAULT_BOLD
        title.setTextColor(TXT)
        title.setPadding(dp(10), 0, 0, 0)
        head.addView(title)
        root.addView(head)

        pv = PlayerView(this)
        pv.player = player
        pv.visibility = View.GONE
        pv.background = rounded(0xFF000000.toInt(), 16)
        pv.outlineProvider = ViewOutlineProvider.BACKGROUND
        pv.clipToOutline = true
        val plp = LinearLayout.LayoutParams(M, dp(210))
        plp.topMargin = dp(10)
        root.addView(pv, plp)

        nowTv = TextView(this)
        nowTv.setTextColor(ACC)
        nowTv.textSize = 14f
        nowTv.typeface = Typeface.DEFAULT_BOLD
        nowTv.maxLines = 1
        nowTv.ellipsize = TextUtils.TruncateAt.END
        nowTv.setPadding(dp(4), dp(6), dp(4), 0)
        nowTv.visibility = View.GONE
        root.addView(nowTv)

        val urlRow = LinearLayout(this)
        urlRow.orientation = LinearLayout.HORIZONTAL
        urlRow.gravity = Gravity.CENTER_VERTICAL
        urlEt = field("Ссылка на m3u плейлист")
        urlEt.inputType = InputType.TYPE_TEXT_VARIATION_URI
        urlEt.setText(prefs.getString("url", ""))
        urlRow.addView(urlEt, LinearLayout.LayoutParams(0, W, 1f))
        val loadBtn = pill("Загрузить", ACC, Color.WHITE) { loadUrl() }
        val llp = LinearLayout.LayoutParams(W, W)
        llp.leftMargin = dp(8)
        urlRow.addView(loadBtn, llp)
        val fileBtn = pill("Файл", SURF2, TXT) {
            val i = Intent(Intent.ACTION_OPEN_DOCUMENT)
            i.addCategory(Intent.CATEGORY_OPENABLE)
            i.type = "*/*"
            startActivityForResult(i, 1)
        }
        val flp = LinearLayout.LayoutParams(W, W)
        flp.leftMargin = dp(6)
        urlRow.addView(fileBtn, flp)
        val ulp = LinearLayout.LayoutParams(M, W)
        ulp.topMargin = dp(12)
        root.addView(urlRow, ulp)

        searchEt = field("Поиск по названию")
        searchEt.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun afterTextChanged(s: Editable?) { filter() }
        })
        val slp = LinearLayout.LayoutParams(M, W)
        slp.topMargin = dp(10)
        root.addView(searchEt, slp)

        val hs = HorizontalScrollView(this)
        hs.isHorizontalScrollBarEnabled = false
        chipRow = LinearLayout(this)
        chipRow.orientation = LinearLayout.HORIZONTAL
        hs.addView(chipRow)
        val hlp = LinearLayout.LayoutParams(M, W)
        hlp.topMargin = dp(10)
        root.addView(hs, hlp)

        countTv = TextView(this)
        countTv.setTextColor(MUT)
        countTv.textSize = 12f
        countTv.setPadding(dp(4), dp(10), 0, dp(6))
        root.addView(countTv)

        val box = FrameLayout(this)
        listView = ListView(this)
        listView.adapter = adapter
        listView.divider = ColorDrawable(Color.TRANSPARENT)
        listView.dividerHeight = dp(6)
        listView.selector = ColorDrawable(Color.TRANSPARENT)
        listView.clipToPadding = false
        listView.setPadding(0, 0, 0, dp(16))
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
        val emptyTv = TextView(this)
        emptyTv.text = "Загрузите плейлист по ссылке\nили выберите файл"
        emptyTv.gravity = Gravity.CENTER
        emptyTv.setTextColor(MUT)
        emptyTv.textSize = 15f
        box.addView(listView, FrameLayout.LayoutParams(M, M))
        box.addView(emptyTv, FrameLayout.LayoutParams(M, M))
        listView.emptyView = emptyTv
        root.addView(box, LinearLayout.LayoutParams(M, 0, 1f))
        setContentView(root)

        val f = File(filesDir, "last.m3u")
        if (f.exists()) {
            try { setPlaylist(f.readText(), false) } catch (e: Exception) {}
        }
    }

    private fun play(c: Ch, asHls: Boolean = false) {
        if (!asHls) retried = false
        current = c
        nowTv.text = "▶  " + c.name
        nowTv.visibility = View.VISIBLE
        pv.visibility = View.VISIBLE
        val item = if (asHls)
            MediaItem.Builder().setUri(c.url).setMimeType(MimeTypes.APPLICATION_M3U8).build()
        else MediaItem.fromUri(c.url)
        player.setMediaItem(item)
        player.prepare()
        player.playWhenReady = true
        adapter.notifyDataSetChanged()
    }

    private fun toggleFav(c: Ch) {
        if (!favs.remove(c.url)) favs.add(c.url)
        prefs.edit().putStringSet("favs", HashSet(favs)).apply()
        filter()
    }

    private fun rebuildChips() {
        chipRow.removeAllViews()
        val items = ArrayList<Pair<String, Int>>()
        items.add(Pair("Все (" + all.size + ")", -1))
        items.add(Pair("★ Избранное", -2))
        groups.forEachIndexed { i, g -> items.add(Pair(g, i)) }
        for (it in items) {
            val key = it.second
            val t = TextView(this)
            t.text = it.first
            t.textSize = 13f
            t.tag = key
            t.setPadding(dp(14), dp(8), dp(14), dp(8))
            t.setOnClickListener {
                selGroup = key
                styleChips()
                filter()
            }
            val lp = LinearLayout.LayoutParams(W, W)
            lp.rightMargin = dp(6)
            chipRow.addView(t, lp)
        }
        styleChips()
    }

    private fun styleChips() {
        for (i in 0 until chipRow.childCount) {
            val t = chipRow.getChildAt(i) as TextView
            val on = (t.tag as Int) == selGroup
            t.background = rounded(if (on) ACC else SURF2, 18)
            t.setTextColor(if (on) Color.WHITE else MUT)
        }
    }

    private fun filter() {
        val q = searchEt.text.toString().trim().lowercase()
        val g = if (selGroup >= 0 && selGroup < groups.size) groups[selGroup] else null
        shown = all.filter { c ->
            (selGroup != -2 || favs.contains(c.url)) &&
                (g == null || c.group == g) &&
                (q.isEmpty() || c.name.lowercase().contains(q))
        }
        countTv.text = if (all.isEmpty()) "" else "Каналов: " + shown.size
        adapter.notifyDataSetChanged()
    }

    private fun setPlaylist(text: String, save: Boolean = true) {
        val list = parseM3u(text.removePrefix("\uFEFF"))
        if (list.isEmpty()) { toast("В плейлисте нет каналов"); return }
        all = list
        groups = list.map { it.group }.distinct().sorted()
        selGroup = -1
        if (save) {
            try { File(filesDir, "last.m3u").writeText(text) } catch (e: Exception) {}
        }
        rebuildChips()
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
