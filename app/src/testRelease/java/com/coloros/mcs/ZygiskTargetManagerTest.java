package com.coloros.mcs;

import static org.junit.Assert.*;

import org.junit.Test;

public class ZygiskTargetManagerTest {
    @Test public void switchingModelPreservesTargetAndProcessRules() {
        String rules = "spoof=on\ncom.example.chat\n-com.example.skip\n# keep\n";
        assertEquals(ZygiskTargetManager.Model.ONEPLUS, ZygiskTargetManager.parseModel(rules));
        String selected = ZygiskTargetManager.withModel("profile=oplus\r\n" + rules,
                ZygiskTargetManager.Model.FIND_N6);
        assertEquals("profile=find_n6\n" + rules, selected);
        assertEquals(ZygiskTargetManager.Model.FIND_N6,
                ZygiskTargetManager.parseStatus(selected, "com.example.chat").model());
        assertEquals("profile=oplus\n" + rules,
                ZygiskTargetManager.withModel(selected, ZygiskTargetManager.Model.ONEPLUS));
    }

    @Test public void rootCheckRequiresUidZeroAndDoesNotReadModuleConfig() {
        assertEquals(ZygiskTargetManager.RootAccess.GRANTED, ZygiskTargetManager.checkRootAccess(script -> {
            assertEquals("/system/bin/id -u", script);
            return "0\n";
        }));
        assertEquals(ZygiskTargetManager.RootAccess.DENIED,
                ZygiskTargetManager.checkRootAccess(script -> "2000"));
        assertEquals(ZygiskTargetManager.RootAccess.UNAVAILABLE,
                ZygiskTargetManager.checkRootAccess(script -> ""));
        assertEquals(ZygiskTargetManager.RootAccess.DENIED, ZygiskTargetManager.checkRootAccess(script -> {
            throw ZygiskTargetManager.failureForExit(1, "permission denied");
        }));
        assertEquals(ZygiskTargetManager.RootAccess.TIMEOUT, ZygiskTargetManager.checkRootAccess(script -> {
            throw new ZygiskTargetManager.Failure("ROOT_TIMEOUT", "");
        }));
    }

    private static final String CONFIG = "# custom settings\nprofile=oplus\n"
            + "observe=false\nspoof=off\ncom.example.one\ncom.example.two\n"
            + "-com.example.denied\ncom.example.one|com.example.one:remote\n";

    @Test public void enablingTargetPreservesMasterProfileOtherAppsAndProcessRules() {
        String updated = ZygiskTargetManager.changePackageRule(CONFIG, "com.example.denied", true);
        assertTrue(updated.contains("profile=oplus\nobserve=false\nspoof=off"));
        assertTrue(updated.contains("com.example.one\ncom.example.two"));
        assertTrue(updated.contains("com.example.one|com.example.one:remote"));
        assertFalse(updated.contains("-com.example.denied\n"));
        assertEquals(1, updated.split("com.example.denied", -1).length - 1);
        var state = ZygiskTargetManager.parseStatus(updated, "com.example.denied");
        assertTrue(state.available());
        assertTrue(state.selected());
        assertFalse(state.masterEnabled());
    }

    @Test public void disablingExistingTargetAddsExplicitDenyAndCanReenable() {
        String disabled = ZygiskTargetManager.changePackageRule(CONFIG, "com.example.one", false);
        assertFalse(disabled.contains("\ncom.example.one\n"));
        assertTrue(disabled.contains("-com.example.one\n"));
        assertTrue(disabled.contains("com.example.one|com.example.one:remote"));
        assertFalse(ZygiskTargetManager.parseStatus(disabled, "com.example.one").selected());
        String enabled = ZygiskTargetManager.changePackageRule(disabled, "com.example.one", true);
        assertTrue(ZygiskTargetManager.parseStatus(enabled, "com.example.one").selected());
        assertFalse(enabled.contains("-com.example.one\n"));
    }

