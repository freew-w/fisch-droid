package io.github.freew_w.fischdroid.ui

import android.app.Activity
import android.widget.ArrayAdapter
import com.google.android.material.textfield.MaterialAutoCompleteTextView
import io.github.freew_w.fischdroid.R
import io.github.freew_w.fischdroid.config.Config
import io.github.freew_w.fischdroid.config.RodProfile

/** Binds the rod/detector drop-down and reports profile changes to the caller. */
fun bindRodProfileDropdown(activity: Activity, onChanged: () -> Unit) {
    val dropdown = activity.findViewById<MaterialAutoCompleteTextView>(R.id.dropdown_rod_profile)
    val labels = RodProfile.entries.map { activity.getString(rodProfileLabel(it)) }
    dropdown.setAdapter(ArrayAdapter(activity, android.R.layout.simple_list_item_1, labels))
    dropdown.setOnItemClickListener { _, _, position, _ ->
        val profile = RodProfile.entries.getOrNull(position) ?: return@setOnItemClickListener
        if (Config.rodProfile != profile) {
            Config.rodProfile = profile
            onChanged()
        }
    }
}

/** Refreshes the drop-down text from the stored profile, never from the adapter position. */
fun syncRodProfileDropdown(activity: Activity) {
    activity.findViewById<MaterialAutoCompleteTextView>(R.id.dropdown_rod_profile).setText(
        activity.getString(rodProfileLabel(Config.rodProfile)),
        false,
    )
}

private fun rodProfileLabel(profile: RodProfile): Int = when (profile) {
    RodProfile.GENERIC -> R.string.rod_profile_generic
    RodProfile.PINION_ARIA -> R.string.rod_profile_pinion_aria
    RodProfile.RUINOUS_OAUTH -> R.string.rod_profile_ruinous_oath
}
