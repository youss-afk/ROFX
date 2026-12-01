package com.fpsoverlay

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ServiceInfo
import android.graphics.Color
import android.graphics.PixelFormat
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.IBinder
import android.os.Looper
import android.view.Gravity
import android.view.MotionEvent
import android.view.WindowManager
import android.widget.TextView
import java.io.BufferedReader
import java.io.IOException
import java.io.OutputStream
import kotlin.math.roundToInt

/**
 * بيقرأ FPS اللعبة الحقيقي من SurfaceFlinger:
 *   dumpsys SurfaceFlinger --latency "<layer>"
 * محتاج صلاحية DUMP (أمر adb مرة واحدة) أو root.
 * بيشتغل بشل واحد دايم (مش بيفتح process جديد كل ثانية) فخفيف جدًا.
 */
class OverlayService : Service() {

    private lateinit var wm: WindowManager
    private lateinit var lp: WindowManager.LayoutParams
    private var tv: TextView? = null
    private val main = Handler(Looper.getMainLooper())

    private val worker = HandlerThread("fps-sampler")
    private lateinit var bg: Handler
    private var running = false

    private var sh: Process? = null
    private var shIn: OutputStream? = null
    private var shOut: BufferedReader? = null

    private var layer: String? = null
    private var lastPkg = ""
    private var denied = false
    private var lastColor = 0

    private val screenReceiver = object : BroadcastReceiver() {
        override fun onReceive(c: Context, i: Intent) {
            if (i.action == Intent.ACTION_SCREEN_OFF) stopSampling() else startSampling()
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        wm = getSystemService(WINDOW_SERVICE) as WindowManager
        worker.start()
        bg = Handler(worker.looper)
        startAsForeground()
        createOverlay()
        registerReceiver(screenReceiver, IntentFilter().apply {
            addAction(Intent.ACTION_SCREEN_OFF)
            addAction(Intent.ACTION_SCREEN_ON)
        })
        startSampling()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_UPDATE) {
            applyPrefs(moveToSaved = true)
            closeShell() // عشان وضع root يتبدّل لو اتغيّر
        }
        return START_STICKY
    }

    // ---------- Overlay ----------

    private fun startAsForeground() {
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(
            NotificationChannel("fps", "FPS Overlay", NotificationManager.IMPORTANCE_MIN)
        )
        val n = Notification.Builder(this, "fps")
            .setSmallIcon(android.R.drawable.stat_notify_more)
            .setContentTitle("FPS Overlay شغال")
            .setOngoing(true)
            .build()
        if (Build.VERSION.SDK_INT >= 34)
            startForeground(1, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        else startForeground(1, n)
    }

    private fun createOverlay() {
        val sp = getSharedPreferences("p", MODE_PRIVATE)
        lp = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                    WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = sp.getInt("x", 50)
            y = sp.getInt("y", 120)
        }
        val v = TextView(this).apply {
            text = "-- FPS"
            setTextColor(Color.WHITE)
            setBackgroundColor(0x99000000.toInt())
            setPadding(16, 8, 16, 8)
            setOnTouchListener(dragListener())
        }
        tv = v
        wm.addView(v, lp)
        applyPrefs(moveToSaved = false)
    }

    private fun dragListener() = object : android.view.View.OnTouchListener {
        var sx = 0; var sy = 0; var tx = 0f; var ty = 0f
        override fun onTouch(view: android.view.View, e: MotionEvent): Boolean {
            when (e.action) {
                MotionEvent.ACTION_DOWN -> { sx = lp.x; sy = lp.y; tx = e.rawX; ty = e.rawY }
                MotionEvent.ACTION_MOVE -> {
                    lp.x = (sx + (e.rawX - tx)).toInt().coerceAtLeast(0)
                    lp.y = (sy + (e.rawY - ty)).toInt().coerceAtLeast(0)
                    wm.updateViewLayout(view, lp)
                }
                MotionEvent.ACTION_UP -> getSharedPreferences("p", MODE_PRIVATE).edit()
                    .putInt("x", lp.x).putInt("y", lp.y).apply()
            }
            return true
        }
    }

    private fun applyPrefs(moveToSaved: Boolean) {
        val v = tv ?: return
        val sp = getSharedPreferences("p", MODE_PRIVATE)
        v.textSize = sp.getInt("size", 16).toFloat()
        var f = WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS
        if (sp.getBoolean("locked", false)) f = f or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
        lp.flags = f
        if (moveToSaved) { lp.x = sp.getInt("x", 50); lp.y = sp.getInt("y", 120) }
        wm.updateViewLayout(v, lp)
    }

