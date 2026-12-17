package com.boostx.app

import android.Manifest
import android.app.Activity
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast

class MainActivity : Activity() {

    private val bg = Color.parseColor("#0B0B0C")
    private val cardBg = Color.parseColor("#1C1C1E")
    private val green = Color.parseColor("#00C853")
    private val gray = Color.parseColor("#8E8E93")

    private lateinit var prefs: SharedPreferences
    private lateinit var turboStatus: TextView
    private lateinit var turboResult: TextView
    private lateinit var turboBtn: Button
    private lateinit var monitorStatus: TextView
    private lateinit var monitorBtn: Button

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.statusBarColor = bg
        window.navigationBarColor = bg
        prefs = getSharedPreferences("boostx", Context.MODE_PRIVATE)
        buildUi()
        if (Build.VERSION.SDK_INT >= 33 &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 1)
        }
    }

    override fun onResume() {
        super.onResume()
        refresh()
    }

    // ---------- UI ----------

    private fun text(s: String, size: Float, color: Int, bold: Boolean = false): TextView =
        TextView(this).apply {
            text = s
            textSize = size
            setTextColor(color)
            if (bold) typeface = Typeface.DEFAULT_BOLD
        }

    private fun card(): LinearLayout = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(18), dp(18), dp(18), dp(18))
        background = GradientDrawable().apply {
            setColor(cardBg)
            cornerRadius = dp(18).toFloat()
        }
        layoutParams = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply { bottomMargin = dp(14) }
    }

    private fun button(label: String): Button = Button(this).apply {
        text = label
        isAllCaps = false
        textSize = 16f
        typeface = Typeface.DEFAULT_BOLD
        setTextColor(Color.WHITE)
        stateListAnimator = null
        layoutParams = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            dp(56)
        ).apply { topMargin = dp(14) }
    }

    private fun styleButton(b: Button, color: Int) {
        b.background = GradientDrawable().apply {
            setColor(color)
            cornerRadius = dp(14).toFloat()
        }
    }

    private fun buildUi() {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(28), dp(20), dp(24))
        }

        root.addView(text("BOOST X", 30f, Color.WHITE, true))
        root.addView(text("GAME PERFORMANCE CONTROL", 12f, gray).apply {
            setPadding(0, dp(2), 0, dp(22))
        })

        // Игровой режим
        val c1 = card()
        c1.addView(text("GAME MODE", 20f, green, true))
        turboStatus = text("", 14f, gray).apply { setPadding(0, dp(4), 0, 0) }
        c1.addView(turboStatus)
        turboBtn = button("ВКЛЮЧИТЬ ТУРБО")
        turboBtn.setOnClickListener { onTurboClick() }
        c1.addView(turboBtn)
        turboResult = text("", 13f, gray).apply { setPadding(0, dp(10), 0, 0) }
        c1.addView(turboResult)
        root.addView(c1)

        // Мониторинг
        val c2 = card()
        c2.addView(text("МОНИТОРИНГ", 20f, green, true))
        monitorStatus = text("", 14f, gray).apply { setPadding(0, dp(4), 0, 0) }
        c2.addView(monitorStatus)
        monitorBtn = button("ВКЛЮЧИТЬ МОНИТОРИНГ")
        monitorBtn.setOnClickListener { onMonitorClick() }
        c2.addView(monitorBtn)
        root.addView(c2)

        root.addView(
            text(
                "Турбо: чистит фоновые приложения, включает «Не беспокоить» (звонки проходят). " +
                        "Мониторинг: показывается поверх игры только в горизонтальном положении.",
                12f, gray
            )
        )

        setContentView(ScrollView(this).apply {
            setBackgroundColor(bg)
            addView(root)
        })
    }

    private fun refresh() {
        val turbo = prefs.getBoolean("turbo", false)
        turboStatus.text = if (turbo) "Игровой режим включён" else "Игровой режим выключен"
        turboBtn.text = if (turbo) "ВЫКЛЮЧИТЬ ТУРБО" else "ВКЛЮЧИТЬ ТУРБО"
        styleButton(turboBtn, if (turbo) Color.parseColor("#B71C1C") else Color.parseColor("#00A844"))

        val mon = OverlayService.running
        monitorStatus.text = if (mon) "Монитор включён" else "Монитор выключен"
        monitorBtn.text = if (mon) "ВЫКЛЮЧИТЬ МОНИТОРИНГ" else "ВКЛЮЧИТЬ МОНИТОРИНГ"
        styleButton(monitorBtn, if (mon) Color.parseColor("#B71C1C") else Color.parseColor("#2C2C2E"))
    }

    // ---------- Турбо ----------

    private fun onTurboClick() {
        val nm = getSystemService(NotificationManager::class.java)
        if (!nm.isNotificationPolicyAccessGranted) {
            Toast.makeText(
                this,
                "Разреши BOOST X доступ к «Не беспокоить», потом вернись и нажми ещё раз",
                Toast.LENGTH_LONG
            ).show()
            startActivity(Intent(Settings.ACTION_NOTIFICATION_POLICY_ACCESS_SETTINGS))
            return
        }
        if (prefs.getBoolean("turbo", false)) turboOff(nm) else turboOn(nm)
    }

    private fun turboOn(nm: NotificationManager) {
        val p = nm.notificationPolicy
        prefs.edit()
            .putInt("f", nm.currentInterruptionFilter)
            .putInt("c", p.priorityCategories)
            .putInt("cs", p.priorityCallSenders)
            .putInt("ms", p.priorityMessageSenders)
            .putInt("sv", p.suppressedVisualEffects)
            .putBoolean("turbo", true)
            .apply()

        // Разрешены только звонки (от любых номеров) и повторные звонки. 0 = PRIORITY_SENDERS_ANY.
        nm.notificationPolicy = NotificationManager.Policy(
            NotificationManager.Policy.PRIORITY_CATEGORY_CALLS or
                    NotificationManager.Policy.PRIORITY_CATEGORY_REPEAT_CALLERS,
            0,
            0
        )
        nm.setInterruptionFilter(NotificationManager.INTERRUPTION_FILTER_PRIORITY)

        turboBtn.isEnabled = false
        turboStatus.text = "Оптимизация..."
        turboResult.text = ""
        Thread {
            val freed = try {
                Booster.boost(applicationContext)
            } catch (e: Exception) {
                0L
            }
            runOnUiThread {
                turboBtn.isEnabled = true
                refresh()
                turboResult.text = "Освобождено ≈ $freed МБ ОЗУ. Уведомления отключены, звонки проходят."
            }
        }.start()
    }

    private fun turboOff(nm: NotificationManager) {
        try {
            nm.notificationPolicy = NotificationManager.Policy(
                prefs.getInt("c", 0),
                prefs.getInt("cs", 0),
                prefs.getInt("ms", 0),
                prefs.getInt("sv", 0)
            )
            nm.setInterruptionFilter(
                prefs.getInt("f", NotificationManager.INTERRUPTION_FILTER_ALL)
            )
        } catch (e: Exception) {
            nm.setInterruptionFilter(NotificationManager.INTERRUPTION_FILTER_ALL)
        }
        prefs.edit().putBoolean("turbo", false).apply()
        turboResult.text = "Прежние настройки уведомлений возвращены."
        refresh()
    }

    // ---------- Мониторинг ----------

    private fun onMonitorClick() {
        if (OverlayService.running) {
            stopService(Intent(this, OverlayService::class.java))
            OverlayService.running = false
            refresh()
            return
        }
        if (!Settings.canDrawOverlays(this)) {
            Toast.makeText(
                this,
                "Разреши «Поверх других приложений», потом вернись и нажми ещё раз",
                Toast.LENGTH_LONG
            ).show()
            startActivity(
                Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName"))
            )
            return
        }
        startForegroundService(Intent(this, OverlayService::class.java))
        OverlayService.running = true
        refresh()
        Toast.makeText(this, "Монитор появится в горизонтальном режиме", Toast.LENGTH_SHORT).show()
    }
}
