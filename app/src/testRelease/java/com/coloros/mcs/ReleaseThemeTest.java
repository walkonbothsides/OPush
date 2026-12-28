package com.coloros.mcs;

import static org.junit.Assert.*;
import android.content.res.Configuration;
import android.graphics.Color;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 33)
public class ReleaseThemeTest {
    @Test @Config(qualifiers = "notnight") public void lightThemeUsesBrightStoneAndDarkText() {
        var context = RuntimeEnvironment.getApplication();
        var ui = new ReleaseUi(context);
        assertEquals(Configuration.UI_MODE_NIGHT_NO,
                context.getResources().getConfiguration().uiMode & Configuration.UI_MODE_NIGHT_MASK);
        assertTrue(Color.luminance(ui.GROUND_SOFT) > .8);
        assertTrue(Color.luminance(ui.INK) < .1);
        assertEquals(ui.SURFACE, ui.button("主操作", true).getCurrentTextColor());
        assertTrue(ui.card() instanceof ReleaseStoneLayout);
    }

    @Test @Config(qualifiers = "notnight") public void lightGhostButtonKeepsCleanVisibleOutline() {
        var ui = new ReleaseUi(RuntimeEnvironment.getApplication());
        var secondary = ui.button("重启服务", false);
        assertEquals(0f, secondary.getElevation(), 0f);
        assertTrue(secondary.getBackground() instanceof android.graphics.drawable.GradientDrawable);
        assertEquals(ui.STONE_TOP, backgroundFill(secondary));
        assertEquals(255, Color.alpha(ui.GHOST_OUTLINE));
        assertNotEquals(ui.STONE_TOP, ui.GHOST_OUTLINE);
        assertEquals(ui.GHOST_OUTLINE, ui.context.getColor(R.color.opush_ghost_outline));
        assertEquals(ui.INK, secondary.getCurrentTextColor());
        assertTrue(ui.button("立即心跳", true).getElevation() > 0f);
    }

    @Test @Config(qualifiers = "night") public void darkGhostButtonKeepsCleanVisibleOutline() {
        var ui = new ReleaseUi(RuntimeEnvironment.getApplication());
        var secondary = ui.button("重启服务", false);
        assertEquals(0f, secondary.getElevation(), 0f);
        assertTrue(secondary.getBackground() instanceof android.graphics.drawable.GradientDrawable);
        assertEquals(ui.STONE_TOP, backgroundFill(secondary));
        assertEquals(255, Color.alpha(ui.GHOST_OUTLINE));
        assertNotEquals(ui.STONE_TOP, ui.GHOST_OUTLINE);
    }

    private static int backgroundFill(android.view.View button) {
        var drawable = (android.graphics.drawable.GradientDrawable) button.getBackground();
        return drawable.getColor().getDefaultColor();
    }

    @Test public void editButtonHasLeadingIconAndRightAlignedText() {
        var ui = new ReleaseUi(RuntimeEnvironment.getApplication());
        var button = ui.editButton("编辑");
        assertNotNull(button.getCompoundDrawablesRelative()[0]);
        assertNull(button.getCompoundDrawablesRelative()[2]);
        assertEquals(android.view.Gravity.CENTER_VERTICAL | android.view.Gravity.END,
                button.getGravity());
        assertEquals(0, button.getMinWidth());
    }

    @Test @Config(qualifiers = "notnight") public void lightSwitchUsesInkWhenChecked() {
        var ui = new ReleaseUi(RuntimeEnvironment.getApplication());
        assertEquals(ui.SURFACE, ui.switchThumbColors().getColorForState(
                new int[]{android.R.attr.state_enabled}, 0));
        assertEquals(ui.INK, ui.switchTrackColors().getColorForState(
                new int[]{android.R.attr.state_enabled, android.R.attr.state_checked}, 0));
    }

    @Test @Config(qualifiers = "night") public void darkSwitchOffThumbContrastsWithTrack() {
        var ui = new ReleaseUi(RuntimeEnvironment.getApplication());
        int offThumb = ui.switchThumbColors().getColorForState(
                new int[]{android.R.attr.state_enabled}, 0);
        int offTrack = ui.switchTrackColors().getColorForState(
                new int[]{android.R.attr.state_enabled}, 0);
        assertTrue(Color.luminance(offThumb) - Color.luminance(offTrack) > .4);
        var chip = ui.segmentedButton("全部", true);
        assertEquals(ui.INK, backgroundFill(chip));
        assertEquals(ui.SURFACE, chip.getCurrentTextColor());
        assertEquals(ui.ACCENT, ui.switchTrackColors().getColorForState(
                new int[]{android.R.attr.state_enabled, android.R.attr.state_checked}, 0));
    }

    @Test @Config(qualifiers = "night") public void darkThemeUsesDarkStoneAndLightText() {
        var context = RuntimeEnvironment.getApplication();
        var ui = new ReleaseUi(context);
        assertEquals(Configuration.UI_MODE_NIGHT_YES,
                context.getResources().getConfiguration().uiMode & Configuration.UI_MODE_NIGHT_MASK);
        assertTrue(Color.luminance(ui.GROUND_SOFT) < .03);
        assertTrue(Color.luminance(ui.STONE_TOP) < .04);
        assertTrue(Color.luminance(ui.INK) > .85);
        assertTrue(Color.luminance(ui.MUTED) > .3);
        assertEquals(ui.SURFACE, ui.button("主操作", true).getCurrentTextColor());
        assertNotEquals(ui.INK, ui.SURFACE);
        assertTrue(ui.card() instanceof ReleaseStoneLayout);
    }
}