    private fun show(text: String, color: Int) {
        main.post {
            tv?.let {
                it.text = text
                if (color != lastColor) { it.setTextColor(color); lastColor = color }
            }
        }
    }

    // ---------- Sampling ----------

    private val tick = object : Runnable {
        override fun run() {
            if (!running) return
            try { sample() } catch (e: Exception) {
                closeShell(); layer = null
                show("-- FPS", Color.WHITE)
            }
            if (running) bg.postDelayed(this, 1000)
        }
    }

    private fun startSampling() {
        if (running) return
        running = true
        bg.post(tick)
    }

    private fun stopSampling() {
        running = false
        bg.removeCallbacks(tick)
    }

    private fun sample() {
        if (!ensureShell()) { show("no shell", Color.RED); return }
        val sp = getSharedPreferences("p", MODE_PRIVATE)
        val pkg = sp.getString("pkg", "com.dts.freefireth")!!.trim()
        if (pkg != lastPkg) { lastPkg = pkg; layer = null }
        if (pkg.isEmpty()) { show("حدد اللعبة", Color.WHITE); return }

        if (layer == null) layer = findLayer(pkg)
        val l = layer
        if (l == null) {
            if (denied) show("!DUMP", Color.RED) else show("-- FPS", Color.WHITE)
            return
        }
        val fps = readFps(l)
        if (fps == null) { layer = null; show("-- FPS", Color.WHITE); return }
        val c = when { fps >= 55 -> Color.GREEN; fps >= 30 -> Color.YELLOW; else -> Color.RED }
        show("$fps FPS", c)
    }

    private fun findLayer(pkg: String): String? {
        val lines = run("dumpsys SurfaceFlinger --list")
        denied = lines.any { it.contains("Permission Denial") || it.contains("SecurityException") }
        val c = lines.filter { it.contains(pkg) }
        return c.firstOrNull { it.startsWith("SurfaceView") && it.contains("BLAST") }
            ?: c.firstOrNull { it.startsWith("SurfaceView") }
            ?: c.lastOrNull()
    }

    private fun readFps(layerName: String): Int? {
        val out = run("dumpsys SurfaceFlinger --latency '" + layerName.replace("'", "") + "'")
        if (out.size < 2) return null
        val ts = ArrayList<Long>(128)
        for (i in 1 until out.size) {
            val p = out[i].trim().split(Regex("\\s+"))
            if (p.size != 3) continue
            val t = p[1].toLongOrNull() ?: continue
            if (t > 0 && t < Long.MAX_VALUE / 2) ts.add(t)
        }
        if (ts.size < 2) return 0
        val last = ts.max()
        if (System.nanoTime() - last > 1_500_000_000L) return 0 // اللعبة واقفة
        val win = ts.filter { it > last - 1_000_000_000L }
        if (win.size < 2) return win.size
        val first = win.min()
        return ((win.size - 1) * 1e9 / (last - first)).roundToInt()
    }

    // ---------- Persistent shell ----------

    private fun ensureShell(): Boolean {
        if (sh != null) return true
        return try {
            val root = getSharedPreferences("p", MODE_PRIVATE).getBoolean("root", false)
            val p = Runtime.getRuntime().exec(if (root) arrayOf("su") else arrayOf("sh"))
            sh = p; shIn = p.outputStream; shOut = p.inputStream.bufferedReader()
            true
        } catch (e: Exception) { false }
    }

    private fun run(cmd: String): List<String> {
        val w = shIn ?: throw IOException("no shell")
        w.write("$cmd 2>&1; echo __END__\n".toByteArray()); w.flush()
        val out = ArrayList<String>()
        val r = shOut ?: throw IOException("no shell")
        while (true) {
            val line = r.readLine() ?: throw IOException("closed")
            if (line == "__END__") break
            out.add(line)
        }
        return out
    }

    private fun closeShell() {
        try { sh?.destroy() } catch (_: Exception) {}
        sh = null; shIn = null; shOut = null
    }

    override fun onDestroy() {
        stopSampling()
        closeShell()
        worker.quitSafely()
        try { unregisterReceiver(screenReceiver) } catch (_: Exception) {}
        tv?.let { try { wm.removeView(it) } catch (_: Exception) {} }
        tv = null
        super.onDestroy()
    }

    companion object { const val ACTION_UPDATE = "UPDATE" }
}
