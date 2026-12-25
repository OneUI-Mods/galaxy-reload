package net.ryuya_dev.galaxyreload

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.text.InputType
import android.util.TypedValue
import android.view.Gravity
import android.view.MenuItem
import android.view.View
import android.view.inputmethod.EditorInfo
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.LinearLayout.LayoutParams
import android.widget.ScrollView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.core.graphics.ColorUtils
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat.Type
import androidx.core.view.isVisible
import androidx.core.widget.doAfterTextChanged
import com.google.android.material.R as M
import com.google.android.material.appbar.MaterialToolbar
import com.google.android.material.button.MaterialButton
import com.google.android.material.button.MaterialButtonToggleGroup
import com.google.android.material.card.MaterialCardView
import com.google.android.material.color.DynamicColors
import com.google.android.material.color.MaterialColors
import com.google.android.material.divider.MaterialDivider
import com.google.android.material.textfield.TextInputEditText
import com.google.android.material.textfield.TextInputLayout
import com.google.android.material.textview.MaterialTextView
import java.io.IOException
import kotlin.math.roundToInt
import org.json.JSONArray
import org.json.JSONException

class LicensesActivity : AppCompatActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        if (isMaterialYouEnabled(this)) DynamicColors.applyToActivityIfAvailable(this)
        super.onCreate(savedInstanceState)
        val id = intent.getStringExtra("library")
        val page = LicensePage(this, detail = id != null)
        if (id == null) page.showCatalog() else page.showDetail(id, savedInstanceState)
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putBoolean("notice", findViewById<MaterialButton>(R.id.license_notice_action)?.isChecked == true)
        super.onSaveInstanceState(outState)
    }
}

internal fun licenseQuery(input: CharSequence?): String = TextCompatibility.strip(input?.toString().orEmpty())

internal data class LicenseEntry(
    val id: String,
    val title: String,
    val license: String,
    val asset: String,
    val version: String = "",
    val notice: String = "",
    val reference: Boolean = false,
) {
    val hasVersion: Boolean get() = !TextCompatibility.isBlank(version)

    fun matches(query: String): Boolean =
        query.isEmpty() || title.contains(query, ignoreCase = true) || id.contains(query, ignoreCase = true) ||
            license.contains(query, ignoreCase = true) || version.contains(query, ignoreCase = true)
}

private class LicensePage(val activity: AppCompatActivity, detail: Boolean) {
    val toolbar = MaterialToolbar(activity)
    val content = column()
    val entries = try {
        readEntries()
    } catch (_: IOException) {
        emptyList()
    } catch (_: JSONException) {
        emptyList()
    }

