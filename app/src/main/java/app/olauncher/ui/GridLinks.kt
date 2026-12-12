package app.olauncher.ui

import android.content.Intent
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import app.olauncher.R
import app.olauncher.data.Constants
import app.olauncher.data.GridItem
import app.olauncher.data.LinkRow
import app.olauncher.helper.showKeyboard

// The text links widget on the grid home: a column of named links to apps, web addresses and numbers.

internal fun GridHome.linksView(item: GridItem): View {
    val col = LinearLayout(context)
    col.orientation = LinearLayout.VERTICAL
    col.tag = item
    col.setPadding(dp(item.pad + 1), dp(item.pad / 2), dp(item.pad + 1), dp(item.pad / 2))
    val grav = when (item.align) { 1 -> Gravity.CENTER_HORIZONTAL; 2 -> Gravity.END; else -> Gravity.START }
    fun text(label: String, dim: Boolean): TextView = TextView(context).apply {
        this.text = label
        setTextColor(textColor)
        textSize = item.textSp * prefs.fontScaleHome / 100f
        typeface = Fonts.typeface(prefs)
        maxLines = 1
        ellipsize = android.text.TextUtils.TruncateAt.END
        gravity = grav or Gravity.CENTER_VERTICAL
        setPadding(0, dp(item.pad), 0, dp(item.pad))
        // A row is at least this tall; the text sits in the middle of it
        minHeight = (paint.getFontMetrics().let { it.descent - it.ascent } * item.lineHeight / 100f).toInt() + 2 * dp(item.pad)
        if (dim) alpha = 0.5f
        setOnLongClickListener { startDrag(item, col); true }
    }
    if (item.links.isEmpty()) {
        col.addView(text(context.getString(R.string.links_empty), true), LinearLayout.LayoutParams(-1, -2))
    }
    for (row in item.links) {
        val tv = text(row.label, false)
        tv.setOnClickListener { openLink(row) }
        col.addView(tv, LinearLayout.LayoutParams(-1, -2))
    }
    col.setOnLongClickListener { startDrag(item, col); true }
    return col
}

internal fun GridHome.addLinksWidget(page: Int, x: Int, y: Int) {
    val sx = minOf(3, prefs.gridCols).toFloat()
    val sy = minOf(2, prefs.gridRows).toFloat()
    val spot = store.findFree(page, sx, sy, x.toFloat(), y.toFloat())
    if (spot == null) {
        Toast.makeText(context, R.string.grid_no_room, Toast.LENGTH_SHORT).show()
        return
    }
    val item = GridItem(type = "links", page = page, x = spot[0], y = spot[1], sx = sx, sy = sy)
    store.items.add(item)
    store.save()
    renderPage(page)
    showLinksEditor(item)
}

