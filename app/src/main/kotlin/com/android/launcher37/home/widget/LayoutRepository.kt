package com.android.launcher37.home.widget

import android.content.Context
import android.util.Log
import com.android.launcher37.util.Dbg
import com.android.launcher37.util.SharedExecutor
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * 布局持久化：命名布局仓库（内部存储 filesDir/layouts.json）。
 *
 * JSON 结构（每个布局条目 = name + [HomeLayout] 字段平铺）：
 * { "version":1, "active":"经典布局",
 *   "layouts":[ {"name":"默认布局","version":1,"screenWidth":1280,"screenHeight":720,
 *                "widgets":[ {"id":1,"type":"time","x":..,"y":..,"w":..,"h":..,"visible":true,"config":{...}} ]} ] }
 *
 * 内置模板（[BUILTIN_NAME]）为代码常量，不入库 → 天然只读、不可覆盖/删除。
 *
 * 读写都在主线程之外：读取走进程内内存快照（[prewarm] 预热，见文件末尾
 * “内存快照 + IO 下沉”），写入为内存即时生效 + 后台落盘。因此 [save]/[delete]
 * 返回 `true` 只表示“已受理”，落盘在 IO 线程异步完成。
 *
 * 加载时若保存屏幕尺寸与当前不一致，按比例缩放全部坐标尺寸（保持相对布局），
 * 并 clamp 到最小 40×40、屏幕边界内。
 */
object LayoutRepository {
    private const val TAG = "LayoutRepository"
    private const val FILE = "layouts.json"

    /** 内置只读模板名（代码常量，不入库） */
    const val BUILTIN_NAME = "经典布局"

    /** 一次性迁移标记（默认布局切换为无缝排版） */
    private const val KEY_MIGRATED = "layout_seamless_migrated_v1"
    const val MIN_SIZE = 40

    fun file(context: Context): File = File(context.filesDir, FILE)

    /** 内置模板是否为真 */
    fun isBuiltIn(name: String): Boolean = name == BUILTIN_NAME

    /** 内置模板（单页默认布局；只读，不入库） */
    fun builtin(screenW: Int, screenH: Int): NamedLayout {
        val page = defaultLayout(screenW, screenH)
        // 默认布局是无缝的：让卡片背景/描边在渲染时同步切成直角 + 分栏线
        UiDensity.fromLayout(page.margin, page.gap)
        return NamedLayout(BUILTIN_NAME, page)
    }

    // ── 命名布局仓库 ─────────────────────────────────

    /** 全部布局名（内置置顶 + 用户，去重） */
    fun listNames(context: Context): List<String> {
        val names = ArrayList<String>()
        names.add(BUILTIN_NAME)
        for (l in loadRepo(context).layouts) if (l.name != BUILTIN_NAME) names.add(l.name)
        return names
    }

    /** 读取命名布局；经典布局优先取持久化修改版（重置后回落代码模板），其余走文件。无/失败返回 null。 */
    fun load(context: Context, name: String, screenW: Int, screenH: Int): NamedLayout? {
        val l = loadRepo(context).layouts.firstOrNull { it.name == name }
            ?: if (isBuiltIn(name)) return builtin(screenW, screenH) else return null
        val page = normalize(l.page, screenW, screenH)
        UiDensity.fromLayout(page.margin, page.gap)
        return l.copy(page = page)
    }

    /** 保存命名布局（经典布局的修改同样写盘；重置用 [delete] 清除） */
    fun save(context: Context, layout: NamedLayout): Boolean {
        Dbg.d(TAG) { "save name=${layout.name} widgets=${layout.page.widgets.size}" }
        val repo = loadRepo(context)
        val idx = repo.layouts.indexOfFirst { it.name == layout.name }
        val layouts = ArrayList(repo.layouts)
        if (idx >= 0) layouts[idx] = layout else layouts.add(layout)
        return writeRepo(context, Repo(repo.version, repo.active, layouts))
    }

    /** 删除命名布局（经典布局的持久化修改也可删除以恢复出厂模板） */
    fun delete(context: Context, name: String): Boolean {
        val repo = loadRepo(context)
        val layouts = ArrayList(repo.layouts)
        if (!layouts.removeAll { it.name == name }) return false
        val active = if (repo.active == name) (layouts.firstOrNull()?.name ?: BUILTIN_NAME) else repo.active
        return writeRepo(context, Repo(repo.version, active, layouts))
    }

