package com.example.wordbot

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.graphics.*
import android.os.Handler
import android.os.Looper
import android.view.*
import android.view.accessibility.AccessibilityEvent
import android.widget.*
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import kotlin.math.*
import kotlin.random.Random

class BotService : AccessibilityService() {
    companion object { var instance: BotService? = null }

    private class Level(val letters: List<String>, val words: List<String>, val cols: Int)
    private class Stop(msg: String) : Exception(msg)

    private val main = Handler(Looper.getMainLooper())
    private val wm by lazy { getSystemService(WINDOW_SERVICE) as WindowManager }
    private val prefs by lazy { getSharedPreferences("bot", MODE_PRIVATE) }
    private var panel: LinearLayout? = null
    private lateinit var status: TextView
    private var worker: Thread? = null
    private var target = ""

    override fun onServiceConnected() { instance = this }
    override fun onAccessibilityEvent(e: AccessibilityEvent?) {}
    override fun onInterrupt() {}
    override fun onDestroy() { worker?.interrupt(); instance = null; super.onDestroy() }

    // ---------- النوافذ ----------
    private fun params(w: Int, h: Int) = WindowManager.LayoutParams(
        w, h, WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
        WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
            WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
        PixelFormat.TRANSLUCENT
    ).apply {
        gravity = Gravity.TOP or Gravity.LEFT
        layoutInDisplayCutoutMode =
            WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
    }

    private fun <T> ui(f: () -> T): T {
        var r: T? = null
        val latch = CountDownLatch(1)
        main.post { r = f(); latch.countDown() }
        latch.await()
        @Suppress("UNCHECKED_CAST")
        return r as T
    }

