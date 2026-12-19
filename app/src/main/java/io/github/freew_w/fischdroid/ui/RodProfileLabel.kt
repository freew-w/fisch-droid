package io.github.freew_w.fischdroid.ui

import androidx.annotation.StringRes
import io.github.freew_w.fischdroid.R
import io.github.freew_w.fischdroid.config.RodProfile

/** String resource for a rod profile, shared by the floating menu's drop-down. */
@StringRes
fun rodProfileLabel(profile: RodProfile): Int = when (profile) {
    RodProfile.GENERIC -> R.string.rod_profile_generic
    RodProfile.PINION_ARIA -> R.string.rod_profile_pinion_aria
    RodProfile.RUINOUS_OAUTH -> R.string.rod_profile_ruinous_oath
    RodProfile.BLACK_FAIRY -> R.string.rod_profile_black_fairy
}
