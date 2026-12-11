package com.android.launcher37
import com.android.launcher37.navi.AmapNaviListener
import com.android.launcher37.navi.BaiduNaviProbe
import com.android.launcher37.navi.NaviMini
import com.android.launcher37.navi.NaviSource
import com.android.launcher37.navi.SpeedSource
import com.android.launcher37.navi.WeCarNaviListener
import com.android.launcher37.navi.WeCarSdkProbe
import com.android.launcher37.music.MediaHub
import com.android.launcher37.home.widget.LayoutRepository

import android.app.Application

/**
 * Application 单例：进程级共享 client（车速 IPC / 导航文字 / 媒体会话）在此
 * attach 上下文，按监听者数量惰性启停（见各 Hub）。
 */
class LauncherApp : Application() {

    override fun onCreate() {
        super.onCreate()
        // 高德广播全数据监听：与 NaviTextClient 共存（同一 action 由各自 receiver 独立
        // registerReceiver，Android 向所有 receiver 派发）。
        // 负责缓存车速（CUR_SPEED）/红绿灯/路名/限速/转向/电子眼/服务区/TMC/车道线/区间测速
        // 等 NaviTextClient 未覆盖的字段。
        AmapNaviListener.start(this)
        // 腾讯地图车机版广播（自有 action，字段与高德不同）：先按「全量抓取 + 宽松映射」接入，
        // 打开 Prefs.navi_probe 时把每条广播的 extras 打进日志，用于定型字段后接到导航卡
        WeCarNaviListener.start(this)
        // 百度地图车机版没有导航广播，只有 AIDL（IMapAutoAPIService 的 JSON 命令通道）：
        // 先起一个探针把接口描述符与试探命令的返回打出来，协议确认后再接线
        BaiduNaviProbe.start(this)
        // 状态栏导航摘要：把高德/腾讯两路数据归一成「转向 + 距离 + 灯态」的迷你状态
        NaviMini.start()
        // 底栏天气/城市：IP 定位 + open-meteo，零权限零 Key
        com.android.launcher37.home.WeatherClient.start(this)
        // 腾讯红绿灯倒计时：广播里没有，试 AIDL getTrafficGuideInfo / getNewestGuideInfo
        WeCarSdkProbe.start(this)
        // 多实例 Widget 共享的系统资源客户端：attach 上下文后由首/末监听者惰性启停，
        // 避免同类多实例时重复 bindService / registerReceiver / 轮询
        SpeedSource.attach(this)
        NaviSource.attach(this)
        MediaHub.attach(this)
        // 布局仓库预热：把 layouts.json 的读取提前到后台线程，主线程首帧
        // （PageHost.install → activeName/loadActive）直接命中内存快照，不做磁盘 IO
        // 默认布局已改为无缝紧凑：一次性把激活布局切到内置模板（自定义布局仍保留）
        LayoutRepository.migrateToSeamlessDefault(this)
        LayoutRepository.prewarm(this)
    }
}
