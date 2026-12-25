package com.samsaeed.catbot

import android.Manifest
import android.content.ComponentName
import android.content.Intent
import android.content.pm.PackageManager
import android.media.projection.MediaProjectionConfig
import android.media.projection.MediaProjectionManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import com.samsaeed.catbot.bot.BotAccessibilityService
import com.samsaeed.catbot.bot.BotController
import com.samsaeed.catbot.bot.MediaProjectionService
import com.samsaeed.catbot.bot.core.AnchorKind
import io.flutter.embedding.android.FlutterActivity
import io.flutter.embedding.engine.FlutterEngine
import io.flutter.plugin.common.EventChannel
import io.flutter.plugin.common.MethodCall
import io.flutter.plugin.common.MethodChannel

class MainActivity : FlutterActivity() {
    private companion object {
        const val REQUEST_CAPTURE = 41
        const val REQUEST_NOTIFICATIONS = 42
    }

    override fun configureFlutterEngine(flutterEngine: FlutterEngine) {
        super.configureFlutterEngine(flutterEngine)
        BotController.init(this)
        val messenger = flutterEngine.dartExecutor.binaryMessenger
        MethodChannel(messenger, "catbot/control").setMethodCallHandler { call, result ->
            try {
                handle(call, result)
            } catch (e: IllegalArgumentException) {
                result.error("invalid", e.message, null)
            }
        }
        EventChannel(messenger, "catbot/events").setStreamHandler(object : EventChannel.StreamHandler {
            override fun onListen(arguments: Any?, events: EventChannel.EventSink) {
                BotController.listener = { events.success(it) }
                BotController.publish()
            }

            override fun onCancel(arguments: Any?) {
                BotController.listener = null
            }
        })
    }

    private fun handle(call: MethodCall, result: MethodChannel.Result) {
        fun outcome(error: String?) =
            if (error == null) result.success(null) else result.error("not_ready", error, null)
        when (call.method) {
            "status" -> result.success(BotController.status())
            "permissions" -> result.success(permissions())
            "openSettings" -> { openSettings(call.arguments as String); result.success(null) }
            "requestCapture" -> {
                val manager = getSystemService(MediaProjectionManager::class.java)
                @Suppress("DEPRECATION")
                val consent = if (Build.VERSION.SDK_INT >= 34) {
                    // Single-app capture would not share the screen's coordinate space.
                    manager.createScreenCaptureIntent(MediaProjectionConfig.createConfigForDefaultDisplay())
                } else {
                    manager.createScreenCaptureIntent()
                }
                startActivityForResult(consent, REQUEST_CAPTURE)
                result.success(null)
            }
            "start" -> outcome(BotController.start())
            "pause" -> { BotController.togglePause(); result.success(null) }
            "stop" -> {
                BotController.stop("app button")
                result.success(null)
            }
            "calibrate" -> outcome(BotController.calibrate())
            "getConfig" -> result.success(BotController.config.toMap(includeAnchorImages = false))
            "setConfig" -> { BotController.update(call.arguments as Map<*, *>); result.success(null) }
            "clearAnchors" -> {
                BotController.clearAnchors((call.arguments as String?)?.let { AnchorKind.valueOf(it) })
                result.success(null)
            }
            "learned" -> result.success(BotController.registry.all().map {
                mapOf(
                    "id" to it.id, "observations" to it.observations, "merges" to it.validMerges,
                    "unmergeable" to it.unmergeable, "thumb" to it.features.thumb.toList(),
                    "color" to ((it.features.r shl 16) or (it.features.g shl 8) or it.features.b),
                )
            })
            "unblock" -> {
                BotController.registry.unblock(call.arguments as Int)
                BotController.registry.save()
                result.success(null)
            }
            "resetLearned" -> { BotController.resetLearned(); result.success(null) }
            "logs" -> result.success(BotController.log.tail())
            "clearLogs" -> { BotController.log.clear(); result.success(null) }
            else -> result.notImplemented()
        }
    }

    private fun permissions(): Map<String, Boolean> {
        val enabled = Settings.Secure.getString(contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES)
        val service = ComponentName(this, BotAccessibilityService::class.java)
        return mapOf(
            "accessibility" to (BotAccessibilityService.instance != null ||
                enabled.orEmpty().split(':').any { ComponentName.unflattenFromString(it) == service }),
            "capture" to (MediaProjectionService.instance != null),
            "overlay" to Settings.canDrawOverlays(this),
            "notifications" to (Build.VERSION.SDK_INT < 33 ||
                checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED),
        )
    }

    private fun openSettings(which: String) {
        when (which) {
            "accessibility" -> startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
            "overlay" -> startActivity(
                Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName")),
            )
            "notifications" ->
                if (Build.VERSION.SDK_INT >= 33 &&
                    shouldShowRequestPermissionRationale(Manifest.permission.POST_NOTIFICATIONS).not() &&
                    !getSharedPreferences("ui", MODE_PRIVATE).getBoolean("asked", false)
                ) {
                    getSharedPreferences("ui", MODE_PRIVATE).edit().putBoolean("asked", true).apply()
                    requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), REQUEST_NOTIFICATIONS)
                } else {
                    startActivity(
                        Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                            .putExtra(Settings.EXTRA_APP_PACKAGE, packageName),
                    )
                }
        }
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode != REQUEST_CAPTURE || resultCode != RESULT_OK || data == null) return
        startForegroundService(
            Intent(this, MediaProjectionService::class.java)
                .putExtra(MediaProjectionService.EXTRA_CODE, resultCode)
                .putExtra(MediaProjectionService.EXTRA_DATA, data),
        )
    }
}
