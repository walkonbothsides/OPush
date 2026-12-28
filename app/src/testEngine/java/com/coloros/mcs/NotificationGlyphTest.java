package com.coloros.mcs;

import static org.junit.Assert.*;
import android.graphics.Bitmap;
import android.graphics.Color;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 33)
public class NotificationGlyphTest {
    @Test @org.robolectric.annotation.GraphicsMode(org.robolectric.annotation.GraphicsMode.Mode.NATIVE)
    public void applicationNotificationResourceIsAnOriginalFallbackNotACatalogHit() {
        var c = RuntimeEnvironment.getApplication();
        NotificationIconCatalog.setMode(c, NotificationIconCatalog.Mode.ANIP);
        var result = NotificationGlyph.resolve(c, c.getPackageName(), app -> null);
        assertEquals("catalog_miss", result.source());
        assertNull(result.bitmap());
        assertNotNull(NotificationGlyph.original(c, c.getPackageName()).loadDrawable(c));
        NotificationIconCatalog.setMode(c, NotificationIconCatalog.Mode.APPLICATION);
        var application = NotificationGlyph.resolve(c, c.getPackageName(), app -> {
            throw new AssertionError("Application mode must not query ANIP");
        });
        assertEquals("application_notification", application.source());
        assertNotNull(application.bitmap());
        var missing = NotificationGlyph.resolve(c, "synthetic.missing", app -> null);
        assertEquals("application_missing", missing.source());
        assertNull(missing.bitmap());
    }

    @Test public void acceptsTintableMaskButRejectsEmptyOpaqueAndMulticolorLauncherLikeImages() {
        Bitmap bitmap = Bitmap.createBitmap(16, 16, Bitmap.Config.ARGB_8888);
        assertFalse(NotificationGlyph.mask(bitmap));
        bitmap.eraseColor(Color.BLUE); assertFalse(NotificationGlyph.mask(bitmap));
        bitmap.eraseColor(Color.TRANSPARENT);
        for (int x = 4; x < 12; x++) for (int y = 4; y < 12; y++) bitmap.setPixel(x, y, Color.WHITE);
        assertTrue(NotificationGlyph.mask(bitmap));
        bitmap.setPixel(8, 8, Color.RED); assertFalse(NotificationGlyph.mask(bitmap));
    }

    @Test @org.robolectric.annotation.GraphicsMode(org.robolectric.annotation.GraphicsMode.Mode.NATIVE)
    public void launcherFallbackExtractsAnAppSpecificWhiteSilhouetteInsteadOfAChatBubble() {
        Bitmap launcher = Bitmap.createBitmap(96, 96, Bitmap.Config.ARGB_8888);
        launcher.eraseColor(Color.WHITE);
        for (int y = 25; y < 75; y++) for (int x = 30; x < 66; x++)
            launcher.setPixel(x, y, Color.BLACK);
        Bitmap silhouette = NotificationGlyph.launcherMask(launcher);
        assertNotNull(silhouette);
        assertEquals(0, Color.alpha(silhouette.getPixel(8, 8)));
        assertEquals(Color.WHITE, silhouette.getPixel(48, 48));
        launcher.eraseColor(Color.BLUE);
        assertNull(NotificationGlyph.launcherMask(launcher));
    }

    @Test public void replacementUsesOnlyThePackageRuleAndColorRequiresBothOptIns() {
        var c = RuntimeEnvironment.getApplication();
        var bitmap = Bitmap.createBitmap(16, 16, Bitmap.Config.ARGB_8888);
        bitmap.setPixel(8, 8, Color.WHITE);
        var lookups = new java.util.ArrayList<String>();
        java.util.function.Function<String, NotificationIconCatalog.Icon> rules = app -> {
            lookups.add(app);
            return app.equals("synthetic.match") ? new NotificationIconCatalog.Icon(bitmap, Color.RED) : null;
        };
        NotificationIconCatalog.setColorizeEnabled(c, true);
        var disabled = NotificationGlyph.resolve(c, "synthetic.match", rules);
        assertEquals("disabled", disabled.source()); assertNull(disabled.bitmap());
        assertNull(disabled.color()); assertTrue(lookups.isEmpty());
        NotificationIconCatalog.setMode(c, NotificationIconCatalog.Mode.ANIP);
        var miss = NotificationGlyph.resolve(c, "synthetic.miss", rules);
        assertEquals("catalog_miss", miss.source()); assertNull(miss.bitmap()); assertNull(miss.color());
        NotificationIconCatalog.setColorizeEnabled(c, false);
        var plain = NotificationGlyph.resolve(c, "synthetic.match", rules);
        assertSame(bitmap, plain.bitmap()); assertNull(plain.color());
        NotificationIconCatalog.setColorizeEnabled(c, true);
        var colored = NotificationGlyph.resolve(c, "synthetic.match", rules);
        assertEquals("anip", colored.source()); assertEquals(Integer.valueOf(Color.RED), colored.color());
        var noColor = NotificationGlyph.resolve(c, "synthetic.match",
                app -> new NotificationIconCatalog.Icon(bitmap, null));
        assertSame(bitmap, noColor.bitmap()); assertNull(noColor.color());
        assertEquals(java.util.List.of("synthetic.miss", "synthetic.match", "synthetic.match"), lookups);
    }

    @Test public void modeReadsLegacySettingUntilUserChoosesAnExplicitMode() {
        var c = RuntimeEnvironment.getApplication();
        var state = c.getSharedPreferences(NotificationIconCatalog.SETTINGS, 0);
        assertEquals(NotificationIconCatalog.Mode.ORIGINAL, NotificationIconCatalog.mode(c));
        state.edit().putBoolean(NotificationIconCatalog.CUSTOM_ICONS, true).commit();
        assertEquals(NotificationIconCatalog.Mode.ANIP, NotificationIconCatalog.mode(c));
        state.edit().putBoolean(NotificationIconCatalog.CUSTOM_ICONS, false).commit();
        assertEquals(NotificationIconCatalog.Mode.ORIGINAL, NotificationIconCatalog.mode(c));
        NotificationIconCatalog.setMode(c, NotificationIconCatalog.Mode.APPLICATION);
        state.edit().putBoolean(NotificationIconCatalog.CUSTOM_ICONS, true).commit();
        assertEquals(NotificationIconCatalog.Mode.APPLICATION, NotificationIconCatalog.mode(c));
        state.edit().putString("mode", "invalid").commit();
        assertEquals(NotificationIconCatalog.Mode.ANIP, NotificationIconCatalog.mode(c));
    }
}
