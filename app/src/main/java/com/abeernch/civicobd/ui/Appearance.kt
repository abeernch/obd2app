package com.abeernch.civicobd.ui

import com.abeernch.civicobd.core.AppSettings

/** Applies the saved appearance to the live theme objects. Cheap, so it can run on every change. */
object Appearance {

    fun mode(s: AppSettings) = Mode.entries.firstOrNull { it.name == s.mode } ?: Mode.Dark
    fun size(s: AppSettings) = TextSize.entries.firstOrNull { it.name == s.textSize } ?: TextSize.Standard
    fun accent(s: AppSettings) = Accent.entries.firstOrNull { it.name == s.accent } ?: Accent.Gold
    fun face(s: AppSettings) = Face.entries.firstOrNull { it.name == s.face } ?: Face.Saira

    /** True when the screens should be dark, given the phone's own setting. */
    fun isDark(s: AppSettings, systemDark: Boolean) = when (mode(s)) {
        Mode.Auto -> systemDark
        Mode.Dark -> true
        Mode.Light -> false
    }

    /** Once, on the first start of the redesigned version: switch to its typeface and gold accent. */
    fun upgradeOnce(s: AppSettings) {
        if (s.designVersion >= 2) return
        s.face = Face.Saira.name
        s.accent = Accent.Gold.name
        s.designVersion = 2
    }

    fun apply(s: AppSettings, systemDark: Boolean) {
        Type.scale = size(s).scale
        // The looks are Pro: free users get Night (the saved choice comes back with Pro). Text size stays free.
        if (!com.abeernch.civicobd.core.Pro.active) {
            Palette.apply(true, Preset.Night.accent)
            Fonts.face = Preset.Night.face
            return
        }
        Palette.apply(isDark(s, systemDark), accent(s))
        Fonts.face = face(s)
    }

    fun applyPreset(s: AppSettings, p: Preset) {
        s.mode = p.mode.name
        s.textSize = p.size.name
        s.accent = p.accent.name
        s.face = p.face.name
    }
}