private fun GridHome.openLink(row: LinkRow) {
    try {
        when (row.kind) {
            "url" -> context.startActivity(
                Intent(Intent.ACTION_VIEW, android.net.Uri.parse(row.target)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            )
            "phone" -> context.startActivity(
                Intent(Intent.ACTION_DIAL, android.net.Uri.parse("tel:" + row.target)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            )
            else -> viewModel.selectedApp(row.toAppModel(context), Constants.FLAG_LAUNCH_APP)
        }
    } catch (_: Exception) {
        Toast.makeText(context, R.string.links_open_failed, Toast.LENGTH_SHORT).show()
    }
}

internal fun GridHome.showLinksMenu(item: GridItem) {
    val sheet = Sheet(context)
    sheet.title(context.getString(R.string.links_widget_name))
    sheet.menu(
        listOf(
            MenuItem(context.getString(R.string.links_edit)) { showLinksEditor(item) },
            MenuItem(context.getString(R.string.grid_resize)) { startResize(item) },
        ),
        if (!store.overlapsAny(item)) emptyList() else listOf(
            MenuItem(context.getString(R.string.bring_front)) { restack(item, true) },
            MenuItem(context.getString(R.string.send_back)) { restack(item, false) },
        ),
    )
    sheet.show()
}

internal fun GridHome.showLinksEditor(item: GridItem) {
    val box = LinearLayout(context)
    box.orientation = LinearLayout.VERTICAL
    val sheet = Sheet(context)
    sheet.title(context.getString(R.string.links_edit))
    sheet.scrolling(box, 0.62f)
    sheet.buttons(context.getString(R.string.grid_done), {})
    sheet.onDismiss = {
        linksEditing = false
        store.save()
        renderPages()
        catchUpEdits()
    }
    fillLinksEditor(box, item, sheet)
    linksEditing = true
    sheet.show()
}

private fun GridHome.fillLinksEditor(box: LinearLayout, item: GridItem, sheet: Sheet) {
    box.removeAllViews()
    val kit = sheet.kit
    fun refresh() = fillLinksEditor(box, item, sheet)
    fun iconButton(sym: String, desc: String, onClick: () -> Unit) = kit.tv(20f, kit.text).apply {
        text = sym
        contentDescription = desc
        gravity = Gravity.CENTER
        background = kit.ripple(0, kit.radii(22f, 22f))
        setOnClickListener { onClick() }
    }
    val rows = ArrayList<View>()
    item.links.forEachIndexed { i, row ->
        val line = LinearLayout(context)
        line.gravity = Gravity.CENTER_VERTICAL
        line.minimumHeight = kit.dp(56)
        line.setPadding(kit.dp(16), 0, kit.dp(4), 0)
        line.addView(kit.tv(16f, kit.text).apply {
            text = row.label
            setSingleLine()
            ellipsize = android.text.TextUtils.TruncateAt.END
            gravity = Gravity.CENTER_VERTICAL
            background = kit.ripple(0, kit.radii(16f, 16f))
            setOnClickListener { promptLink(item, row, row.kind) { refresh() } }
        }, LinearLayout.LayoutParams(0, kit.dp(56), 1f))
        line.addView(iconButton("↑", "Move up") { if (i > 0) { item.links.add(i - 1, item.links.removeAt(i)); refresh() } }, LinearLayout.LayoutParams(kit.dp(44), kit.dp(48)))
        line.addView(iconButton("↓", "Move down") { if (i < item.links.size - 1) { item.links.add(i + 1, item.links.removeAt(i)); refresh() } }, LinearLayout.LayoutParams(kit.dp(44), kit.dp(48)))
        line.addView(iconButton("✕", "Remove") { item.links.removeAt(i); refresh() }, LinearLayout.LayoutParams(kit.dp(44), kit.dp(48)))
        rows += line
    }
    if (item.links.isEmpty()) rows += kit.tv(15f, kit.muted).apply {
        text = context.getString(R.string.links_empty)
        gravity = Gravity.CENTER_VERTICAL
        minHeight = kit.dp(56)
        setPadding(kit.dp(16), 0, kit.dp(16), 0)
    }
    kit.group(box, rows)

    box.addView(kit.sectionLabel(context.getString(R.string.sheet_add)))
    kit.group(box, listOf(
        kit.actionRow(context.getString(R.string.links_add_app)) {
            viewModel.pendingTarget = intArrayOf(-2, 0, 0)
            viewModel.pendingLinksAt = floatArrayOf(item.page.toFloat(), item.x, item.y)
            sheet.dismiss()
            cb.pickApp(Constants.FLAG_PICK_GRID)
        },
        kit.actionRow(context.getString(R.string.links_add_url)) { promptLink(item, null, "url") { refresh() } },
    ))

    box.addView(kit.sectionLabel(context.getString(R.string.sheet_look)))
    val sizes = intArrayOf(14, 18, 22, 28, 34)
    val heights = intArrayOf(100, 120, 140, 160, 200, 250)
    val pads = intArrayOf(0, 2, 5, 8, 12, 16, 24)
    val aligns = context.resources.getStringArray(R.array.links_alignments)
    kit.group(box, listOf(
        kit.stepperRow(context.getString(R.string.links_text_size_title), { item.textSp }, { v -> item.textSp = v }, 10, 48, 2),
        kit.stepperRow(context.getString(R.string.links_line_height_title), { item.lineHeight }, { v -> item.lineHeight = v }, 80, 300, 10),
        kit.stepperRow(context.getString(R.string.links_padding_title), { item.pad }, { v -> item.pad = v }, 0, 32, 1),
        kit.segmentedRow(context.getString(R.string.links_align_title), aligns.toList(), { item.align.coerceIn(0, 2) }, { v -> item.align = v }),
    ))
}

/** Ask for the text (and address or number) of a row, adding it to [item] or renaming [existing]. */
private fun GridHome.promptLink(item: GridItem, existing: LinkRow?, kind: String, done: () -> Unit) {
    val sheet = Sheet(context)
    sheet.title(context.getString(if (existing == null) R.string.links_add_url else R.string.links_label))
    val label = sheet.field(R.string.links_label, existing?.label.orEmpty())
    var target: android.widget.EditText? = null
    if (kind == "url" || kind == "phone") {
        target = sheet.field(if (kind == "url") R.string.links_address else R.string.links_number, existing?.target.orEmpty())
        target.inputType = if (kind == "url") android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_VARIATION_URI
        else android.text.InputType.TYPE_CLASS_PHONE
    }
    sheet.buttons(context.getString(R.string.links_save), {
        var addr = target?.text?.toString()?.trim().orEmpty()
        if (kind == "url" && addr.isNotEmpty() && !addr.contains(":")) addr = "https://$addr"
        var text = label.text.toString().trim()
        if (text.isEmpty()) text = if (kind == "app" || kind == "shortcut") existing?.label.orEmpty() else addr
        if (kind != "app" && kind != "shortcut" && addr.isEmpty()) return@buttons
        if (text.isEmpty()) return@buttons
        if (existing != null) {
            existing.label = text
            if (target != null) existing.target = addr
        } else {
            item.links.add(LinkRow(kind, text, target = addr))
        }
        done()
    }, context.getString(R.string.grid_cancel))
    sheet.show()
    label.showKeyboard()
}
