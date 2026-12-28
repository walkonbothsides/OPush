package com.coloros.mcs;

import static org.junit.Assert.*;

import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.view.View;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.GraphicsMode;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 33)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
public class ReleaseStoneLayoutTest {
    private static Object shader(ReleaseStoneLayout view, String name) throws Exception {
        var field = ReleaseStoneLayout.class.getDeclaredField(name);
        field.setAccessible(true);
        return field.get(view);
    }

    @Test public void gradientsAreRebuiltOnResizeOrRestyleButNotEveryDraw() throws Exception {
        var context = RuntimeEnvironment.getApplication();
        var stone = new ReleaseStoneLayout(context);
        stone.measure(View.MeasureSpec.makeMeasureSpec(300, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(160, View.MeasureSpec.EXACTLY));
        stone.layout(0, 0, 300, 160);
        Object fill = shader(stone, "fillShader");
        assertNotNull(fill);
        var bitmap = Bitmap.createBitmap(300, 160, Bitmap.Config.ARGB_8888);
        stone.draw(new Canvas(bitmap));
        stone.draw(new Canvas(bitmap));
        assertSame(fill, shader(stone, "fillShader"));
        stone.configure(22, 0xFF18191F, 0xFF202126, 0x10FFFFFF);
        assertNotSame(fill, shader(stone, "fillShader"));
    }

    @Test @Config(qualifiers = "night")
    public void darkCardFadesDiagonallyAndLevelsOffAtBaseColor() {
        var context = RuntimeEnvironment.getApplication();
        var stone = new ReleaseStoneLayout(context);
        stone.layout(0, 0, 400, 300);
        var image = Bitmap.createBitmap(400, 300, Bitmap.Config.ARGB_8888);
        stone.draw(new Canvas(image));
        assertTrue(android.graphics.Color.red(image.getPixel(40, 90))
                > android.graphics.Color.red(image.getPixel(300, 90)));
        assertTrue(android.graphics.Color.red(image.getPixel(60, 40))
                > android.graphics.Color.red(image.getPixel(60, 250)));
        assertEquals(0xFF212228, image.getPixel(350, 230));
        assertEquals(0x10FFFFFF, context.getColor(R.color.opush_stone_edge));
    }

    @Test @Config(qualifiers = "night")
    public void repeatedDarkDrawsMatchNewCardAcrossExpansionAndCollapse() throws Exception {
        assertStableBackground();
    }

    @Test @Config(qualifiers = "notnight")
    public void repeatedLightDrawsMatchNewCardAcrossExpansionAndCollapse() throws Exception {
        assertStableBackground();
    }

    private void assertStableBackground() throws Exception {
        var context = RuntimeEnvironment.getApplication();
        var stone = new ReleaseStoneLayout(context);
        for (int height : new int[]{160, 320, 160}) {
            stone.layout(0, 0, 300, height);
            var settled = new ReleaseStoneLayout(context);
            settled.layout(0, 0, 300, height);
            var expected = Bitmap.createBitmap(300, height, Bitmap.Config.ARGB_8888);
            settled.onDraw(new Canvas(expected));
            var gradient = shader(stone, "fillShader");
            for (int frame = 0; frame < 3; frame++) {
                var actual = Bitmap.createBitmap(300, height, Bitmap.Config.ARGB_8888);
                stone.onDraw(new Canvas(actual));
                assertTrue("height=" + height + ", frame=" + frame, actual.sameAs(expected));
                assertSame(gradient, shader(stone, "fillShader"));
            }
        }
    }
}
