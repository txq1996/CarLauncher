package com.android.launcher37.util

import android.app.Activity
import android.graphics.drawable.Drawable
import android.util.TypedValue
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.AdapterView
import android.widget.BaseAdapter
import android.widget.ImageView
import android.widget.ListView
import android.widget.PopupWindow
import android.widget.TextView
import com.android.launcher37.R

/**
 * “图标 + 文案”选择弹窗（[HoloPopup] 面板 + `item_app` 行）。
 *
 * 应用列表换绑、音乐应用选择、分屏侧选择三处原先各写一遍同一骨架：
 * 建 `ListView` → 装 `BaseAdapter` → 点选回传 → `HoloPopup` 弹出。
 * 各处**差异**（图标/文案来源、排序、是否覆盖字号）仍由调用方决定，
 * 这里只负责行渲染、点击回传与弹窗装配，因此不改变任何一处的图标与排序通道。
 */
object AppListPopup {

    /** 列表行：图标 + 文案 + 调用方自定义标识（点击时按原样回传） */
    class Item(val icon: Drawable?, val label: String, val payload: String)

    /**
     * 弹出选择列表。
     *
     * 适配器先就绪再 `show()`：否则窗口按空列表测量，`Gravity.CENTER` 定位下
     * 适配器到达后不会重定位，列表下半部分会超出屏幕不可点（原 pickBinding 注释记录的竞态）。
     *
     * @param labelSizePx 行文案字号（px）；`null` = 用 `item_app` 布局默认值
     * @param onPick 点击回调（弹窗已 `dismiss`）
     * @return 弹出的 [PopupWindow]
     */
    @JvmStatic
    fun show(
        activity: Activity,
        title: String,
        items: List<Item>,
        labelSizePx: Int? = null,
        onPick: (Item) -> Unit
    ): PopupWindow {
        val themed = HoloPopup.themedContext(activity)
        val list = ListView(themed)
        list.adapter = object : BaseAdapter() {
            override fun getCount(): Int = items.size
            override fun getItem(position: Int): Any = items[position]
            override fun getItemId(position: Int): Long = position.toLong()

            override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
                val v = convertView
                    ?: LayoutInflater.from(activity).inflate(R.layout.item_app, parent, false)
                v.findViewById<ImageView>(R.id.app_icon).setImageDrawable(items[position].icon)
                val tv = v.findViewById<TextView>(R.id.app_name)
                tv.text = items[position].label
                if (labelSizePx != null) {
                    tv.setTextSize(TypedValue.COMPLEX_UNIT_PX, labelSizePx.toFloat())
                }
                return v
            }
        }
        val popup = HoloPopup.showWithWidth(
            activity, HoloPopup.titledPanel(themed, title, list), HoloPopup.WIDTH_SMALL
        )
        list.onItemClickListener = AdapterView.OnItemClickListener { _, _, position, _ ->
            popup.dismiss()
            onPick(items[position])
        }
        return popup
    }
}