    /** 当前激活布局名；缺失回落第一用户/内置 */
    /**
     * 一次性迁移：默认布局改为「无缝紧凑」后，把当前激活布局切到内置模板，
     * 让用户升级后立刻看到新的默认排版；自定义布局原样保留在列表里可随时切回。
     */
    fun migrateToSeamlessDefault(context: Context) {
        val p = com.android.launcher37.util.Prefs.of(context)
        if (p.getBoolean(KEY_MIGRATED, false)) return
        val repo = loadRepo(context)
        if (repo.active != BUILTIN_NAME) writeRepo(context, repo.copy(active = BUILTIN_NAME))
        p.edit().putBoolean(KEY_MIGRATED, true).apply()
    }

    fun activeName(context: Context): String {
        val repo = loadRepo(context)
        if (repo.active.isNotBlank()) return repo.active
        return repo.layouts.firstOrNull()?.name ?: BUILTIN_NAME
    }

    fun setActive(context: Context, name: String) {
        val repo = loadRepo(context)
        writeRepo(context, repo.copy(active = name))
    }

    /**
     * 加载激活布局：返回 active 对应布局。
     * 无任何数据 → 内置模板（用户改动需"另存为"）。
     */
    fun loadActive(context: Context, screenW: Int, screenH: Int): NamedLayout {
        val name = activeName(context)
        Dbg.d(TAG) { "loadActive name=$name screen=${screenW}x${screenH}" }
        return load(context, name, screenW, screenH)
            ?: builtin(screenW, screenH)
    }

    // ── 单页工具（原样保留，供 builtin/迁移/加载复用） ─────

    /** 校正：屏幕尺寸变化按比例缩放；越界/小于最小尺寸的 widget 收回边界内。
     *  同宽且高度差 ≤24px（极小的画布微调）不缩放，避免控件被反复放大变形；
     *  超过 24px（如旧版 720 高画布 → 新版 660 高，顶部让出 60px 自绘状态栏）按比例重排。 */
    fun normalize(layout: HomeLayout, screenW: Int, screenH: Int): HomeLayout {
        if (layout.screenWidth <= 0 || layout.screenHeight <= 0 || layout.widgets.isEmpty()) {
            return layout.copy(screenWidth = screenW, screenHeight = screenH)
        }
        val drift = layout.screenWidth == screenW &&
            kotlin.math.abs(layout.screenHeight - screenH) <= 24
        val rx = screenW.toFloat() / layout.screenWidth
        val ry = screenH.toFloat() / layout.screenHeight
        val scaled = layout.widgets.map { s ->
            val w = if (drift) s.w else max(MIN_SIZE, (s.w * rx).roundToInt()).coerceAtMost(screenW)
            val h = if (drift) s.h else max(MIN_SIZE, (s.h * ry).roundToInt()).coerceAtMost(screenH)
            WidgetSpec(
                id = s.id, type = s.type,
                x = s.x.coerceIn(0, maxOf(0, screenW - w)),
                y = s.y.coerceIn(0, maxOf(0, screenH - h)),
                w = w, h = h,
                visible = s.visible, config = s.config
            )
        }
        // 迁移：旧默认布局左侧那条「应用列表（首条是抽屉）」竖栏已废弃，
        // 抽屉入口改到底部状态栏；这里把它摘掉，并把右侧卡片整体左移、等宽加宽。
        val rail = scaled.firstOrNull {
            it.type == WidgetTypes.APPLIST &&
                it.config[AppListWidget.CFG_BINDINGS]?.contains("drawer") == true
        }
        val widgets = if (rail == null) scaled else {
            // 只把「原本紧贴应用栏右侧」的卡片（默认就是 VD）左移并扩宽到相邻卡片左边界，
            // 其它卡片保持原位，避免误改用户自己调过的位置/宽度。
            val railRight = rail.x + rail.w
            val gapPx = layout.gap.takeIf { it > 0 } ?: 12
            val others = scaled.filter { it.id != rail.id }
            val rightEdge = others.filter { it.x >= railRight }.minOfOrNull { it.x } ?: screenW
            val newX = rail.x
            val newW = (rightEdge - gapPx - newX).coerceAtLeast(240)
            others.map { s ->
                if (s.type == WidgetTypes.VD && s.x <= railRight) {
                    s.copy(x = newX, w = newW)
                } else s
            }
        }
        // 保留每布局独立参数（间距/边距/状态栏），仅重排 widgets
        return HomeLayout(
            HomeLayout.CURRENT_VERSION, screenW, screenH, widgets,
            layout.gap, layout.margin, layout.hideStatusBar
        )
    }

