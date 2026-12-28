package com.coloros.mcs;

import static org.junit.Assert.*;
import android.animation.ValueAnimator;
import android.provider.Settings;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ScrollView;
import org.junit.Rule;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.GraphicsMode;
import org.robolectric.util.ReflectionHelpers;

/** Actual primary shell geometry, not timing assumptions about the old View implementation. */
@RunWith(RobolectricTestRunner.class)
@Config(sdk=35,qualifiers="zh-rCN-w320dp-h568dp-notnight")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
public class ClassicPrimaryMotionTest {
    // These legacy layout and motion assertions exercise the explicitly selected Classic style.
    @org.junit.Before public void selectClassicStyle() {
        ReleaseAppearance.setStyle(org.robolectric.RuntimeEnvironment.getApplication(), ReleaseAppearance.Style.CLASSIC);
    }

    @Rule public final RealComposeClock compose=new RealComposeClock();
    private static ScrollView page(ReleaseActivity a){return ReflectionHelpers.getField(a,"scroll");}
    private static View header(ReleaseActivity a){return ReflectionHelpers.getField(a,"header");}
    private static ValueAnimator animator(ReleaseActivity a){return ReflectionHelpers.getField(a,"classicPageClock");}
    private static void select(ReleaseActivity a,int tab){
        ReflectionHelpers.callInstanceMethod(a,"switchTab",ReflectionHelpers.ClassParameter.from(int.class,tab));
    }
    private void drawBoundary(ReleaseActivity a){
        var root=a.getWindow().getDecorView();
        int w=root.getWidth(),h=root.getHeight();
        assertTrue(w>0 && h>0);
        root.measure(View.MeasureSpec.makeMeasureSpec(w,View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(h,View.MeasureSpec.EXACTLY));
        root.layout(0,0,w,h);
        ReflectionHelpers.callInstanceMethod(root.getViewTreeObserver(),"dispatchOnPreDraw");
    }
    @Test public void regularAndInterruptedTabMotionKeepsTitleBodyTogetherAndLatestDestination(){
        var controller=Robolectric.buildActivity(ReleaseActivity.class);
        var a=controller.get();
        a.getPreferences(0).edit().putInt("release_console_tab",0).commit();
        Settings.Global.putFloat(a.getContentResolver(),Settings.Global.ANIMATOR_DURATION_SCALE,1f);
        controller.setup();
        try{
            compose.awaitComposition();
            var status=page(a);var statusTitle=header(a);
            select(a,3);drawBoundary(a);
            var setting=page(a);var settingTitle=header(a);
            var clock=animator(a);assertNotNull(clock);
            assertEquals(ReleaseUi.MOTION_NAVIGATION_MS,clock.getDuration());
            clock.setCurrentPlayTime(100);
            assertTrue(setting.getAlpha()>0 && setting.getAlpha()<1);
            assertEquals(setting.getAlpha(),settingTitle.getAlpha(),.001f);
            assertEquals(setting.getTranslationX(),settingTitle.getTranslationX(),.001f);
            assertEquals(status.getAlpha(),statusTitle.getAlpha(),.001f);
            float alpha=status.getAlpha(),x=status.getTranslationX();
            select(a,0);
            assertEquals(alpha,page(a).getAlpha(),.001f);
            assertEquals(x,page(a).getTranslationX(),.001f);
            assertEquals(alpha,header(a).getAlpha(),.001f);
            drawBoundary(a);animator(a).setCurrentPlayTime(70);
            select(a,2);drawBoundary(a);var latest=animator(a);assertNotNull(latest);
            latest.end();compose.awaitComposition();
            assertEquals(1f,page(a).getAlpha(),.001f);assertEquals(0f,page(a).getTranslationX(),.001f);
            assertEquals(1f,header(a).getAlpha(),.001f);
            ViewGroup body=ReflectionHelpers.getField(a,"body");
            assertEquals(2,body.getChildCount()); // one active ScrollView and persistent dock
            assertEquals(2,(int)ReflectionHelpers.<Integer>getField(a,"selectedTab"));
            assertTrue(ConsoleSemantics.has(a.getWindow().getDecorView(),"运行日志"));
        }finally{controller.pause().stop().destroy();}
    }
    @Test public void classicPrimaryScrollSlotsRestoreOnReturn(){
        var controller=Robolectric.buildActivity(ReleaseActivity.class);
        var a=controller.get();a.getPreferences(0).edit().putInt("release_console_tab",3).commit();
        Settings.Global.putFloat(a.getContentResolver(),Settings.Global.ANIMATOR_DURATION_SCALE,0f);
        controller.setup();
        try{
            compose.awaitComposition();
            drawBoundary(a);
            // In a compact window, actual Settings content is taller than the viewport.
            page(a).scrollTo(0,200);
            int saved=page(a).getScrollY();assertTrue("Scrollable settings fixture",saved>0);
            select(a,0);compose.awaitComposition();drawBoundary(a);
            assertEquals(saved,ReflectionHelpers.<int[]>getField(a,"primaryTabScroll")[3]);
            select(a,3);compose.awaitComposition();drawBoundary(a);
            assertEquals(saved,page(a).getScrollY());
            assertEquals(1f,page(a).getAlpha(),.001f);
            assertEquals(0f,page(a).getTranslationX(),.001f);
        }finally{controller.pause().stop().destroy();Settings.Global.putFloat(a.getContentResolver(),Settings.Global.ANIMATOR_DURATION_SCALE,1f);}
    }
}