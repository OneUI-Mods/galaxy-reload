package net.ryuya_dev.galaxyreload

import android.content.Context
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.edit
import com.google.android.material.color.DynamicColors
import com.google.android.material.materialswitch.MaterialSwitch

private fun uiPreferences(context: Context) =
    context.getSharedPreferences("app_ui", Context.MODE_PRIVATE)

internal fun isMaterialYouSupported() = DynamicColors.isDynamicColorAvailable()

internal fun isMaterialYouEnabled(context: Context) =
    uiPreferences(context).getBoolean("dynamic", true)

internal fun setMaterialYouEnabled(context: Context, enabled: Boolean) {
    uiPreferences(context).edit { putBoolean("dynamic", enabled) }
}

internal fun AppCompatActivity.addMaterialYouCard(parent: LinearLayout) {
    val card = layoutInflater.inflate(R.layout.material_you_card, parent, false)
    val toggle = card.findViewById<MaterialSwitch>(R.id.material_you_switch)
    val supported = isMaterialYouSupported()
    toggle.isEnabled = supported
    toggle.isChecked = supported && isMaterialYouEnabled(this)
    if (supported) {
        card.findViewById<View>(R.id.material_you_row).setOnClickListener { toggle.toggle() }
        toggle.setOnCheckedChangeListener { _, checked ->
            setMaterialYouEnabled(this, checked)
            recreate()
        }
    } else {
        card.findViewById<TextView>(R.id.material_you_note).setText(R.string.material_you_unavailable)
    }
    parent.addView(card)
}
