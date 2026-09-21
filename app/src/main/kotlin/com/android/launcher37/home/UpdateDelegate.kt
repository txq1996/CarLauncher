package com.android.launcher37.home

import android.app.AlertDialog
import android.util.Log
import com.android.launcher37.data.UpdateChecker
import com.android.launcher37.util.CompactDialog
import com.android.launcher37.util.Ui

/**
 * 更新委派：构造时一次性创建 [UpdateChecker]（持 application，
 * 回调进入弱引用/Activity null-safe），启动时触发自动检查。
 *
 * 关键不变量：UpdateChecker 内部不持 Activity，回调走 null-safe 转发；
 * 自动检查失败仅 Log.w，不打扰用户。
 *
 * 确认流程：发现新版本时弹窗（立即更新/稍后），用户确认后才调
 * [UpdateChecker.confirmUpdate] 开始下载安装；Activity 已销毁时降级为静默。
 */
class UpdateDelegate(
    app: android.app.Application,
    activity: android.app.Activity?
) {
    /**
     * 弱引用持有 Activity：检查/下载任务在 IO 线程在飞时，Listener 闭包若强引用
     * Activity 会让已销毁的界面延迟回收（与 [UpdateChecker] “内部不持 Activity” 的约定一致）。
     */
    private val mActivityRef = java.lang.ref.WeakReference(activity)

    private val mChecker: UpdateChecker = UpdateChecker(app, object : UpdateChecker.Listener {
        override fun onUpdateStart() {}
        override fun onUpdateFound(info: UpdateChecker.UpdateInfo) {
            val act = mActivityRef.get() ?: return
            if (act.isFinishing || act.isDestroyed) return // 界面正在销毁：不再弹窗
            try {
                val size = if (info.sizeBytes > 0) "\n大小：%.1f MB".format(info.sizeBytes / 1048576f) else ""
                // 紧凑对话框（px 定值）替代系统 AlertDialog 的 sp 大标题/大正文；规格见 CompactDialog
                val ctx = act
                var dlg: AlertDialog? = null
                val btnRow = CompactDialog.buttonRow(
                    ctx,
                    CompactDialog.button(ctx, "稍后") { dlg?.dismiss() },
                    CompactDialog.button(ctx, "立即更新") {
                        dlg?.dismiss()
                        Ui.toast(ctx, "正在后台下载更新…")
                        mChecker.confirmUpdate()
                    }
                )
                val root = android.widget.LinearLayout(ctx).apply {
                    orientation = android.widget.LinearLayout.VERTICAL
                    addView(CompactDialog.title(ctx, "发现新版本 v${info.versionName}"))
                    addView(CompactDialog.message(ctx, "是否立即下载并安装？$size"))
                    addView(btnRow)
                }
                dlg = AlertDialog.Builder(ctx).setView(root).create()
                CompactDialog.showAndSize(dlg, 0.5f)
            } catch (e: Exception) {
                Log.w("UpdateDelegate", "update confirm dialog failed", e)
            }
        }
        override fun onUpToDate() {}
        override fun onProgress(percent: Int) {}
        override fun onError(message: String) {
            Log.w("UpdateDelegate", "auto update check failed: $message")
        }
    })

    fun checkOnLaunch() = mChecker.checkOnLaunch()
    fun release() = mChecker.release()
}