    fun showPanel() {
        if (panel != null) return
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(0xCC000000.toInt())
        }
        status = TextView(this).apply { setTextColor(Color.WHITE); text = "جاهز" }
        box.addView(status)
        fun button(t: String, f: () -> Unit) =
            box.addView(Button(this).apply { text = t; setOnClickListener { f() } })
        button("▶ / ⏸") { toggle() }
        button("إعادة التعليم") {
            worker?.interrupt()
            prefs.edit().remove("next").remove("gift").apply()
            prefs.all.keys.filter { it.startsWith("pos") || it.startsWith("t_") }
                .forEach { prefs.edit().remove(it).apply() }
            status.text = "سيتعلم من جديد"
        }
        button("✕") { worker?.interrupt(); wm.removeView(box); panel = null }
        wm.addView(box, params(-2, -2).apply { y = 100 })
        panel = box
    }

    private fun say(t: String) = main.post { status.text = t }

    // إخفاء اللوحة أثناء التصوير واللمس
    private fun panelHidden(hidden: Boolean) = ui {
        panel?.let {
            val p = it.layoutParams as WindowManager.LayoutParams
            p.alpha = if (hidden) 0f else 1f
            p.flags = if (hidden) p.flags or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
                      else p.flags and WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE.inv()
            wm.updateViewLayout(it, p)
        }
    }

    // ---------- الحلقة الرئيسية ----------
    private fun toggle() {
        if (worker?.isAlive == true) { worker?.interrupt(); status.text = "متوقف"; return }
        target = rootInActiveWindow?.packageName?.toString() ?: ""
        if (target.isEmpty() || target == packageName) { status.text = "افتح اللعبة أولًا"; return }
        worker = Thread {
            try { play() }
            catch (e: InterruptedException) { say("متوقف") }
            catch (e: Exception) { say(e.message ?: "خطأ") }
            finally { if (panel != null) main.post { panelHidden(false) } }
        }.also { it.start() }
    }

    private fun play() {
        val levels = loadLevels()
        while (true) {
            val n = prefs.getInt("level", 1)
            val lv = levels[n] ?: throw Stop("المستوى $n غير موجود في الملف")
            say("المستوى $n")
            pause(900, 1600)
            val pos = positions(lv)
            val letters = if (lv.cols > 0) lv.letters else identify(lv, pos)
            for (word in lv.words) {
                val path = findPath(word, letters, lv.cols)
                if (path == null) { say("تعذر تكوين $word"); continue }
                say("المستوى $n : $word")
                swipe(path.map { pos[it] })
                pause(500, 1300)
            }
            macro(if (n % 5 == 0) "gift" else "next")
            prefs.edit().putInt("level", n + 1).apply()
        }
    }

    private fun loadLevels(): Map<Int, Level> {
        val f = File(filesDir, "levels.json")
        if (!f.exists()) throw Stop("اختر ملف JSON أولًا")
        val a = JSONObject(f.readText()).getJSONArray("levels")
        return (0 until a.length()).associate { i ->
            val o = a.getJSONObject(i)
            val w = o.getJSONArray("words")
            o.getInt("level") to Level(
                o.getString("letters").uppercase().filter { !it.isWhitespace() }.map { it.toString() },
                (0 until w.length()).map { w.getString(it).uppercase() },
                o.optInt("cols", 0))
        }
    }

    // يختار مواقع الحروف؛ في الشبكة يشترط تجاور الحروف
    private fun findPath(word: String, letters: List<String>, cols: Int): List<Int>? {
        val path = ArrayList<Int>()
        fun dfs(k: Int): Boolean {
            if (k == word.length) return true
            for (i in letters.indices) {
                if (i in path || letters[i] != word[k].toString()) continue
                if (cols > 0 && path.isNotEmpty()) {
                    val p = path.last()
                    if (abs(i / cols - p / cols) > 1 || abs(i % cols - p % cols) > 1) continue
                }
                path.add(i)
                if (dfs(k + 1)) return true
                path.removeAt(path.lastIndex)
            }
            return false
        }
        return if (dfs(0)) path else null
    }

    // ---------- تعلم الأماكن والحروف ----------
    private fun positions(lv: Level): List<PointF> {
        val count = lv.letters.size
        val key = "pos_${lv.cols}_$count"
        prefs.getString(key, null)?.let { s ->
            val a = JSONArray(s)
            return (0 until count).map {
                PointF(a.getDouble(it * 2).toFloat(), a.getDouble(it * 2 + 1).toFloat())
            }
        }
        val list = ArrayList<PointF>()
        while (list.size < count) {
            val hint = if (lv.cols > 0) "انقر الخانات بالترتيب صفًا بعد صف"
                       else "انقر على مركز كل حرف"
            val s = capture("$hint (${list.size + 1}/$count)", false)
                ?: throw Stop("ألغيت التعليم")
            list.add(PointF(s[0], s[1]))
        }
        val a = JSONArray()
        list.forEach { a.put(it.x.toDouble()); a.put(it.y.toDouble()) }
        prefs.edit().putString(key, a.toString()).apply()
        return list
    }

    private fun identify(lv: Level, pos: List<PointF>): List<String> {
        val shot = screenshot()
        var minD = Float.MAX_VALUE
        for (i in pos.indices) for (j in i + 1 until pos.size)
            minD = min(minD, hypot(pos[i].x - pos[j].x, pos[i].y - pos[j].y))
        val glyphs = pos.map { glyph(shot, it, (minD * 0.3f).toInt()) }
        shot.recycle()

        val guess = glyphs.map { g ->
            lv.letters.distinct().map { it to distance(g, it) }
                .minByOrNull { it.second }!!
                .let { if (it.second < 0.15f) it.first else "?" }
        }
        if (guess.sorted() == lv.letters.sorted()) return guess

        val left = lv.letters.toMutableList()
        return pos.indices.map { i ->
            val options = left.distinct()
            val c = ask("ما الحرف داخل الدائرة الحمراء؟ (المستوى ${prefs.getInt("level", 1)})",
                        options + "إيقاف", pos[i])
            if (c == "إيقاف") throw Stop("متوقف")
            left.remove(c)
            val old = prefs.getString("t_$c", "")!!.split(",").filter { it.isNotEmpty() }
            prefs.edit().putString("t_$c", (old + glyphs[i]).takeLast(5).joinToString(",")).apply()
            c
        }
    }

    // صورة مصغرة 24×24 (أبيض/أسود) لشكل الحرف
    private fun glyph(b: Bitmap, p: PointF, r: Int): String {
        val size = r * 2
        val x0 = (p.x.toInt() - r).coerceIn(0, b.width - size)
        val y0 = (p.y.toInt() - r).coerceIn(0, b.height - size)
        val px = IntArray(size * size)
        b.getPixels(px, 0, size, x0, y0, size, size)
        val gray = IntArray(px.size) { gray(px[it]) }
        val hist = IntArray(256)
        gray.forEach { hist[it]++ }
        val total = gray.sumOf { it.toLong() }
        var wB = 0; var sumB = 0L; var best = 0.0; var th = 127
        for (t in 0..255) {          // Otsu
            wB += hist[t]; sumB += t.toLong() * hist[t]
            val wF = gray.size - wB
            if (wB == 0 || wF == 0) continue
            val d = sumB.toDouble() / wB - (total - sumB).toDouble() / wF
            val v = wB.toDouble() * wF * d * d
            if (v > best) { best = v; th = t }
        }
        val dark = gray.count { it <= th } < gray.size / 2
        val on = BooleanArray(gray.size) { (gray[it] <= th) == dark }
        var l = size; var t = size; var rt = 0; var bt = 0
        for (y in 0 until size) for (x in 0 until size) if (on[y * size + x]) {
            l = min(l, x); rt = max(rt, x); t = min(t, y); bt = max(bt, y)
        }
        val side = max(rt - l, bt - t) + 1
        val ox = (l + rt) / 2 - side / 2
        val oy = (t + bt) / 2 - side / 2
        return String(CharArray(576) {
            val x = ox + (it % 24) * side / 24
            val y = oy + (it / 24) * side / 24
            if (x in 0 until size && y in 0 until size && on[y * size + x]) '1' else '0'
        })
    }

    private fun distance(g: String, letter: String): Float =
        prefs.getString("t_$letter", "")!!.split(",").filter { it.length == g.length }
            .minOfOrNull { t -> g.indices.count { g[it] != t[it] } / g.length.toFloat() } ?: 1f

    private fun gray(c: Int) = (Color.red(c) * 3 + Color.green(c) * 6 + Color.blue(c)) / 10

    // ---------- تسجيل وتكرار النقرات ----------
    private fun patch(b: Bitmap, x: Float, y: Float): List<Int> {
        return (0 until 64).map {
            val px = (x.toInt() - 32 + (it % 8) * 9).coerceIn(0, b.width - 1)
            val py = (y.toInt() - 32 + (it / 8) * 9).coerceIn(0, b.height - 1)
            gray(b.getPixel(px, py))
        }
    }

    private fun macro(name: String) {
        val saved = prefs.getString(name, null) ?: return record(name)
        val a = JSONArray(saved)
        for (i in 0 until a.length()) {
            val o = a.getJSONObject(i)
            val s = FloatArray(5) { o.getJSONArray("s").getDouble(it).toFloat() }
            val want = o.getJSONArray("p")
            var found = false
            val end = System.currentTimeMillis() + 12000
            while (!found && System.currentTimeMillis() < end) {
                val shot = screenshot()
                val now = patch(shot, s[0], s[1])
                shot.recycle()
                found = now.indices.sumOf { abs(now[it] - want.getInt(it)) } / 64 < 28
                if (!found) pause(900, 1200)
            }
            if (!found) {
                val c = ask("لا أرى الزر المتوقع", listOf("أعد تعليمي", "اضغط على أي حال", "إيقاف"), null)
                if (c == "إيقاف") throw Stop("متوقف")
                if (c == "أعد تعليمي") { prefs.edit().remove(name).apply(); return record(name) }
            }
            pause(250, 700)
            replay(s)
            pause(700, 1200)
        }
    }

    private fun record(name: String) {
        val steps = JSONArray()
        val title = if (name == "gift") "علمني خطوات الهدايا" else "علمني الانتقال للمستوى التالي"
        while (true) {
            val s = capture("$title، وعند ظهور الحروف اضغط ✔", true) ?: break
            val shot = screenshot()      // قبل وصول النقرة للعبة
            val o = JSONObject()
                .put("s", JSONArray(s.map { it.toDouble() }))
                .put("p", JSONArray(patch(shot, s[0], s[1])))
            shot.recycle()
            steps.put(o)
            replay(s)
            pause(1200, 1300)
        }
        if (steps.length() > 0) prefs.edit().putString(name, steps.toString()).apply()
    }

    // طبقة تلتقط لمسة واحدة؛ ترجع null عند الضغط على زر الإنهاء
    private fun capture(msg: String, done: Boolean): FloatArray? {
        val q = LinkedBlockingQueue<FloatArray>()
        val view = ui {
            val root = FrameLayout(this)
            root.setBackgroundColor(0x22000000)
            root.addView(TextView(this).apply {
                text = msg; textSize = 16f
                setTextColor(Color.WHITE); setBackgroundColor(Color.BLACK)
            }, FrameLayout.LayoutParams(-2, -2, Gravity.TOP or Gravity.CENTER_HORIZONTAL)
                .apply { topMargin = 150 })
            root.addView(Button(this).apply {
                text = if (done) "✔" else "✕"
                setOnClickListener { q.offer(FloatArray(0)) }
            }, FrameLayout.LayoutParams(130, 130, Gravity.CENTER_VERTICAL or Gravity.LEFT))
            var x = 0f; var y = 0f
            root.setOnTouchListener { _, e ->
                if (e.action == MotionEvent.ACTION_DOWN) { x = e.rawX; y = e.rawY }
                if (e.action == MotionEvent.ACTION_UP)
                    q.offer(floatArrayOf(x, y, e.rawX, e.rawY,
                        (e.eventTime - e.downTime).coerceIn(50, 1500).toFloat()))
                true
            }
            wm.addView(root, params(-1, -1))
            root
        }
        try { return q.take().takeIf { it.isNotEmpty() } }
        finally { main.post { wm.removeView(view) }; Thread.sleep(200) }
    }

    private fun ask(msg: String, options: List<String>, mark: PointF?): String {
        val q = LinkedBlockingQueue<String>()
        val view = ui {
            val root = object : FrameLayout(this) {
                val paint = Paint().apply {
                    color = Color.RED; style = Paint.Style.STROKE; strokeWidth = 8f
                }
                override fun dispatchDraw(c: Canvas) {
                    super.dispatchDraw(c)
                    mark?.let { c.drawCircle(it.x, it.y, 80f, paint) }
                }
            }
            val box = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setBackgroundColor(Color.BLACK)
            }
            box.addView(TextView(this).apply { text = msg; setTextColor(Color.WHITE) })
            options.chunked(4).forEach { row ->
                val line = LinearLayout(this)
                row.forEach { o ->
                    line.addView(Button(this).apply {
                        text = o; setOnClickListener { q.offer(o) }
                    }, LinearLayout.LayoutParams(0, -2, 1f))
                }
                box.addView(line)
            }
            root.addView(box, FrameLayout.LayoutParams(-1, -2).apply { topMargin = 150 })
            wm.addView(root, params(-1, -1))
            root
        }
        try { return q.take() }
        finally { main.post { wm.removeView(view) }; Thread.sleep(300) }
    }

    // ---------- اللمس والتصوير ----------
    private fun pause(a: Long, b: Long) = Thread.sleep(Random.nextLong(a, b))

    private fun jitter() = Random.nextFloat() * 14f - 7f

    private fun swipe(points: List<PointF>) {
        val path = Path()
        var px = points[0].x + jitter()
        var py = points[0].y + jitter()
        path.moveTo(px, py)
        for (p in points.drop(1)) {
            val x = p.x + jitter()
            val y = p.y + jitter()
            // انحناء خفيف كحركة الأصبع
            path.quadTo((px + x) / 2 + jitter() * 2, (py + y) / 2 + jitter() * 2, x, y)
            px = x; py = y
        }
        gesture(path, (points.size - 1).coerceAtLeast(1) * Random.nextLong(140, 240))
    }

    private fun replay(s: FloatArray) {
        val path = Path().apply {
            moveTo(s[0].coerceAtLeast(0f), s[1].coerceAtLeast(0f))
            if (hypot(s[2] - s[0], s[3] - s[1]) > 30) lineTo(s[2], s[3])
        }
        gesture(path, s[4].toLong())
    }

    private fun gesture(path: Path, ms: Long) {
        val pkg = rootInActiveWindow?.packageName?.toString()
        if (pkg != null && pkg != target && pkg != packageName)
            throw Stop("خرجت من اللعبة، توقفت")
        panelHidden(true)
        Thread.sleep(80)
        val latch = CountDownLatch(1)
        var ok = false
        val g = GestureDescription.Builder()
            .addStroke(GestureDescription.StrokeDescription(path, 0, ms)).build()
        val sent = dispatchGesture(g, object : GestureResultCallback() {
            override fun onCompleted(d: GestureDescription?) { ok = true; latch.countDown() }
            override fun onCancelled(d: GestureDescription?) { latch.countDown() }
        }, main)
        if (sent) latch.await(ms + 2000, TimeUnit.MILLISECONDS)
        panelHidden(false)
        if (!ok) throw Stop("أُلغيت اللمسة")
    }

    private fun screenshot(): Bitmap {
        repeat(4) {
            panelHidden(true)
            Thread.sleep(400)
            val latch = CountDownLatch(1)
            var bmp: Bitmap? = null
            takeScreenshot(Display.DEFAULT_DISPLAY, mainExecutor,
                object : TakeScreenshotCallback {
                    override fun onSuccess(r: ScreenshotResult) {
                        val hw = Bitmap.wrapHardwareBuffer(r.hardwareBuffer, r.colorSpace)
                        bmp = hw?.copy(Bitmap.Config.ARGB_8888, false)
                        r.hardwareBuffer.close()
                        latch.countDown()
                    }
                    override fun onFailure(code: Int) = latch.countDown()
                })
            latch.await(3, TimeUnit.SECONDS)
            panelHidden(false)
            bmp?.let { return it }
            Thread.sleep(700)
        }
        throw Stop("تعذر تصوير الشاشة")
    }
}