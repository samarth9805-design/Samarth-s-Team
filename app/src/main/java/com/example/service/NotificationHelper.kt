package com.example.service

import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import androidx.core.net.toUri

object NotificationHelper {

    fun canUseFullScreenIntent(context: Context): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            return true
        }
        val nm = context.getSystemService(NotificationManager::class.java) ?: return false
        return nm.canUseFullScreenIntent()
    }

    fun openFullScreenIntentSettings(context: Context) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            val intent = Intent(Settings.ACTION_MANAGE_APP_USE_FULL_SCREEN_INTENT).apply {
                data = "package:${context.packageName}".toUri()
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            try {
                context.startActivity(intent)
            } catch (_: Exception) {
                openAppDetailsSettings(context)
            }
        } else {
            openAppNotificationSettings(context)
        }
    }

    fun openAppNotificationSettings(context: Context) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val intent = Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).apply {
                putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            try {
                context.startActivity(intent)
                return
            } catch (_: Exception) {
                // Fall through to app details settings
            }
        }
        openAppDetailsSettings(context)
    }

    fun isIgnoringBatteryOptimizations(context: Context): Boolean {
        val pm = context.getSystemService(PowerManager::class.java) ?: return false
        return pm.isIgnoringBatteryOptimizations(context.packageName)
    }

    fun openBatteryOptimizationSettings(context: Context) {
        if (!isIgnoringBatteryOptimizations(context)) {
            val directIntent = Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS).apply {
                data = "package:${context.packageName}".toUri()
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            if (runCatching { context.startActivity(directIntent) }.isSuccess) {
                return
            }
        }
        val listIntent = Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        try {
            context.startActivity(listIntent)
        } catch (_: Exception) {
            openAppDetailsSettings(context)
        }
    }

    fun openAppDetailsSettings(context: Context) {
        val intent = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
            data = "package:${context.packageName}".toUri()
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(intent)
    }

    fun postResumeListeningNotification(context: Context) {
        val appContext = context.applicationContext
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            androidx.core.content.ContextCompat.checkSelfPermission(
                appContext,
                android.Manifest.permission.POST_NOTIFICATIONS,
            ) != android.content.pm.PackageManager.PERMISSION_GRANTED
        ) {
            return
        }
        val nm = appContext.getSystemService(NotificationManager::class.java) ?: return
        val channelId = "reachcall_system_notices"
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = android.app.NotificationChannel(
                channelId,
                "ReachCall Service Notices",
                NotificationManager.IMPORTANCE_DEFAULT,
            ).apply {
                description = "Prompts to resume ReachCall alerts after a device reboot."
            }
            nm.createNotificationChannel(channel)
        }
        val openIntent = Intent(appContext, com.example.MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP
        }
        val pendingIntent = android.app.PendingIntent.getActivity(
            appContext,
            7201,
            openIntent,
            android.app.PendingIntent.FLAG_UPDATE_CURRENT or android.app.PendingIntent.FLAG_IMMUTABLE,
        )
        val notification = androidx.core.app.NotificationCompat.Builder(appContext, channelId)
            .setSmallIcon(com.example.R.drawable.ic_stat_reachcall)
            .setContentTitle(appContext.getString(com.example.R.string.parent_resume_listening_title))
            .setContentText(appContext.getString(com.example.R.string.parent_resume_listening_text))
            .setAutoCancel(true)
            .setContentIntent(pendingIntent)
            .build()
        nm.notify(7201, notification)
    }

    fun postStartJourneyNotification(context: Context) {
        val appContext = context.applicationContext
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            androidx.core.content.ContextCompat.checkSelfPermission(
                appContext,
                android.Manifest.permission.POST_NOTIFICATIONS,
            ) != android.content.pm.PackageManager.PERMISSION_GRANTED
        ) {
            return
        }
        val nm = appContext.getSystemService(NotificationManager::class.java) ?: return
        val channelId = "reachcall_system_notices_high"
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = android.app.NotificationChannel(
                channelId,
                "ReachCall Schedule Reminders",
                NotificationManager.IMPORTANCE_HIGH,
            ).apply {
                description = "Alerts you when Android requires a tap to begin scheduled journey tracking."
            }
            nm.createNotificationChannel(channel)
        }
        val openIntent = Intent(appContext, com.example.MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP
        }
        val pendingIntent = android.app.PendingIntent.getActivity(
            appContext,
            7202,
            openIntent,
            android.app.PendingIntent.FLAG_UPDATE_CURRENT or android.app.PendingIntent.FLAG_IMMUTABLE,
        )
        val notification = androidx.core.app.NotificationCompat.Builder(appContext, channelId)
            .setSmallIcon(com.example.R.drawable.ic_stat_reachcall)
            .setContentTitle(appContext.getString(com.example.R.string.child_start_tracking_notice_title))
            .setContentText(appContext.getString(com.example.R.string.child_start_tracking_notice_text))
            .setPriority(androidx.core.app.NotificationCompat.PRIORITY_HIGH)
            .setAutoCancel(true)
            .setContentIntent(pendingIntent)
            .build()
        nm.notify(7202, notification)
    }

    fun postChildParentCallStatusNotification(
        context: Context,
        eventId: String,
        stopName: String,
        status: com.example.data.model.CallStatus,
    ) {
        if (status == com.example.data.model.CallStatus.PENDING) return
        val appContext = context.applicationContext
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            androidx.core.content.ContextCompat.checkSelfPermission(
                appContext,
                android.Manifest.permission.POST_NOTIFICATIONS,
            ) != android.content.pm.PackageManager.PERMISSION_GRANTED
        ) {
            return
        }
        val nm = appContext.getSystemService(NotificationManager::class.java) ?: return
        val channelId = "reachcall_child_call_ack"
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && nm.getNotificationChannel(channelId) == null) {
            val channel = android.app.NotificationChannel(
                channelId,
                appContext.getString(com.example.R.string.child_ack_channel_name),
                NotificationManager.IMPORTANCE_HIGH,
            ).apply {
                description = "Notifies the child when their parent answers, declines, or misses a stop call."
                enableVibration(true)
            }
            nm.createNotificationChannel(channel)
        }
        val safeStop = stopName.ifBlank { "your stop" }
        val (title, body) = when (status) {
            com.example.data.model.CallStatus.ANSWERED ->
                appContext.getString(com.example.R.string.child_ack_answered_title) to
                    appContext.getString(com.example.R.string.child_ack_answered_body, safeStop)
            com.example.data.model.CallStatus.DECLINED ->
                appContext.getString(com.example.R.string.child_ack_declined_title) to
                    appContext.getString(com.example.R.string.child_ack_declined_body, safeStop)
            com.example.data.model.CallStatus.MISSED ->
                appContext.getString(com.example.R.string.child_ack_missed_title) to
                    appContext.getString(com.example.R.string.child_ack_missed_body, safeStop)
            else ->
                appContext.getString(com.example.R.string.child_ack_handled_title) to
                    appContext.getString(com.example.R.string.child_ack_handled_body, safeStop)
        }
        val openIntent = Intent(appContext, com.example.MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP
        }
        val notifId = 7300 + (eventId.hashCode() and 0x3FF)
        val pendingIntent = android.app.PendingIntent.getActivity(
            appContext,
            notifId,
            openIntent,
            android.app.PendingIntent.FLAG_UPDATE_CURRENT or android.app.PendingIntent.FLAG_IMMUTABLE,
        )
        val notification = androidx.core.app.NotificationCompat.Builder(appContext, channelId)
            .setSmallIcon(com.example.R.drawable.ic_stat_reachcall)
            .setContentTitle(title)
            .setContentText(body)
            .setPriority(androidx.core.app.NotificationCompat.PRIORITY_HIGH)
            .setAutoCancel(true)
            .setContentIntent(pendingIntent)
            .build()
        nm.notify(notifId, notification)
    }

    fun oemBackgroundGuidance(): String {
        val brand = "${Build.MANUFACTURER} ${Build.BRAND}".lowercase()
        return when {
            brand.contains("realme") || brand.contains("oppo") || brand.contains("oneplus") ->
                "On Realme/ColorOS/OnePlus: open Battery usage and enable Allow foreground activity, Allow background activity, and Allow auto-launch."
            brand.contains("xiaomi") || brand.contains("redmi") || brand.contains("poco") ->
                "On Xiaomi/Redmi/Poco: turn ON Autostart and set Battery saver to No restrictions."
            brand.contains("vivo") || brand.contains("iqoo") ->
                "On Vivo/iQOO: enable Autostart and High background power consumption."
            brand.contains("samsung") ->
                "On Samsung: set Battery to Unrestricted and make sure ReachCall is not in Sleeping apps."
            brand.contains("motorola") || brand.contains("moto") ->
                "On Motorola: open App battery usage, turn ON Allow background usage, and choose Unrestricted."
            else ->
                "Open App info → Battery usage and set background usage to Unrestricted (and enable Auto-launch if shown)."
        }
    }

    fun openOemAutoStartSettings(context: Context) {
        val candidates = listOf(
            android.content.ComponentName("com.coloros.safecenter", "com.coloros.safecenter.permission.startup.StartupAppListActivity"),
            android.content.ComponentName("com.coloros.safecenter", "com.coloros.safecenter.startupapp.StartupAppListActivity"),
            android.content.ComponentName("com.oppo.safe", "com.oppo.safe.permission.startup.StartupAppListActivity"),
            android.content.ComponentName("com.oplus.battery", "com.oplus.powermanager.fuelgaue.PowerUsageModelActivity"),
            android.content.ComponentName("com.miui.securitycenter", "com.miui.permcenter.autostart.AutoStartManagementActivity"),
            android.content.ComponentName("com.iqoo.secure", "com.iqoo.secure.ui.phoneoptimize.AddWhiteListActivity"),
            android.content.ComponentName("com.vivo.permissionmanager", "com.vivo.permissionmanager.activity.BgStartUpManagerActivity"),
            android.content.ComponentName("com.samsung.android.lool", "com.samsung.android.sm.battery.ui.BatteryActivity"),
        )
        val pm = context.packageManager
        for (component in candidates) {
            val intent = Intent().apply {
                this.component = component
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            if (pm.resolveActivity(intent, 0) != null) {
                val launched = runCatching { context.startActivity(intent) }.isSuccess
                if (launched) return
            }
        }
        openAppDetailsSettings(context)
    }
}
