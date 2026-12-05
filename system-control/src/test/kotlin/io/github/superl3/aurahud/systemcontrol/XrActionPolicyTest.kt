package io.github.superl3.aurahud.systemcontrol

import org.junit.Assert.*
import org.junit.Test

class XrActionPolicyTest {
    private val fp = XrActionPolicy.INSPECTED_FINGERPRINT
    @Test fun recenterIsBuildBoundAndLabelChecked() {
        val binding = checkNotNull(XrActionPolicy.binding(XrSystemAction.RECENTER, fp))
        assertEquals(21, binding.id)
        assertNull(XrActionPolicy.binding(XrSystemAction.RECENTER, "$fp-other"))
        assertTrue(XrActionPolicy.matches(binding, listOf(SystemActionDescriptor(21, "Recenter")), "Recenter"))
        assertFalse(XrActionPolicy.matches(binding, listOf(SystemActionDescriptor(21, "Menu")), "Recenter"))
        assertFalse(XrActionPolicy.matches(binding, listOf(SystemActionDescriptor(21, "Recenter")), null))
        assertFalse(XrActionPolicy.matches(binding, listOf(SystemActionDescriptor(21, "Recenter"),
            SystemActionDescriptor(21, "Menu")), "Recenter"))
        assertFalse(XrActionPolicy.matches(binding, emptyList(), "Recenter"))
    }

    @Test fun localizedLabelsAndAllAppsAreMatchedWithoutEnglishGuessing() {
        val binding = checkNotNull(XrActionPolicy.binding(XrSystemAction.LAUNCHER, fp))
        assertEquals(14, binding.id)
        assertNull(XrActionPolicy.binding(XrSystemAction.LAUNCHER, "unknown"))
        assertTrue(XrActionPolicy.matches(binding, listOf(SystemActionDescriptor(14, "Alle Apps")), "Alle Apps"))
        assertFalse(XrActionPolicy.matches(binding, listOf(SystemActionDescriptor(14, "Alle Apps")), "All apps"))
    }

    @Test fun standardQuickSettingsMustBeAdvertised() {
        val binding = checkNotNull(XrActionPolicy.binding(XrSystemAction.QUICK_SETTINGS, "unknown"))
        assertEquals(5, binding.id)
        assertTrue(XrActionPolicy.matches(binding, listOf(SystemActionDescriptor(5, "Quick Settings")), null))
        assertFalse(XrActionPolicy.matches(binding, listOf(SystemActionDescriptor(14, "All apps")), null))
    }
}