    init {
        val window = activity.window
        WindowCompat.setDecorFitsSystemWindows(window, false)
        val surface = color(M.attr.colorSurface)
        val frame = FrameLayout(activity).apply { setBackgroundColor(surface) }
        val root = object : LinearLayout(activity) {
            override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
                val width = minOf(MeasureSpec.getSize(widthMeasureSpec), dp(720))
                super.onMeasure(MeasureSpec.makeMeasureSpec(width, MeasureSpec.EXACTLY), heightMeasureSpec)
            }
        }
        root.orientation = LinearLayout.VERTICAL
        toolbar.setBackgroundColor(surface)
        toolbar.setTitleTextColor(color(M.attr.colorOnSurface))
        toolbar.setNavigationIcon(R.drawable.ic_back)
        toolbar.setNavigationIconTint(color(M.attr.colorOnSurface))
        toolbar.setNavigationContentDescription(R.string.legal_back)
        toolbar.setNavigationOnClickListener { activity.finish() }
        toolbar.setTitle(R.string.legal_title)
        root.addView(toolbar, LayoutParams(-1, -2))
        val scroll = ScrollView(activity)
        scroll.id = if (detail) R.id.license_details_scroll else R.id.license_list
        content.setPadding(dp(16), dp(8), dp(16), dp(28))
        scroll.addView(content)
        root.addView(scroll, LayoutParams(-1, 0, 1f))
        frame.addView(root, FrameLayout.LayoutParams(-1, -1, Gravity.CENTER_HORIZONTAL))
        activity.setContentView(frame)
        WindowCompat.getInsetsController(window, frame).apply {
            val light = ColorUtils.calculateLuminance(surface) > 0.5
            isAppearanceLightStatusBars = light
            isAppearanceLightNavigationBars = light
        }
        ViewCompat.setOnApplyWindowInsetsListener(frame) { view, insets ->
            val bars = insets.getInsets(Type.systemBars() or Type.displayCutout() or Type.ime())
            view.setPadding(bars.left, bars.top, bars.right, bars.bottom)
            insets
        }
        ViewCompat.requestApplyInsets(frame)
    }

    fun dp(value: Int) = (value * activity.resources.displayMetrics.density).roundToInt()

    fun color(attr: Int) = MaterialColors.getColor(activity, attr, "Licenses")

    fun column() = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }

    fun label(value: String, style: Int, tone: Int = M.attr.colorOnSurfaceVariant) =
        MaterialTextView(activity).apply {
            setTextAppearance(style)
            setTextColor(color(tone))
            text = value
        }

    fun card(child: View, reader: Boolean = false) = MaterialCardView(activity).apply {
        radius = dp(if (reader) 16 else 20).toFloat()
        cardElevation = 0f
        strokeWidth = if (reader) dp(1) else 0
        strokeColor = color(M.attr.colorOutlineVariant)
        setCardBackgroundColor(color(if (reader) M.attr.colorSurfaceContainerLowest else M.attr.colorSurfaceContainerLow))
        addView(child)
    }

    fun metadata(item: LicenseEntry, detail: Boolean) = LinearLayout(activity).apply {
        gravity = Gravity.CENTER_VERTICAL
        val badge = label(
            item.license,
            M.style.TextAppearance_Material3_LabelSmall,
            if (detail) M.attr.colorOnPrimaryContainer else M.attr.colorOnSecondaryContainer,
        ).apply {
            background = GradientDrawable().apply {
                cornerRadius = dp(999).toFloat()
                setColor(color(if (detail) M.attr.colorPrimaryContainer else M.attr.colorSecondaryContainer))
            }
            setPadding(dp(8), dp(2), dp(8), dp(2))
        }
        addView(badge, LayoutParams(-2, -2))
        if (item.hasVersion) {
            val version = label(item.version, M.style.TextAppearance_Material3_BodySmall)
            addView(version, LayoutParams(0, -2, 1f).apply { marginStart = dp(8) })
            if (item.license.length > 16 || resources.configuration.fontScale > 1.4f) {
                orientation = LinearLayout.VERTICAL
                version.layoutParams = LayoutParams(-2, -2).apply { topMargin = dp(4) }
            }
        }
    }

    fun error() = label(activity.getString(R.string.legal_load_error), M.style.TextAppearance_Material3_BodyMedium)

    fun read(path: String) = activity.assets.open(path).bufferedReader().use { it.readText() }

    private fun readEntries(): List<LicenseEntry> {
        val data = JSONArray(read("legal/libraries.json"))
        return List(data.length()) { index ->
            val item = data.getJSONObject(index)
            val id = item.getString("id")
            LicenseEntry(
                id = id,
                title = when (id) {
                    "project" -> activity.getString(R.string.app_name)
                    "notices" -> activity.getString(R.string.legal_distribution_notices)
                    else -> item.getString("title")
                },
                license = item.getString("license"),
                asset = item.getString("asset"),
                version = if (id == "project") BuildConfig.VERSION_NAME else item.optString("version"),
                notice = item.optString("notice"),
                reference = item.optBoolean("reference"),
            )
        }
    }
}

