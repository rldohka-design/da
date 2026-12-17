package com.boostx.app

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ServiceInfo
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.Icon
import android.hardware.display.DisplayManager
import android.os.BatteryManager
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.view.Display
import android.view.Gravity
import android.view.Surface
import android.view.View
import android.view.WindowManager
import android.widget.TextView
import java.io.File
import java.util.Locale

/**
 * Компактный оверлей в левом верхнем углу: две строки мелким оранжевым текстом.
 * Показывается только в горизонтальном положении.
 * Значения, которые Android не отдаёт без root, показываются как N/A (ничего не выдумываем).
 */
class OverlayService : Service() {

    companion object {
        @Volatile
        var running = false
        const val ACTION_STOP = "com.boostx.app.STOP"
        private const val CHANNEL = "boostx_monitor"
    }

    private var wm: WindowManager? = null
    private var tv: TextView? = null
    private val handler = Handler(Looper.getMainLooper())
    private var lastIdle = 0L
    private var lastTotal = 0L

    private val tick = object : Runnable {
        override fun run() {
            update()
            handler.postDelayed(this, 1000)
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            stopSelf()
            return START_NOT_STICKY
        }
        startFg()
        if (tv == null) createOverlay()
        running = tv != null
        if (tv == null) {
            stopSelf()
            return START_NOT_STICKY
        }
        handler.removeCallbacks(tick)
        handler.post(tick)
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        handler.removeCallbacks(tick)
        try {
            tv?.let { wm?.removeView(it) }
        } catch (e: Exception) { }
        tv = null
        running = false
        super.onDestroy()
    }

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()

