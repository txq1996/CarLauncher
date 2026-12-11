package com.android.launcher37.navi

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.os.IBinder
import android.os.Parcel
import android.util.Log
import com.android.launcher37.util.Prefs

/**
 * 百度地图车机版（com.baidu.naviauto）导航数据 AIDL 探针。
 *
 * 背景（已从 APK 反编译确认）：
 * - 百度**不发**导航广播，也没有带文本的导航通知；
 * - 对外只有两个导出 AIDL 服务：
 *   · `com.baidu.naviauto.imaplbs.aidlservice` → `IMapAidlService`
 *     （drawHUDMap / drawMutiScreenMap / drawCoDriveMap，是给仪表/副屏投屏的 Surface 接口）
 *   · `com.baidu.naviauto.imaplbs.lbsservice` → 疑似 `IMapAutoAPIService`
 *     （`send(String): String` + `setSDKEventListener(IEventListener, String)`，JSON 命令 + JSON 事件）
 * - 真正想要的是 `IMapAutoAPIService.send()` 这条 JSON 通道，但命令协议 APK 里没有文档，
 *   需要运行时试探：绑定服务 → 读 interface descriptor → 按 transaction 号试调 → 看返回。
 *
 * 本类只做「探测 + 打日志」，不参与导航卡渲染；协议一旦试出来，
 * 再把解析接到 [WeCarNaviListener] 同款的数据模型上。
 */
object BaiduNaviProbe {

    private const val TAG = "BaiduNaviProbe"
    private const val PKG = "com.baidu.naviauto"
    private const val ACTION_AIDL = "com.baidu.naviauto.imaplbs.aidlservice"
    private const val ACTION_LBS = "com.baidu.naviauto.imaplbs.lbsservice"

    /** IMapAutoAPIService 的接口描述符（AIDL 生成的 interface token） */
    private const val DESC_API = "com.baidu.naviauto.imaplbs.IMapAutoAPIService"

    /** IMapAidlService 的接口描述符 */
    private const val DESC_MAP = "com.baidu.naviauto.imaplbs.IMapAidlService"

    /**
     * IMapAutoAPIService 的 transaction 号（按 AIDL 方法声明顺序）：
     * 1 closeSharedMemory / 2 removeSDKEventListener / 3 send / 4 sendForSharedMemory / 5 setSDKEventListener
     */
    private const val TX_SEND = 3

    /** setSDKEventListener(IEventListener, String) 的 transaction 号 */
    private const val TX_SET_LISTENER = 5

    /** IEventListener 的接口描述符 */
    private const val DESC_LISTENER = "com.baidu.naviauto.imaplbs.IEventListener"

    private var started = false

    /** 试探用的命令候选（命名参考百度车机 SDK 的惯用词，命中即以此为准） */
    private val CANDIDATES = listOf(
        """{"cmd":"naviInfo"}""",
        """{"action":"naviInfo"}""",
        """{"type":"naviInfo"}""",
        """{"cmd":"getNaviInfo"}""",
        """{"action":"getNaviInfo"}""",
        """{"cmd":"guideInfo"}""",
        """{"cmd":"getGuideInfo"}"""
    )

    fun start(context: Context) {
        if (started) return
        started = true
        if (!probeEnabled(context)) {
            Log.i(TAG, "probe disabled (Prefs.baidu_probe=false)")
            return
        }
        bind(context, ACTION_AIDL, "MapAidlService")
        bind(context, ACTION_LBS, "LbsApiService")
    }

    private fun probeEnabled(context: Context): Boolean = try {
        Prefs.of(context).getBoolean(KEY_PROBE, true)
    } catch (_: Exception) {
        true
    }

    /** 开关键：默认开，正式接线后置 false 关掉试探日志 */
    const val KEY_PROBE = "baidu_probe"

