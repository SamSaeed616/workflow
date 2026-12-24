package com.example.wordbot

import android.app.Activity
import android.content.Intent
import android.provider.Settings
import io.flutter.embedding.android.FlutterActivity
import io.flutter.embedding.engine.FlutterEngine
import io.flutter.plugin.common.MethodChannel
import org.json.JSONObject
import java.io.File

class MainActivity : FlutterActivity() {
    private var pending: MethodChannel.Result? = null
    private val prefs by lazy { getSharedPreferences("bot", MODE_PRIVATE) }
    private fun levelsFile() = File(filesDir, "levels.json")

    override fun configureFlutterEngine(flutterEngine: FlutterEngine) {
        super.configureFlutterEngine(flutterEngine)
        MethodChannel(flutterEngine.dartExecutor.binaryMessenger, "wordbot")
            .setMethodCallHandler { call, result ->
                when (call.method) {
                    "status" -> result.success(mapOf(
                        "service" to (BotService.instance != null),
                        "file" to levelsFile().exists(),
                        "level" to prefs.getInt("level", 1)))
                    "settings" -> {
                        startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
                        result.success(null)
                    }
                    "pick" -> if (pending != null) {
                        result.success(null)
                    } else {
                        pending = result
                        startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT)
                            .addCategory(Intent.CATEGORY_OPENABLE).setType("*/*"), 1)
                    }
                    "start" -> {
                        prefs.edit().putInt("level", call.arguments as Int).apply()
                        val service = BotService.instance
                        if (service == null) {
                            result.success("فعّل الخدمة أولًا")
                        } else {
                            service.showPanel()
                            moveTaskToBack(true)
                            result.success(null)
                        }
                    }
                    "reset" -> {
                        val level = prefs.getInt("level", 1)
                        prefs.edit().clear().putInt("level", level).apply()
                        result.success("تم المسح")
                    }
                    else -> result.notImplemented()
                }
            }
    }

    override fun onResume() {
        super.onResume()
        if (levelsFile().exists()) BotService.instance?.showPanel()
    }

    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode != 1) return
        val result = pending ?: return
        pending = null
        val uri = data?.data
        if (resultCode != Activity.RESULT_OK || uri == null) {
            result.success(null)
            return
        }
        try {
            val text = contentResolver.openInputStream(uri)!!
                .bufferedReader().use { it.readText() }
            val count = JSONObject(text).getJSONArray("levels").length()
            levelsFile().writeText(text)
            result.success("تم تحميل $count مستوى")
        } catch (e: Exception) {
            result.error("json", "ملف غير صالح: ${e.message}", null)
        }
    }
}