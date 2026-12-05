package dev.alloter.app

import android.content.Intent
import android.net.Uri
import android.provider.Settings
import io.flutter.embedding.android.FlutterActivity
import io.flutter.embedding.engine.FlutterEngine
import io.flutter.plugin.common.MethodCall
import io.flutter.plugin.common.MethodChannel
import io.flutter.plugin.common.StandardMethodCodec

class MainActivity : FlutterActivity() {
    override fun configureFlutterEngine(engine: FlutterEngine) {
        super.configureFlutterEngine(engine)
        val files = AllocationFiles(this)
        val messenger = engine.dartExecutor.binaryMessenger
        MethodChannel(
            messenger, "alloter/android", StandardMethodCodec.INSTANCE,
            messenger.makeBackgroundTaskQueue()
        ).setMethodCallHandler { call, result ->
            when (call.method) {
                "canOverlay", "openOverlaySettings", "startOverlay" ->
                    runOnUiThread { handle(call, result, files) }
                else -> handle(call, result, files)
            }
        }
    }

    private fun handle(call: MethodCall, result: MethodChannel.Result, files: AllocationFiles) {
        try {
            when (call.method) {
                "load" -> result.success(
                    mapOf("draft" to files.read(DRAFT_FILE), "plan" to files.read(PLAN_FILE))
                )
                "saveDraft" -> {
                    files.write(DRAFT_FILE, call.arguments as String)
                    result.success(null)
                }
                "savePlan" -> {
                    files.write(PLAN_FILE, call.arguments as String)
                    runOnUiThread { OverlayService.onPlanSaved?.invoke() }
                    result.success(null)
                }
                "canOverlay" -> result.success(Settings.canDrawOverlays(this))
                "openOverlaySettings" -> {
                    startActivity(
                        Intent(
                            Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                            Uri.parse("package:$packageName")
                        )
                    )
                    result.success(null)
                }
                "startOverlay" -> {
                    if (!Settings.canDrawOverlays(this)) {
                        result.error("permission", "请先允许显示在其他应用上层", null)
                    } else if (!files.hasPlan()) {
                        result.error("plan", "请先保存分配方案", null)
                    } else {
                        startForegroundService(Intent(this, OverlayService::class.java))
                        result.success(null)
                    }
                }
                else -> result.notImplemented()
            }
        } catch (error: Exception) {
            result.error("android", error.localizedMessage, null)
        }
    }
}
