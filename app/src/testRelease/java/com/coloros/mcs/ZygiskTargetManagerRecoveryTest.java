package com.coloros.mcs;

import static org.junit.Assert.*;

import android.content.Context;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 33)
public class ZygiskTargetManagerRecoveryTest {
    private Context context;

    @Before public void prepare() {
        context = RuntimeEnvironment.getApplication();
        context.getSharedPreferences("zygisk_diagnostic", Context.MODE_PRIVATE)
                .edit().clear().commit();
        context.getSharedPreferences("zygisk_targets", Context.MODE_PRIVATE)
                .edit().clear().commit();
    }

    @Test public void missingConfigIsTreatedAsEmptyAndTheNextWriteRepairsIt() throws Exception {
        var root = new FakeRoot();
        var status = ZygiskTargetManager.status("com.example.client", root);
        assertTrue(status.available());
        assertFalse(status.selected());
        assertTrue(status.masterEnabled());

        assertTrue(ZygiskTargetManager.write(context, "com.example.client", root));
        assertTrue(root.config.contains("profile=oplus"));
        assertTrue(root.config.contains("com.example.client"));
        assertTrue(root.config.contains("rules_explicit=true\n"));
        assertEquals("TARGETS_SAVED", ZygiskTargetManager.lastResult(context).code());
    }

    @Test public void moduleMissingIsReportedInsteadOfClaimingSuccess() {
        ZygiskTargetManager.RootRunner root = script -> {
            if (script.contains("cat ")) return "# config\nspoof=on\n";
            throw new ZygiskTargetManager.Failure("MODULE_MISSING",
                    "未安装 OPush Zygisk 模块");
        };

        assertFalse(ZygiskTargetManager.write(context, "com.example.client", root));
        var last = ZygiskTargetManager.lastResult(context);
        assertEquals("MODULE_MISSING", last.code());
        assertEquals("未安装 OPush Zygisk 模块", last.detail());
        assertEquals("未安装 OPush Zygisk 模块", ZygiskTargetManager.failureForExit(42,"").userMessage());
    }

    @Test public void rootDenialCarriesTheReasonToTheCaller() {
        ZygiskTargetManager.RootRunner root = script -> {
            throw new ZygiskTargetManager.Failure("ROOT_DENIED", "Root 授权被拒绝");
        };

        try {
            ZygiskTargetManager.status("com.example.client", root);
            fail("expected a root failure");
        } catch (ZygiskTargetManager.Failure failure) {
            assertEquals("ROOT_DENIED", failure.code());
            assertEquals("Root 授权被拒绝", failure.userMessage());
        }
    }

    @Test public void installedEditorUsesSameCompatibilityCheckAndDoesNotOverwriteCacheOnFailure() throws Exception {
        var module = new ReleaseSettingsLayoutTest.FakeZygiskModule();
        module.config += "com.example.client\n-com.example.denied\ncom.example.client|com.example.client:remote\n";
        assertEquals(ZygiskTargetManager.Model.ONEPLUS, ZygiskTargetManager.configureModel(null, module));
        assertEquals("com.example.client\n", ZygiskTargetManager.readInstalledTargets(context, module));
        ZygiskTargetManager.writeInstalledTargets(context, "com.example.other", module);
        assertTrue(module.config.contains("com.example.other\n"));
        assertTrue(module.config.contains("rules_explicit=true\n"));
        assertTrue(module.config.contains("-com.example.denied\n"));
        assertTrue(module.config.contains("com.example.client|com.example.client:remote\n"));
        String kept = context.getSharedPreferences("zygisk_targets", 0).getString("value", "");
        String original = module.config;
        int writes = module.writes.get();
        module.failure = "MODULE_MISSING";
        assertThrows(ZygiskTargetManager.Failure.class,
                () -> ZygiskTargetManager.writeInstalledTargets(context, "com.example.different", module));
        assertEquals(kept, context.getSharedPreferences("zygisk_targets", 0).getString("value", ""));
        assertEquals(original, module.config);
        assertEquals(writes, module.writes.get());
        module.failure = null;
        module.config = "profile=unsupported\n";
        assertNull(ZygiskTargetManager.configureModel(null, module));
        assertThrows(ZygiskTargetManager.Failure.class,
                () -> ZygiskTargetManager.readInstalledTargets(context, module));
        assertThrows(ZygiskTargetManager.Failure.class,
                () -> ZygiskTargetManager.writeInstalledTargets(context, "com.example.different", module));
        assertEquals(writes, module.writes.get());
        assertEquals(kept, context.getSharedPreferences("zygisk_targets", 0).getString("value", ""));
    }

    private static final class FakeRoot implements ZygiskTargetManager.RootRunner {
        String config;

        @Override public String run(String script) throws ZygiskTargetManager.Failure {
            if (script.contains("cat ")) {
                if (config == null)
                    throw new ZygiskTargetManager.Failure("CONFIG_MISSING", "missing");
                return config;
            }
            config = "# OPlus Region Zygisk\nprofile=oplus\nobserve=false\nspoof=on\n"
                    + "com.example.client\n";
            if (script.contains("rules_explicit=true")) config += "rules_explicit=true\n";
            return "";
        }
    }
}