    private fun bind(context: Context, action: String, tag: String) {
        val intent = Intent(action).setPackage(PKG)
        val conn = object : ServiceConnection {
            override fun onServiceConnected(name: ComponentName?, service: IBinder?) {
                val desc = try {
                    service?.interfaceDescriptor
                } catch (e: Exception) {
                    "err:${e.message}"
                }
                Log.i(TAG, "[$tag] connected desc=$desc")
                if (service == null) return
                when (desc) {
                    DESC_API -> probeApi(service)
                    DESC_MAP -> Log.i(TAG, "[$tag] 拿到 IMapAidlService（投屏接口，无导航文本），跳过")
                    else -> Log.i(TAG, "[$tag] 未知接口 $desc，尝试按 IMapAutoAPIService 试探")
                        .also { if (desc != null && desc.contains("MapAuto")) probeApi(service) }
                }
            }

            override fun onServiceDisconnected(name: ComponentName?) {
                Log.w(TAG, "[$tag] disconnected")
            }
        }
        try {
            val ok = context.bindService(intent, conn, Context.BIND_AUTO_CREATE)
            Log.i(TAG, "[$tag] bindService=$ok action=$action")
        } catch (e: Exception) {
            Log.w(TAG, "[$tag] bindService failed: ${e.message}")
        }
    }

    /** 对 IMapAutoAPIService 逐个候选命令调用 send()，打印原始返回 */
    private fun probeApi(service: IBinder) {
        // 1) 命令通道：作为「查询」用，实测这些候选都返回 null（说明需要厂商约定的命令字）
        for (cmd in CANDIDATES) {
            val reply = transactString(service, DESC_API, TX_SEND, cmd)
            Log.i(TAG, "send($cmd) -> $reply")
        }
        // 2) 事件通道：注册 IEventListener，百度若有导航数据会主动回调 onEvent(json)
        registerEventListener(service)
    }

    /**
     * 注册事件监听：`setSDKEventListener(IEventListener, String tag)`。
     * IEventListener.onEvent(String) 是 AIDL 单方法接口，transaction 号 = 1。
     */
    private fun registerEventListener(service: IBinder) {
        val listener = object : android.os.Binder() {
            override fun onTransact(code: Int, data: Parcel, reply: Parcel?, flags: Int): Boolean {
                return try {
                    if (code == 1) {
                        data.enforceInterface(DESC_LISTENER)
                        val json = data.readString()
                        Log.i(TAG, "event <- $json")
                        true
                    } else {
                        super.onTransact(code, data, reply, flags)
                    }
                } catch (e: Exception) {
                    Log.w(TAG, "event parse failed: ${e.message}")
                    false
                }
            }
        }
        var data: Parcel? = null
        var reply: Parcel? = null
        try {
            data = Parcel.obtain()
            reply = Parcel.obtain()
            data.writeInterfaceToken(DESC_API)
            data.writeStrongBinder(listener)
            data.writeString("launcher37")
            val ok = service.transact(TX_SET_LISTENER, data, reply, 0)
            reply.readException()
            Log.i(TAG, "setSDKEventListener ok=$ok（等待 onEvent 推送）")
        } catch (e: Exception) {
            Log.w(TAG, "setSDKEventListener failed: ${e.message}")
        } finally {
            data?.recycle()
            reply?.recycle()
        }
    }

    /**
     * 手写 AIDL 调用：Parcel 写入 interface token + String，transact 后读 reply String。
     * 不依赖生成的 Stub（我们没有百度的 .aidl 文件）。
     */
    private fun transactString(service: IBinder, desc: String, code: Int, arg: String): String? {
        var data: Parcel? = null
        var reply: Parcel? = null
        return try {
            data = Parcel.obtain()
            reply = Parcel.obtain()
            data.writeInterfaceToken(desc)
            data.writeString(arg)
            val ok = service.transact(code, data, reply, 0)
            reply.readException()
            if (!ok) "transact=false" else reply.readString()
        } catch (e: Exception) {
            "exception:${e.message}"
        } finally {
            data?.recycle()
            reply?.recycle()
        }
    }
}
