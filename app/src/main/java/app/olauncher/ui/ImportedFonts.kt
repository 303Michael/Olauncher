package app.olauncher.ui

import android.content.Context
import android.view.Gravity
import android.widget.LinearLayout
import app.olauncher.R
import app.olauncher.data.Prefs

/** Sheet listing the imported fonts, each shown in its own face, to delete them. */
object ImportedFonts {
    /** [onClosed] is told whether the font in use was one of those deleted. */
    fun show(ctx: Context, prefs: Prefs, onClosed: (deletedCurrent: Boolean) -> Unit) {
        var deletedCurrent = false
        val sheet = Sheet(ctx)
        val kit = sheet.kit
        sheet.title(ctx.getString(R.string.fonts_manage))
        val box = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }

        Fonts.imported(prefs).forEach { font ->
            val line = LinearLayout(ctx).apply {
                gravity = Gravity.CENTER_VERTICAL
                minimumHeight = kit.dp(56)
                setPadding(kit.dp(16), 0, kit.dp(4), 0)
                background = kit.shape(sheet.rowColor, kit.radii(16f, 16f))
            }
            line.addView(kit.tv(20f, kit.text).apply {
                text = font.name
                maxLines = 1
                Fonts.load(font.file)?.let { typeface = it }
            }, LinearLayout.LayoutParams(0, -2, 1f))
            line.addView(kit.tv(18f, kit.muted).apply {
                text = "✕"
                gravity = Gravity.CENTER
                contentDescription = ctx.getString(R.string.fonts_delete, font.name)
                background = kit.ripple(0, kit.radii(24f, 24f))
                setOnClickListener {
                    if (prefs.fontFamily == font.key) {
                        prefs.fontFamily = ""
                        deletedCurrent = true
                    }
                    font.file.delete()
                    box.removeView(line)
                }
            }, LinearLayout.LayoutParams(kit.dp(48), kit.dp(48)))
            box.addView(line, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = kit.dp(2) })
        }

        sheet.scrolling(box)
        sheet.buttons(ctx.getString(R.string.grid_done), {})
        sheet.onDismiss = { onClosed(deletedCurrent) }
        sheet.show()
    }
}
