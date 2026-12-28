package com.coloros.mcs;

import static org.junit.Assert.*;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = {33, 35})
public class ReleaseTypefaceTest {
    @Test public void weightsUseSupportedApiAndNeverAccidentallyEnableItalics() {
        var ui = new ReleaseUi(RuntimeEnvironment.getApplication());
        assertFalse(ui.medium.isItalic());
        assertFalse(ui.bold.isItalic());
        assertFalse(ui.monoMedium.isItalic());
        assertEquals(500, ui.medium.getStyle());
        assertEquals(700, ui.bold.getStyle());
        assertEquals(500, ui.monoMedium.getStyle());
    }
}