    private fun startFg() {
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL, "Мониторинг", NotificationManager.IMPORTANCE_LOW)
        )
        val stop = PendingIntent.getService(
            this, 0,
            Intent(this, OverlayService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val n = Notification.Builder(this, CHANNEL)
            .setSmallIcon(android.R.drawable.ic_menu_info_details)
            .setContentTitle("BOOST X")
            .setContentText("Мониторинг активен")
            .setOngoing(true)
            .addAction(
                Notification.Action.Builder(
                    Icon.createWithResource(this, android.R.drawable.ic_menu_close_clear_cancel),
                    "Стоп",
                    stop
                ).build()
            )
            .build()
        if (Build.VERSION.SDK_INT >= 34) {
            startForeground(1, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        } else {
            startForeground(1, n)
        }
    }

    private fun createOverlay() {
        try {
            val manager = getSystemService(Context.WINDOW_SERVICE) as WindowManager
            val t = TextView(this).apply {
                setTextColor(Color.parseColor("#FF8C1A"))
                textSize = 11f
                typeface = Typeface.MONOSPACE
                setPadding(dp(8), dp(4), dp(8), dp(4))
                background = GradientDrawable().apply {
                    setColor(Color.parseColor("#99000000"))
                    cornerRadius = dp(6).toFloat()
                }
                text = "CPU ... | GPU ...\nFPS ... | TEMP ..."
                visibility = View.GONE
            }
            val lp = WindowManager.LayoutParams(
                WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                        WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                        WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL,
                PixelFormat.TRANSLUCENT
            )
            lp.gravity = Gravity.TOP or Gravity.START
            lp.x = dp(12)
            lp.y = dp(6)
            manager.addView(t, lp)
            wm = manager
            tv = t
        } catch (e: Exception) {
            tv = null
        }
    }

    private fun isLandscape(): Boolean {
        val dm = getSystemService(Context.DISPLAY_SERVICE) as DisplayManager
        val r = dm.getDisplay(Display.DEFAULT_DISPLAY)?.rotation ?: Surface.ROTATION_0
        return r == Surface.ROTATION_90 || r == Surface.ROTATION_270
    }

    private fun update() {
        val t = tv ?: return
        if (!isLandscape()) {
            if (t.visibility != View.GONE) t.visibility = View.GONE
            return
        }
        if (t.visibility != View.VISIBLE) t.visibility = View.VISIBLE
        t.text = "CPU ${cpuText()} | GPU ${gpuText()}\nFPS N/A | ${tempText()}"
    }

    // ---------- чтение системных данных ----------

    private fun read(path: String): String? = try {
        File(path).readText().trim()
    } catch (e: Exception) {
        null
    }

    private fun firstInt(s: String?): Int? {
        if (s == null) return null
        return Regex("\\d+").find(s)?.value?.toIntOrNull()
    }

    /** Реальная загрузка из /proc/stat (на Android 8+ обычно закрыта для приложений). */
    private fun cpuFromStat(): Int? {
        val line = read("/proc/stat")?.lineSequence()?.firstOrNull { it.startsWith("cpu ") } ?: return null
        val p = line.trim().split(Regex("\\s+")).drop(1).mapNotNull { it.toLongOrNull() }
        if (p.size < 4) return null
        val idle = p[3] + (p.getOrNull(4) ?: 0L)
        val total = p.sum()
        var res: Int? = null
        if (lastTotal > 0 && total > lastTotal) {
            res = ((1.0 - (idle - lastIdle).toDouble() / (total - lastTotal)) * 100).toInt()
        }
        lastIdle = idle
        lastTotal = total
        return res
    }

    /** Запасной вариант: средняя частота ядер относительно максимальной (приблизительная нагрузка). */
    private fun cpuFromFreq(): Int? {
        var sum = 0.0
        var cnt = 0
        for (i in 0 until Runtime.getRuntime().availableProcessors()) {
            val base = "/sys/devices/system/cpu/cpu$i/cpufreq"
            val cur = read("$base/scaling_cur_freq")?.toLongOrNull() ?: continue
            val max = read("$base/cpuinfo_max_freq")?.toLongOrNull() ?: continue
            if (max <= 0) continue
            sum += cur.toDouble() / max
            cnt++
        }
        if (cnt == 0) return null
        return ((sum / cnt) * 100).toInt()
    }

    private fun cpuText(): String {
        cpuFromStat()?.let { return "$it%" }
        cpuFromFreq()?.let { return "~$it%" }
        return "N/A"
    }

    private val gpuPaths = listOf(
        "/sys/kernel/ged/hal/gpu_utilization",
        "/sys/class/kgsl/kgsl-3d0/gpu_busy_percentage",
        "/sys/class/kgsl/kgsl-3d0/devfreq/gpu_load",
        "/sys/kernel/gpu/gpu_busy"
    )

    private fun gpuLoad(): Int? {
        for (p in gpuPaths) {
            val v = firstInt(read(p))
            if (v != null && v in 0..100) return v
        }
        val dirs = File("/sys/class/devfreq").listFiles() ?: return null
        for (d in dirs) {
            val n = d.name.lowercase(Locale.ROOT)
            if (n.contains("mali") || n.contains("gpu")) {
                val v = firstInt(read("${d.path}/load"))
                if (v != null && v in 0..100) return v
            }
        }
        return null
    }

    private fun gpuText(): String = gpuLoad()?.let { "$it%" } ?: "N/A"

    private fun cpuTemp(): Int? {
        for (i in 0..40) {
            val dir = "/sys/class/thermal/thermal_zone$i"
            val type = read("$dir/type")?.lowercase(Locale.ROOT) ?: continue
            if (!(type.contains("cpu") || type.contains("soc"))) continue
            val raw = read("$dir/temp")?.toIntOrNull() ?: continue
            val c = if (raw > 1000) raw / 1000 else if (raw > 150) raw / 10 else raw
            if (c in 10..120) return c
        }
        return null
    }

    private fun batteryTemp(): Int? {
        val i = registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED)) ?: return null
        val t = i.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, Int.MIN_VALUE)
        return if (t == Int.MIN_VALUE) null else t / 10
    }

    private fun tempText(): String {
        cpuTemp()?.let { return "TEMP $it°C" }
        batteryTemp()?.let { return "BAT $it°C" }
        return "TEMP N/A"
    }
}
