package com.coloros.mcs;

import static org.junit.Assert.*;
import android.content.res.Configuration;
import android.graphics.Color;
import android.os.Looper;
import android.widget.RadioButton;
import java.time.Duration;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.Shadows;
import org.robolectric.annotation.Config;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 33)
public class ReleaseAppearanceTest {
    @Test public void defaultStyleIsCouiAndExplicitStyleRemainsIndependent() {
        var app = RuntimeEnvironment.getApplication();
        assertEquals(ReleaseAppearance.Style.COUI, ReleaseAppearance.style(app));
        assertEquals(ReleaseAppearance.Mode.SYSTEM, ReleaseAppearance.get(app));
        ReleaseAppearance.setStyle(app, ReleaseAppearance.Style.CLASSIC);
        ReleaseAppearance.set(app, ReleaseAppearance.Mode.DARK);
        assertEquals(ReleaseAppearance.Style.CLASSIC, ReleaseAppearance.style(app));
        assertEquals(ReleaseAppearance.Mode.DARK, ReleaseAppearance.get(app));
        ReleaseAppearance.setStyle(app, ReleaseAppearance.Style.COUI);
        assertEquals(ReleaseAppearance.Style.COUI, ReleaseAppearance.style(app));
        assertEquals(ReleaseAppearance.Mode.DARK, ReleaseAppearance.get(app));
    }

    @Test @Config(qualifiers = "notnight")
    public void defaultFollowsSystemAndSettingDarkAppliesBeforeThemeCreation() {
        var app = RuntimeEnvironment.getApplication();
        assertEquals(ReleaseAppearance.Mode.SYSTEM, ReleaseAppearance.get(app));
        assertSame(app, ReleaseAppearance.apply(app));
        ReleaseAppearance.set(app, ReleaseAppearance.Mode.DARK);
        assertEquals(ReleaseAppearance.Mode.DARK, ReleaseAppearance.get(app));
        var context = ReleaseAppearance.apply(app);
        assertEquals(Configuration.UI_MODE_NIGHT_YES,
                context.getResources().getConfiguration().uiMode & Configuration.UI_MODE_NIGHT_MASK);
        assertTrue(Color.luminance(new ReleaseUi(context).GROUND_SOFT) < .03);
    }

    @Test @Config(qualifiers = "night")
    public void forcedLightOverridesSystemDarkAndSystemModeRestoresFollowing() {
        var app = RuntimeEnvironment.getApplication();
        ReleaseAppearance.set(app, ReleaseAppearance.Mode.LIGHT);
        assertEquals(Configuration.UI_MODE_NIGHT_NO,
                ReleaseAppearance.apply(app).getResources().getConfiguration().uiMode
                        & Configuration.UI_MODE_NIGHT_MASK);
        assertTrue(Color.luminance(new ReleaseUi(ReleaseAppearance.apply(app)).GROUND_SOFT) > .8);
        ReleaseAppearance.set(app, ReleaseAppearance.Mode.SYSTEM);
        assertSame(app, ReleaseAppearance.apply(app));
        assertEquals(Configuration.UI_MODE_NIGHT_YES,
                ReleaseAppearance.apply(app).getResources().getConfiguration().uiMode
                        & Configuration.UI_MODE_NIGHT_MASK);
    }

    @Test public void segmentedControlsUseConcentricCornersAndEqualHeight() {
        var ui = new ReleaseUi(RuntimeEnvironment.getApplication());
        var appearance = ui.appearanceSelector(ReleaseAppearance.Mode.SYSTEM, mode -> {});
        var icons = ui.iconModeSelector(NotificationIconCatalog.Mode.values()[0], mode -> {});
        for (var group : new android.widget.RadioGroup[]{appearance, icons}) {
            var layers = (android.graphics.drawable.LayerDrawable) group.getBackground();
            var track = (android.graphics.drawable.GradientDrawable) layers.getDrawable(0);
            assertEquals(ui.dp(22), track.getCornerRadius(), .01f);
            var pill = (ReleaseUi.SegmentPillDrawable) layers.getDrawable(1);
            assertEquals(ui.dp(18), pill.radius(), .01f);
            assertEquals(ui.dp(4), group.getPaddingLeft());
            assertEquals(ui.dp(4), group.getPaddingTop());
            assertEquals(ui.dp(4), group.getPaddingRight());
            assertEquals(ui.dp(4), group.getPaddingBottom());
            for (int i = 0; i < group.getChildCount(); i++) {
                var child = (RadioButton) group.getChildAt(i);
                var inner = (android.graphics.drawable.GradientDrawable) child.getBackground();
                assertEquals(ui.dp(18), inner.getCornerRadius(), .01f);
                assertEquals(ui.dp(44), child.getLayoutParams().height);
            }
        }
    }

    @Test public void selectorHasThreeExclusiveOptionsAndDispatchesSelection() {
        var context = RuntimeEnvironment.getApplication();
        var chosen = new java.util.ArrayList<ReleaseAppearance.Mode>();
        var group = new ReleaseUi(context).appearanceSelector(ReleaseAppearance.Mode.SYSTEM, chosen::add);
        assertEquals(3, group.getChildCount());
        assertTrue(((RadioButton) group.getChildAt(0)).isChecked());
        ((RadioButton) group.getChildAt(2)).performClick();
        assertEquals(java.util.List.of(ReleaseAppearance.Mode.DARK), chosen);
        assertTrue(((RadioButton) group.getChildAt(2)).isChecked());
        assertFalse(((RadioButton) group.getChildAt(0)).isChecked());
    }

    @Test public void segmentedSelectionSlidesPillInsteadOfCrossFading() {
        var ui = new ReleaseUi(RuntimeEnvironment.getApplication());
        var group = ui.appearanceSelector(ReleaseAppearance.Mode.SYSTEM, mode -> {});
        group.measure(android.view.View.MeasureSpec.makeMeasureSpec(
                        ui.dp(330), android.view.View.MeasureSpec.EXACTLY),
                android.view.View.MeasureSpec.makeMeasureSpec(
                        ui.dp(100), android.view.View.MeasureSpec.AT_MOST));
        group.layout(0, 0, group.getMeasuredWidth(), group.getMeasuredHeight());
        var layers = (android.graphics.drawable.LayerDrawable) group.getBackground();
        var pill = (ReleaseUi.SegmentPillDrawable) layers.getDrawable(1);
        float start = group.getChildAt(0).getLeft();
        assertEquals(start, pill.left(), .5f);

        ((RadioButton) group.getChildAt(2)).performClick();
        Shadows.shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(300));
        assertEquals(group.getChildAt(2).getLeft(), pill.left(), .5f);
        assertEquals(group.getChildAt(2).getRight(), pill.right(), .5f);
        assertTrue(pill.left() > start);
    }
}