private fun LicensePage.showCatalog() {
    if (entries.isEmpty()) {
        content.addView(error())
        return
    }
    val summary = label(
        activity.getString(R.string.license_summary, entries.size),
        M.style.TextAppearance_Material3_BodyMedium,
    )
    content.addView(summary, LayoutParams(-1, -2).apply { setMargins(dp(8), dp(4), dp(8), dp(12)) })
    summary.accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
    val search = if (entries.size >= 4) searchField() else null
    val (project, libraries) = entries.partition { it.id == "project" }
    val groups = listOf(
        section(R.string.license_app_section, project),
        section(R.string.license_libraries_section, libraries),
    )
    val empty = label(activity.getString(R.string.legal_no_results), M.style.TextAppearance_Material3_BodyMedium)
    empty.gravity = Gravity.CENTER
    empty.isVisible = false
    content.addView(empty, LayoutParams(-1, -2).apply { topMargin = dp(40) })
    search?.doAfterTextChanged { input ->
        val query = licenseQuery(input)
        val count = groups.sumOf { filter -> filter(query) }
        empty.isVisible = count == 0
        summary.text = if (query.isEmpty()) {
            activity.getString(R.string.license_summary, entries.size)
        } else {
            activity.resources.getQuantityString(R.plurals.license_reader_count, count, count)
        }
    }
}

private fun LicensePage.searchField(): TextInputEditText {
    val field = TextInputLayout(activity).apply {
        hint = activity.getString(R.string.legal_search)
        boxBackgroundMode = TextInputLayout.BOX_BACKGROUND_FILLED
        boxStrokeWidth = 0
        boxStrokeWidthFocused = 0
        boxBackgroundColor = color(M.attr.colorSurfaceContainerHigh)
        val radius = dp(28).toFloat()
        setBoxCornerRadii(radius, radius, radius, radius)
        setStartIconDrawable(R.drawable.ic_search)
        endIconMode = TextInputLayout.END_ICON_CLEAR_TEXT
    }
    val input = TextInputEditText(field.context).apply {
        id = R.id.license_search
        setSingleLine()
        inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_FILTER
        imeOptions = EditorInfo.IME_ACTION_SEARCH or EditorInfo.IME_FLAG_NO_EXTRACT_UI
    }
    field.addView(input, LayoutParams(-1, -2))
    content.addView(field)
    return input
}

private fun LicensePage.section(title: Int, items: List<LicenseEntry>): (String) -> Int {
    val heading = label(
        activity.getString(title),
        M.style.TextAppearance_Material3_TitleSmall,
        androidx.appcompat.R.attr.colorPrimary,
    )
    heading.isAccessibilityHeading = true
    content.addView(heading, LayoutParams(-1, -2).apply { setMargins(dp(16), dp(16), dp(16), dp(8)) })
    val list = column()
    val group = card(list)
    content.addView(group)
    val rows = items.mapIndexed { index, item ->
        val divider = MaterialDivider(activity).apply {
            dividerInsetStart = dp(16)
            dividerInsetEnd = dp(16)
            isVisible = index > 0
        }
        list.addView(divider, LayoutParams(-1, -2))
        val row = libraryRow(item)
        list.addView(row)
        Triple(item, divider, row)
    }
    // 入力のたびにカードを作り直さず、先頭の表示項目の区切り線だけを隠す。
    return { query ->
        var count = 0
        for ((item, divider, row) in rows) {
            val matches = item.matches(query)
            row.isVisible = matches
            divider.isVisible = matches && count > 0
            if (matches) count++
        }
        heading.isVisible = count > 0
        group.isVisible = count > 0
        count
    }
}

