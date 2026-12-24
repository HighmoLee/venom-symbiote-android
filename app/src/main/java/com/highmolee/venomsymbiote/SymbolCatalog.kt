package com.highmolee.venomsymbiote

/**
 * Every symbol branch implemented by upstream FluidSymbolSystem::trigger()
 * (reference src/FluidSymbolSystem.cpp @ 126445dc).
 *
 * The previous debug console exposed only heart/question/music/dizzy (4/13).
 * Keeping the complete catalogue here makes the console and future JNI hooks
 * stay in sync with the upstream trigger vocabulary.
 */
data class SymbolSpec(val type: String, val label: String, val note: String)

object SymbolCatalog {
    val ALL: List<SymbolSpec> = listOf(
        SymbolSpec("help", "叹号 !", "倒置 + 高应激"),
        SymbolSpec("no", "拒止叉 X", "高怨恨 / 高压"),
        SymbolSpec("heart", "爱心 ♥", "高信任 + 舒适"),
        SymbolSpec("o", "水墨圆环 O", "信任 + 舒适"),
        SymbolSpec("question", "好奇问号 ?", "高好奇"),
        SymbolSpec("eye", "观察之眼", "舒适专注"),
        SymbolSpec("splash", "泼墨图腾", "精力充沛"),
        SymbolSpec("warning", "放射警示", "强刺激紧绷"),
        SymbolSpec("bite", "剧毒咬痕", "怨念 / 饥饿"),
        SymbolSpec("zz", "睡眠 zz", "休眠 / 疲惫"),
        SymbolSpec("dizzy", "晕圈", "连续摇晃 / 眩晕"),
        SymbolSpec("music", "单音符 ♪", "节拍检测"),
        SymbolSpec("music_double", "双音符 ♫", "节拍检测"),
    )
}
