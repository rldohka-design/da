package com.boostx.app

import android.app.ActivityManager
import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.provider.Settings
import android.provider.Telephony
import android.telecom.TelecomManager

object Booster {

    private fun availMem(am: ActivityManager): Long {
        val mi = ActivityManager.MemoryInfo()
        am.getMemoryInfo(mi)
        return mi.availMem
    }

    /** Пакеты, которые трогать нельзя: сам BOOST X, лаунчер, звонилка, SMS, клавиатура. */
    private fun protectedPackages(ctx: Context): Set<String> {
        val s = mutableSetOf(ctx.packageName)
        try {
            val home = ctx.packageManager.resolveActivity(
                Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME),
                PackageManager.MATCH_DEFAULT_ONLY
            )
            home?.activityInfo?.packageName?.let { s.add(it) }
        } catch (e: Exception) { }
        try {
            ctx.getSystemService(TelecomManager::class.java)?.defaultDialerPackage?.let { s.add(it) }
        } catch (e: Exception) { }
        try {
            Telephony.Sms.getDefaultSmsPackage(ctx)?.let { s.add(it) }
        } catch (e: Exception) { }
        try {
            Settings.Secure.getString(ctx.contentResolver, Settings.Secure.DEFAULT_INPUT_METHOD)
                ?.substringBefore('/')?.let { s.add(it) }
        } catch (e: Exception) { }
        return s
    }

    /**
     * Завершает фоновые процессы пользовательских приложений.
     * Возвращает, сколько МБ оперативки освободилось (приблизительно).
     * Вызывать НЕ из главного потока.
     */
    fun boost(ctx: Context): Long {
        val am = ctx.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
        val before = availMem(am)
        val skip = protectedPackages(ctx)
        val apps = ctx.packageManager.getInstalledApplications(0)
        for (a in apps) {
            if (a.packageName in skip) continue
            if ((a.flags and ApplicationInfo.FLAG_SYSTEM) != 0) continue
            try {
                am.killBackgroundProcesses(a.packageName)
            } catch (e: Exception) { }
        }
        Thread.sleep(900)
        val after = availMem(am)
        val freed = (after - before) / (1024L * 1024L)
        return if (freed < 0) 0 else freed
    }
}