private fun LicensePage.libraryRow(item: LicenseEntry) = LinearLayout(activity).apply {
    minimumHeight = dp(64)
    gravity = Gravity.CENTER_VERTICAL
    setPadding(dp(16), dp(12), dp(16), dp(12))
    val ripple = TypedValue()
    activity.theme.resolveAttribute(android.R.attr.selectableItemBackground, ripple, true)
    setBackgroundResource(ripple.resourceId)
    val labels = column()
    labels.addView(label(item.title, M.style.TextAppearance_Material3_TitleMedium, M.attr.colorOnSurface))
    labels.addView(metadata(item, false), LayoutParams(-1, -2).apply { topMargin = dp(4) })
    if (item.reference) {
        labels.addView(label(activity.getString(R.string.legal_reference_only), M.style.TextAppearance_Material3_BodySmall))
    }
    addView(labels, LayoutParams(0, -2, 1f))
    addView(ImageView(activity).apply {
        setImageResource(R.drawable.ic_chevron)
        imageTintList = ColorStateList.valueOf(color(M.attr.colorOnSurfaceVariant))
        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
    }, LayoutParams(dp(20), dp(20)).apply { marginStart = dp(8) })
    isFocusable = true
    setOnClickListener {
        WindowCompat.getInsetsController(activity.window, this).hide(Type.ime())
        activity.currentFocus?.clearFocus()
        activity.startActivity(Intent(activity, LicensesActivity::class.java).putExtra("library", item.id))
    }
}

private fun LicensePage.showDetail(id: String?, state: Bundle?) {
    val item = entries.firstOrNull { it.id == id }
    if (item == null) {
        content.addView(error())
        return
    }
    toolbar.title = item.title
    val meta = column().apply { setPadding(dp(16), dp(16), dp(16), dp(16)) }
    meta.addView(label(item.title, M.style.TextAppearance_Material3_TitleLarge, M.attr.colorOnSurface).apply {
        isAccessibilityHeading = true
    })
    meta.addView(metadata(item, true), LayoutParams(-1, -2).apply { topMargin = dp(8) })
    if (item.id != "project" && item.id != "notices") {
        meta.addView(label(item.id, M.style.TextAppearance_Material3_BodySmall).apply {
            setPadding(0, dp(8), 0, 0)
        })
    }
    if (item.reference) {
        meta.addView(label(activity.getString(R.string.legal_reference_only), M.style.TextAppearance_Material3_BodySmall))
    }
    content.addView(card(meta))

    val body = label("", M.style.TextAppearance_Material3_BodyMedium, M.attr.colorOnSurface).apply {
        this.id = R.id.license_text
        setTextIsSelectable(true)
        textSize = 14f
        setLineSpacing(dp(4).toFloat(), 1f)
        setPadding(dp(16), dp(16), dp(16), dp(16))
    }
    val copy = toolbar.menu.add(android.R.string.copy).apply {
        setIcon(R.drawable.ic_license_copy)
        iconTintList = ColorStateList.valueOf(color(M.attr.colorOnSurface))
        setShowAsAction(MenuItem.SHOW_AS_ACTION_ALWAYS)
        setOnMenuItemClickListener {
            val clipboard = activity.getSystemService(ClipboardManager::class.java)
            clipboard.setPrimaryClip(ClipData.newPlainText(item.title, body.text.toString()))
            Toast.makeText(activity, R.string.license_copied, Toast.LENGTH_SHORT).show()
            true
        }
    }

    fun display(notice: Boolean) {
        val value = try {
            when {
                !notice -> read(item.asset)
                item.notice.startsWith("legal/") -> read(item.notice)
                else -> item.notice
            }
        } catch (_: IOException) {
            null
        }
        copy.isVisible = value != null
        body.text = value ?: activity.getString(R.string.legal_load_error)
    }

    if (!TextCompatibility.isBlank(item.notice)) {
        val actions = activity.layoutInflater.inflate(R.layout.license_actions, content, false) as MaterialButtonToggleGroup
        val notice = state?.getBoolean("notice") == true
        actions.check(if (notice) R.id.license_notice_action else R.id.license_body_action)
        actions.addOnButtonCheckedListener { _, checkedId, checked ->
            if (checked) display(checkedId == R.id.license_notice_action)
        }
        content.addView(actions)
        display(notice)
    } else {
        display(false)
    }
    content.addView(card(body, reader = true), LayoutParams(-1, -2).apply { topMargin = dp(16) })
}