    /** 默认布局：中 VD（默认高德）+ 右音乐卡（左侧应用栏已移除，改由底部状态栏的
     *  「全部应用」图标进入抽屉）。四边 14px 安全边距、卡片间距 12px。 */
    fun defaultLayout(screenW: Int, screenH: Int): HomeLayout {
        // 默认布局用「无缝紧凑」：不留外边距、卡片之间只有 1px 分栏线
        val pad = 0
        val gap = 0
        val contentH = screenH - pad * 2
        // 左侧栏已移除：画布从最左侧边距直接开始
        val leftW = 0
        // 右栏按屏宽收缩：模拟器/车机上报的宽度可能不是 1280（横竖屏判定不一致），
        // 这里保证三栏在任何横屏宽度下都有正值可用，不产生负宽/重叠
        val rightW = minOf(316, (screenW * 0.26f).toInt().coerceAtLeast(220))
        // 仅剩 VD 与音乐卡两栏：中间宽度 = 屏宽 - 右栏（无缝时没有边距和间距）
        val midW = (screenW - pad * 2 - rightW - gap).coerceAtLeast(240)
        val nextId = intArrayOf(1)
        fun spec(type: String, x: Int, y: Int, w: Int, h: Int, cfg: Map<String, String> = emptyMap()) =
            WidgetSpec(nextId[0]++, type, x, y, w, h, true, cfg)
        val rightX = pad + midW + gap
        val widgets = listOf(
            // VD 默认绑定高德地图车机版（占满左侧腾出的宽度）
            spec(WidgetTypes.VD, pad, pad, midW, contentH, mapOf(
                CFG_VD_PKG to "com.autonavi.amapauto"
            )),
            // 音乐卡（歌词 + 控制按钮），默认绑定 QQ 音乐（配置取自用户"我的布局"）
            spec(WidgetTypes.LYRICS, rightX, pad, rightW, contentH, mapOf(
                LyricsWidget.CFG_MUSIC_PKG to "com.tencent.qqmusiccar",
                LyricsWidget.CFG_LINES to "10",
                LyricsWidget.CFG_SIZE_CUR to "18",
                LyricsWidget.CFG_SIZE_OTHER to "16",
                LyricsWidget.CFG_SIZE_TRACK to "24",
                LyricsWidget.CFG_SIZE_TIME to "13",
                LyricsWidget.CFG_SIZE_ARTIST to "15",
                LyricsWidget.CFG_GAP to "10"
            ))
        )
        return HomeLayout(HomeLayout.CURRENT_VERSION, screenW, screenH, widgets, gap = gap, margin = pad)
    }

    // ── JSON ─────────────────────────────────────────

    private fun homeLayoutToJson(l: HomeLayout): JSONObject = JSONObject().apply {
        put("version", l.version)
        put("screenWidth", l.screenWidth)
        put("screenHeight", l.screenHeight)
        put("gap", l.gap)
        put("margin", l.margin)
        put("hideStatusBar", l.hideStatusBar)
        put("widgets", JSONArray().apply {
            for (s in l.widgets) put(JSONObject().apply {
                put("id", s.id)
                put("type", s.type)
                put("x", s.x); put("y", s.y); put("w", s.w); put("h", s.h)
                put("visible", s.visible)
                put("config", JSONObject().apply { for ((k, v) in s.config) put(k, v) })
            })
        })
    }

    private fun homeLayoutFromJson(o: JSONObject): HomeLayout {
        val arr = o.optJSONArray("widgets") ?: JSONArray()
        val widgets = ArrayList<WidgetSpec>(arr.length())
        for (i in 0 until arr.length()) {
            val c = arr.optJSONObject(i) ?: continue
            val cfg = LinkedHashMap<String, String>()
            val cj = c.optJSONObject("config")
            if (cj != null) for (k in cj.keys()) cfg[k] = cj.optString(k, "")
            widgets.add(
                WidgetSpec(
                    id = c.optInt("id", i + 1),
                    type = c.optString("type", ""),
                    x = c.optInt("x", 0), y = c.optInt("y", 0),
                    w = c.optInt("w", 300), h = c.optInt("h", 200),
                    visible = c.optBoolean("visible", true),
                    config = cfg
                )
            )
        }
        return HomeLayout(
            o.optInt("version", HomeLayout.CURRENT_VERSION),
            o.optInt("screenWidth", 0), o.optInt("screenHeight", 0),
            widgets,
            o.optInt("gap", HomeLayout.DEFAULT_GAP),
            o.optInt("margin", 0),
            o.optBoolean("hideStatusBar", false)
        )
    }