    @Test public void denyOverridesAllowEvenWhenTheOldConfigContainsBoth() {
        String both = "spoof=on\ncom.example.one\n-com.example.one\n";
        assertFalse(ZygiskTargetManager.parseStatus(both, "com.example.one").selected());
        String clean = ZygiskTargetManager.changePackageRule(both, "com.example.one", true);
        assertTrue(ZygiskTargetManager.parseStatus(clean, "com.example.one").selected());
        assertEquals(1, clean.split("com.example.one", -1).length - 1);
    }

    @Test public void bulkEditorDoesNotClobberSpoofSettingsOrOtherDenyRules() {
        String edited = ZygiskTargetManager.replaceAllowedList(CONFIG,
                "com.example.two\ncom.example.three\ncom.example.two\n");
        assertTrue(edited.contains("profile=oplus\nobserve=false\nspoof=off\n"));
        assertTrue(edited.contains("-com.example.denied\n"));
        assertTrue(edited.contains("com.example.one|com.example.one:remote"));
        assertFalse(edited.contains("\ncom.example.one\n"));
        assertEquals(1, edited.split("com.example.two", -1).length - 1);
        assertTrue(edited.contains("com.example.three\n"));
    }

    @Test public void explicitRuleMarkerIsIdempotentAndPreservesSettings() {
        String marked = ZygiskTargetManager.withExplicitRules(CONFIG);
        assertTrue(marked.startsWith(CONFIG));
        assertTrue(marked.endsWith("rules_explicit=true\n"));
        assertEquals(marked, ZygiskTargetManager.withExplicitRules(marked));
        assertEquals(marked, ZygiskTargetManager.withExplicitRules(
                "RULES_EXPLICIT = false\n" + CONFIG));
        assertTrue(ZygiskTargetManager.parseStatus(marked, "com.example.one").selected());
    }

    @Test public void rejectsInvalidPackageNamesBeforeRootCommands() {
        assertFalse(ZygiskTargetManager.validPackage("com.example.app;reboot"));
        assertFalse(ZygiskTargetManager.validPackage("android"));
        assertFalse(ZygiskTargetManager.validPackage("com.coloros.mcs"));
        assertFalse(ZygiskTargetManager.validPackage("com.example.app|remote"));
        assertThrows(IllegalArgumentException.class, () ->
                ZygiskTargetManager.changePackageRule(CONFIG, "com.example.app;reboot", true));
    }

    @Test public void bulkEditorRejectsMalformedLinesInsteadOfSilentlyRemovingRules() {
        assertThrows(IllegalArgumentException.class, () ->
                ZygiskTargetManager.replaceAllowedList(CONFIG, "com.example.two\nnot a package\n"));
        assertThrows(IllegalArgumentException.class, () ->
                ZygiskTargetManager.validateTargets("com.example.app;reboot"));
        assertThrows(IllegalArgumentException.class, () ->
                ZygiskTargetManager.validateTargets("com.coloros.mcs"));
        String empty = ZygiskTargetManager.replaceAllowedList(CONFIG, " \n\n");
        assertTrue(empty.contains("spoof=off\n"));
        assertTrue(empty.contains("-com.example.denied\n"));
        assertFalse(empty.contains("\ncom.example.one\n"));
    }

    @Test public void mapsRootAndModuleExitCodesToActionableFailures() {
        assertEquals("ROOT_DENIED", ZygiskTargetManager.failureForExit(41, "").code());
        assertEquals("MODULE_MISSING", ZygiskTargetManager.failureForExit(42, "").code());
        assertEquals("MODULE_DISABLED", ZygiskTargetManager.failureForExit(43, "").code());
        assertEquals("CONFIG_MISSING", ZygiskTargetManager.failureForExit(44, "").code());
        assertEquals("ROOT_DENIED",
                ZygiskTargetManager.failureForExit(1, "su: permission denied").code());
        assertEquals("ROOT_COMMAND_FAILED",
                ZygiskTargetManager.failureForExit(1, "unexpected").code());
    }
}
