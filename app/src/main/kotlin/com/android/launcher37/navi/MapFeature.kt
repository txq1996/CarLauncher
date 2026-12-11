package com.android.launcher37.navi
import com.android.launcher37.R
import com.android.launcher37.drawer.AppDrawer
import com.android.launcher37.util.IconNormalizer
import android.content.Context
import android.graphics.drawable.Drawable

/**
 * 抽屉/弹窗快捷功能项的图标表（2 个 map action + 5 个独立功能）。
 *
 * 全部使用**项目内自绘矢量图标**（res/drawable/ic_*.xml）+ 统一色块底板：
 * 早期用 emoji 字形充当图标，在不同系统字体下会缺字（渲染成方框）或形态不一致，
 * 现已彻底移除对字体字形的依赖。
 *
 * 集中维护避免 [AppDrawer] / [DrawerAdapter] / [MapActions] 多处硬编码不一致。
 */
internal object MapFeature {

    /**
     * 一项功能的外观：矢量图标 + 底板色。
     * @param iconRes 自绘矢量图标（单色 path，渲染时 tint 为白色）
     * @param tileRes 底板色（日/夜共用同一套饱和色，保证两种主题下都有足够对比）
     */
    class Feature(val iconRes: Int, val tileRes: Int)

    /** map action */
    val HOME = Feature(R.drawable.ic_home, R.color.tile_home)
    val COMPANY = Feature(R.drawable.ic_briefcase, R.color.tile_company)

    /** standalone (no map action) */
    val CLEAN = Feature(R.drawable.ic_sparkle, R.color.tile_clean)
    val SETTINGS = Feature(R.drawable.ic_gear, R.color.tile_settings)
    val SPLIT = Feature(R.drawable.ic_split, R.color.tile_split)
    val GOHOME = Feature(R.drawable.ic_compass, R.color.tile_gohome)
    val RESTART = Feature(R.drawable.ic_refresh, R.color.tile_restart)

    /** 功能项图标（圆角色块） */
    @JvmStatic
    fun icon(c: Context, f: Feature): Drawable? =
        IconNormalizer.normalizedGlyphIcon(c, f.iconRes, f.tileRes)

    /** 抽屉功能项默认顺序（与 [DrawerAdapter] 装配顺序一致） */
    @JvmStatic
    fun drawerFeatures(): List<Pair<String, Feature>> = listOf(
        "桌面设置" to SETTINGS,
        "回家" to HOME,
        "公司" to COMPANY,
        "清理" to CLEAN,
        "分屏" to SPLIT,
        "返回主页" to GOHOME,
        "重启桌面" to RESTART
    )
}
