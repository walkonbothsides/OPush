package com.coloros.mcs;

import static org.junit.Assert.*;

import android.content.Context;
import android.view.ContextThemeWrapper;
import android.widget.CompoundButton;
import com.google.android.material.materialswitch.MaterialSwitch;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 33)
public class MaterialSwitchTest {
    private ReleaseUi ui() {
        Context context = new ContextThemeWrapper(RuntimeEnvironment.getApplication(),
                R.style.Theme_OPlusPush);
        return new ReleaseUi(context);
    }

    @Test @Config(qualifiers = "notnight")
    public void lightSwitchIsMaterialThreeAndPreservesState() {
        var ui = ui();
        MaterialSwitch control = ui.switchControl(true, true);
        assertTrue(control.isChecked());
        assertTrue(control.isEnabled());
        assertNotNull(control.getThumbDrawable());
        assertNotNull(control.getTrackDrawable());
        assertSame(MaterialSwitch.class, control.getClass());
    }

    @Test @Config(qualifiers = "night")
    public void darkDisabledSwitchKeepsCheckedStateButCannotBeToggled() {
        var ui = ui();
        MaterialSwitch control = ui.switchControl(true, false);
        assertTrue(control.isChecked());
        assertFalse(control.isEnabled());
        assertTrue(control.isChecked());
        assertEquals(.65f, control.getAlpha(), .001f);
    }

    @Test public void programmaticSwitchUpdateDoesNotPerformClick() {
        var ui = ui();
        var control = ui.switchControl(false, true);
        int[] changes = {0};
        control.setOnCheckedChangeListener((button, value) -> changes[0]++);
        control.setChecked(true);
        assertEquals(1, changes[0]);
        assertTrue(control.isChecked());
    }

    @Test public void clickingSwitchAndRowEachChangesStateOnce() {
        var ui = ui();
        int[] changes = {0};
        var row = ui.switchSettingRow("触觉开关", "", false, true,
                (button, checked) -> changes[0]++);
        var toggle = (MaterialSwitch) ((android.widget.LinearLayout) row).getChildAt(1);
        assertTrue(toggle.performClick());
        assertEquals(1, changes[0]);
        assertTrue(row.performClick());
        assertEquals(2, changes[0]);
    }

    @Test
    public void rowClickPropagatesOnlyOneMaterialSwitchChange() {
        var ui = ui();
        int[] changes = {0};
        var row = ui.switchSettingRow("测试通知", "按需启动", false, true,
                (button, enabled) -> {
                    assertTrue(button instanceof MaterialSwitch);
                    changes[0]++;
                    assertTrue(enabled);
                });
        assertTrue(row.performClick());
        assertEquals(1, changes[0]);
    }

    @Test public void optionalSwitchRowCanRequireToggleItself() {
        var ui = ui();
        int[] changes = {0};
        var row = ui.switchSettingRow("危险开关", "只能操作右侧开关", false, true, false,
                (button, enabled) -> changes[0]++);
        var toggle = (MaterialSwitch) ((android.widget.LinearLayout) row).getChildAt(1);
        assertFalse(row.isClickable());
        assertFalse(row.performClick());
        assertEquals(0, changes[0]);
        assertTrue(toggle.performClick());
        assertEquals(1, changes[0]);
    }
}