    private data class Repo(val version: Int, val active: String, val layouts: List<NamedLayout>)

    // ── 内存快照 + IO 下沉 ────────────────────────────
    //
    // 布局 JSON 原先在主线程同步读写（LauncherActivity 首帧 activeName()、PageHost
    // 切换布局/保存、设置页布局管理），车机 eMMC 上会拖慢首帧与切页。
    // 现在读路径走进程内快照（[prewarm] 预热，未命中才同步读一次盘并回填），
    // 写路径为“内存即时生效 + 后台原子落盘”。[Repo] 及其内层模型均为不可变对象，
    // 快照可被多线程安全只读。

    /** 进程内仓库快照；null = 尚未加载 */
    @Volatile private var mRepo: Repo? = null
    private val mRepoLock = Any()
    private val mFlushLock = Any()

    /**
     * 预热内存快照（`LauncherApp.onCreate` 调用）。只调度后台 IO，不阻塞调用方；
     * 预热未完成时 [loadRepo] 仍会同步读盘兜底，故不影响正确性。
     */
    fun prewarm(context: Context) {
        val app = context.applicationContext
        SharedExecutor.io().execute { cacheFromDisk(app) }
    }

    private fun cacheFromDisk(context: Context) {
        val loaded = readRepoFromDisk(context)
        // 仅当仍无快照时回填：期间写路径可能已写入更新的数据，不能被旧盘内容覆盖
        synchronized(mRepoLock) { if (mRepo == null) mRepo = loaded }
    }

    /** 取仓库快照：命中则调用线程零 IO（常态路径），未命中同步读一次盘并回填 */
    private fun loadRepo(context: Context): Repo {
        mRepo?.let { return it }
        val loaded = readRepoFromDisk(context)
        synchronized(mRepoLock) {
            val cached = mRepo
            if (cached != null) return cached // 双检：并发预热已完成
            mRepo = loaded
        }
        return loaded
    }

    private fun readRepoFromDisk(context: Context): Repo = try {
        val f = file(context)
        if (f.isFile && f.length() > 0L) {
            val o = JSONObject(f.readText())
            val arr = o.optJSONArray("layouts") ?: JSONArray()
            val layouts = ArrayList<NamedLayout>(arr.length())
            for (i in 0 until arr.length()) {
                val lo = arr.optJSONObject(i) ?: continue
                // 布局条目 = name + HomeLayout 字段平铺（widgets/screenWidth/...）
                layouts.add(NamedLayout(lo.optString("name", ""), homeLayoutFromJson(lo)))
            }
            Repo(o.optInt("version", 1), o.optString("active", ""), layouts)
        } else {
            Repo(1, "", emptyList())
        }
    } catch (e: Exception) {
        Log.w(TAG, "loadRepo failed", e)
        Repo(1, "", emptyList())
    }

    /**
     * 提交修改：先更新内存快照（后续读取立即生效），再调度后台落盘。
     * 返回值表示“已受理”；落盘失败只记日志（与原同步实现失败时静默一致）。
     */
    private fun writeRepo(context: Context, repo: Repo): Boolean {
        val app = context.applicationContext
        synchronized(mRepoLock) { mRepo = repo }
        SharedExecutor.io().execute { flushRepo(app) }
        return true
    }

    /** 后台落盘：加锁串行化，且总是写当前最新快照（并发提交不会把旧数据写回） */
    private fun flushRepo(context: Context) {
        synchronized(mFlushLock) {
            val repo = mRepo ?: return
            try {
                val o = JSONObject().apply {
                    put("version", repo.version)
                    put("active", repo.active)
                    put("layouts", JSONArray().apply {
                        for (l in repo.layouts) put(homeLayoutToJson(l.page).put("name", l.name))
                    })
                }
                // 原子写：先写临时文件再 rename 覆盖，车机断电/进程被杀时不会留下半截 JSON
                // 导致读取解析失败、全部自定义布局丢失（与 LyricsCache.save 同款策略）
                val dst = file(context)
                val tmp = File(context.filesDir, "$FILE.tmp")
                tmp.writeText(o.toString(2))
                if (!tmp.renameTo(dst)) {
                    tmp.delete()
                    Log.w(TAG, "writeRepo rename failed")
                }
            } catch (e: Exception) {
                Log.w(TAG, "writeRepo failed", e)
            }
        }
    }
}
