package com.android.launcher37.navi

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.os.Binder
import android.os.IBinder
import android.os.Parcel
import android.util.Log
import com.android.launcher37.util.Prefs

/**
 * 腾讯地图车机版 SDK 探针：只为拿「红绿灯倒计时」。
 *
 * 背景：腾讯的导航广播（`WECARNAVIAUTO_STANDARD_BROADCAST_SEND`）里只有
 * `rg_on_remain_traffic_light`（前方还剩几个灯），**没有倒计时**；
 * 而它自己界面上能画出 `45`、`23` 这种秒数（内部 `com.tencent.pangu.scene.data.TrafficLightInfo`
 * 有 status / remainTime / totalTime / text），说明数据在 App 内部，只是没进广播。
 *
 * 车机版对外还开了一个 SDK AIDL 服务（manifest 中 exported=true）：
 * `com.tencent.wecarnavi.sdk.NaviSdkService` → `INaviSdkService`，
 * 其中与本需求最相关的是：
 * - `getTrafficGuideInfo(ISdkResultCallback)`  ← 交通引导（可能含红绿灯）
 * - `getNewestGuideInfo(ISdkResultCallback)`   ← 最新引导
 * - `registerRouteInfoListener(...)`           ← 路线信息推送
 *
 * 这里按 AIDL 的「方法声明顺序 = transaction 号」手写调用（无 .aidl 文件），
 * 把返回的 JSON 打进日志。探针不开任何 UI，成功后再接 [NaviMini] / [SpeedWidget]。
 */
object WeCarSdkProbe {

    private const val TAG = "WeCarSdkProbe"
    private const val PKG = "com.tencent.wecarnavi"
    private const val ACTION = "com.tencent.wecarnavi.sdk.NaviSdkService"
    private const val DESC_SERVICE = "com.tencent.wecarnavi.sdk.INaviSdkService"
    private const val DESC_CALLBACK = "com.tencent.wecarnavi.sdk.bean.ISdkResultCallback"

    /** getTrafficGuideInfo 在 INaviSdkService 里的声明序号（第 49 个方法） */
    private const val TX_TRAFFIC_GUIDE = 49

    /** getNewestGuideInfo（第 41 个） */
    private const val TX_NEWEST_GUIDE = 41

    const val KEY_PROBE = "wecar_probe"

    private var started = false
    private var cbSeq = 0

    fun start(context: Context) {
        if (started) return
        started = true
        val enabled = try {
            Prefs.of(context).getBoolean(KEY_PROBE, true)
        } catch (_: Exception) {
            true
        }
        if (!enabled) {
            Log.i(TAG, "probe disabled")
            return
        }
        val conn = object : ServiceConnection {
            override fun onServiceConnected(name: ComponentName?, service: IBinder?) {
                if (service == null) return
                val desc = try {
                    service.interfaceDescriptor
                } catch (e: Exception) {
                    "err:${e.message}"
                }
                Log.i(TAG, "connected desc=$desc")
                if (desc != DESC_SERVICE) return
                callString(TX_TRAFFIC_GUIDE, service, "getTrafficGuideInfo")
                callString(TX_NEWEST_GUIDE, service, "getNewestGuideInfo")
            }

            override fun onServiceDisconnected(name: ComponentName?) {
                Log.w(TAG, "disconnected")
            }
        }
        try {
            val ok = context.bindService(
                Intent(ACTION).setPackage(PKG), conn, Context.BIND_AUTO_CREATE
            )
            Log.i(TAG, "bindService=$ok")
        } catch (e: Exception) {
            Log.w(TAG, "bind failed: ${e.message}")
        }
    }

    /**
     * 调 `xxx(ISdkResultCallback)`：data 里写 interface token + 回调 binder，
     * 回调的 onSuccess(String) 走 transaction 2，onFail(int, String) 走 1。
     */
    private fun callString(code: Int, service: IBinder, tag: String) {
        val seq = ++cbSeq
        val callback = object : Binder() {
            override fun onTransact(c: Int, data: Parcel, reply: Parcel?, flags: Int): Boolean {
                return try {
                    data.enforceInterface(DESC_CALLBACK)
                    when (c) {
                        2 -> Log.i(TAG, "[$tag#$seq] onSuccess: ${data.readString()}")
                        1 -> Log.i(TAG, "[$tag#$seq] onFail: ${data.readInt()} / ${data.readString()}")
                        else -> Log.i(TAG, "[$tag#$seq] unknown code=$c")
                    }
                    true
                } catch (e: Exception) {
                    Log.w(TAG, "[$tag#$seq] parse failed: ${e.message}")
                    false
                }
            }
        }
        var data: Parcel? = null
        var reply: Parcel? = null
        try {
            data = Parcel.obtain()
            reply = Parcel.obtain()
            data.writeInterfaceToken(DESC_SERVICE)
            data.writeStrongBinder(callback)
            val ok = service.transact(code, data, reply, 0)
            reply.readException()
            Log.i(TAG, "[$tag#$seq] transact=$ok（等回调）")
        } catch (e: Exception) {
            Log.w(TAG, "[$tag#$seq] transact failed: ${e.message}")
        } finally {
            data?.recycle()
            reply?.recycle()
        }
    }
}
