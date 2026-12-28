package com.coloros.mcs;

import static org.junit.Assert.*;
import android.app.Dialog;
import android.content.Context;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.function.Predicate;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;
import org.robolectric.util.ReflectionHelpers;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 33)
public class ReleaseUpdateDialogTest {
    // These legacy layout and motion assertions exercise the explicitly selected Classic style.
    @org.junit.Before public void selectClassicStyle() {
        ReleaseAppearance.setStyle(org.robolectric.RuntimeEnvironment.getApplication(), ReleaseAppearance.Style.CLASSIC);
    }

    @org.junit.Rule public final RealComposeClock compose = new RealComposeClock();
    static final ReleaseUpdate.Update CANDIDATE = new ReleaseUpdate.Update("1.0.15", 10,
            "https://github.com/walkonbothsides/OPush/releases/tag/v1.0.15",
            "https://github.com/walkonbothsides/OPush/releases/download/v1.0.15/OPush-1.0.15.apk",
            "a".repeat(64), "## 更新说明\n\n- 修复推送连接。\n- 改善设置体验。");

    @Test public void actualEntryChecksInPlaceAndOnlyCandidateShowsModalSkipAndLaterDoNotRepeat() {
        var controller = Robolectric.buildActivity(ReleaseActivity.class);
        var activity = controller.get();
        activity.getPreferences(0).edit().putInt("release_console_tab", 3).commit();
        activity.getSharedPreferences("release_updates", 0).edit().clear().commit();
        controller.setup();
        try {
            var executor = new ManualExecutor();
            var backend = new Fixture();
            var coordinator = new ReleaseUpdateCoordinator(backend, (c,f,u,k) -> {
                throw new AssertionError("checking cannot download");
            }, executor);
            var toasts = new ArrayList<String>();
            var updates = installFixture(activity, coordinator, toasts::add);
            View root = activity.getWindow().getDecorView();
            assertTrue(ConsoleSemantics.adjacentInGroup(root,"settings_general","检查更新","关于"));
            assertEquals(0, backend.checks);
            assertNull(modal(updates));
            assertTrue(ConsoleSemantics.click(root,"检查更新"));
            assertTrue(ConsoleSemantics.has(root,"检查更新"));
            assertEquals(ReleaseSettings.Page.HOME, settings(activity).page);
            assertEquals(ReleaseUpdateCoordinator.Phase.CHECKING, coordinator.snapshot().phase());
            compose.awaitComposition();
            assertTrue("Visible row "+ConsoleSemantics.rowSummary(root,"检查更新"),ConsoleSemantics.has(root, "检查更新，检查中…"));
            assertNull(modal(updates));
            assertTrue(ConsoleSemantics.click(root,"检查更新"));
            assertEquals(1, executor.jobs.size());
            executor.runNext();
            updates.refresh();
            var first = modal(updates);
            assertNotNull(first);
            assertTrue(first.isShowing());
            assertEquals("发现新版本", value(updates, "title"));
            assertEquals("v1.0.15", value(updates, "badge"));
            assertTrue(value(updates, "metadata").contains("v" + BuildConfig.VERSION_NAME + " → v1.0.15"));
            assertNotNull(text(first.getWindow().getDecorView(), "修复推送连接。"));
            assertNotNull(text(first.getWindow().getDecorView(), "改善设置体验。"));
            assertEquals("下载更新", button(updates, "primary").getText().toString());
            assertEquals("跳过此版本", button(updates, "negative").getText().toString());
            assertEquals("稍后再说", button(updates, "later").getText().toString());
            updates.refresh();
            assertSame(first, modal(updates));
            button(updates, "negative").performClick();
            settle();
            assertNull(modal(updates));
            assertEquals("1.0.15", activity.getSharedPreferences("release_updates", 0)
                    .getString("skipped_version", ""));
            compose.awaitComposition();
            assertTrue("Visible row "+ConsoleSemantics.rowSummary(root,"检查更新"),ConsoleSemantics.has(root, "检查更新，已跳过 v1.0.15"));
            for (int i = 0; i < 4; i++) updates.refresh();
            assertNull(modal(updates));
            // Explicitly checking again deliberately overrides the skip marker.
            compose.awaitComposition();
            assertTrue("Visible row "+ConsoleSemantics.rowSummary(root,"检查更新"),ConsoleSemantics.click(root, "检查更新，已跳过 v1.0.15"));
            assertEquals(1, executor.jobs.size());
            executor.runNext();
            updates.refresh();
            assertTrue(modal(updates).isShowing());
            assertNotSame(first, modal(updates));
            button(updates, "later").performClick();
            settle();
            updates.refresh();
            assertNull(modal(updates));
            assertEquals(2, backend.checks);
            assertEquals(0, backend.downloads);
        } finally {
            controller.pause().stop().destroy();
        }
    }

    @Test public void downloadStateRemainsReachableAfterClosingAndCanCancelRetryWithoutDuplicateWork() {
        var controller = Robolectric.buildActivity(ReleaseActivity.class);
        var activity = controller.get();
        activity.getPreferences(0).edit().putInt("release_console_tab", 3).commit();
        controller.setup();
        try {
            var executor = new ManualExecutor();
            var backend = new Fixture();
            final int[] publications = {0};
            var coordinator = new ReleaseUpdateCoordinator(backend, (context,file,update,cancellation) -> {
                assertEquals(CANDIDATE, update);
                assertTrue(file.isFile());
                assertFalse(cancellation.cancelled());
                publications[0]++;
                return "OPush-1.0.15.apk";
            }, executor);
            var updates = installFixture(activity, coordinator, ignored -> {});
            View root = activity.getWindow().getDecorView();
            assertTrue(ConsoleSemantics.click(root, "检查更新"));
            executor.runNext();
            updates.refresh();
            button(updates, "primary").performClick();
            assertEquals(ReleaseUpdateCoordinator.Phase.DOWNLOADING, coordinator.snapshot().phase());
            assertEquals("正在下载", button(updates, "primary").getText().toString());
            assertEquals(1, executor.jobs.size());
            var first = modal(updates);
            button(updates, "later").performClick();
            settle();
            assertNull(modal(updates));
            assertEquals(ReleaseUpdateCoordinator.Phase.DOWNLOADING, coordinator.snapshot().phase());
            compose.awaitComposition();
            assertTrue("Visible row "+ConsoleSemantics.rowSummary(root,"检查更新"),ConsoleSemantics.click(root, "检查更新，下载中 0%"));
            assertNotSame(first, modal(updates));
            assertEquals(1, executor.jobs.size());
            assertEquals("取消下载", button(updates, "negative").getText().toString());
            button(updates, "negative").performClick();
            assertEquals(ReleaseUpdateCoordinator.Phase.CANCELLING, coordinator.snapshot().phase());
            executor.runNext();
            updates.refresh();
            assertEquals(ReleaseUpdateCoordinator.Phase.CANCELLED, coordinator.snapshot().phase());
            assertEquals("下载更新", button(updates, "primary").getText().toString());
            assertEquals(0, publications[0]);
            button(updates, "primary").performClick();
            backend.duringProgress = () -> {
                updates.refresh();
                assertEquals(4, coordinator.snapshot().received());
                assertTrue(value(updates, "progressText").contains("40%"));
            };
            executor.runNext();
            updates.refresh();
            assertEquals(1, publications[0]);
            assertEquals(ReleaseUpdateCoordinator.Phase.DOWNLOADED, coordinator.snapshot().phase());
            assertEquals("下载完成", value(updates, "title"));
            assertTrue(value(updates, "message").contains("下载/OPush/OPush-1.0.15.apk"));
            button(updates, "primary").performClick();
            settle();
            assertNull(modal(updates));
            compose.awaitComposition();
            assertTrue("Visible row "+ConsoleSemantics.rowSummary(root,"检查更新"),ConsoleSemantics.click(root, "检查更新，已下载 v1.0.15"));
            assertEquals("下载完成", value(updates, "title"));
            assertTrue(executor.jobs.isEmpty());
            assertEquals(1, publications[0]);
            assertEquals(ReleaseSettings.Page.HOME, settings(activity).page);
        } finally {
            controller.pause().stop().destroy();
        }
    }

    @Test public void noUpdateAndCheckFailureAreToastsAndNavigationSuppressesLateModal() {
        var controller = Robolectric.buildActivity(ReleaseActivity.class);
        var activity = controller.get();
        activity.getPreferences(0).edit().putInt("release_console_tab", 3).commit();
        controller.setup();
        try {
            var executor = new ManualExecutor();
            var backend = new Fixture();
            backend.result = new ReleaseUpdate.CheckResult("1.0.13", null);
            var coordinator = new ReleaseUpdateCoordinator(backend, (c,f,u,k) -> {
                throw new AssertionError("no update cannot download");
            }, executor);
            var toasts = new ArrayList<String>();
            var updates = installFixture(activity, coordinator, toasts::add);
            View root = activity.getWindow().getDecorView();
            assertTrue(ConsoleSemantics.click(root, "检查更新"));
            executor.runNext(); updates.refresh();
            assertNull(modal(updates));
            assertTrue(toasts.get(toasts.size()-1).contains("最新"));
            backend.checkFailure = new IOException("https://private.invalid/secret");
            compose.awaitComposition();
            assertTrue("Visible row "+ConsoleSemantics.rowSummary(root,"检查更新"),ConsoleSemantics.click(root, "检查更新，已是最新"));
            executor.runNext(); updates.refresh();
            assertNull(modal(updates));
            String message = toasts.get(toasts.size()-1);
            assertTrue(message.contains("重试"));
            assertFalse(message.contains("private.invalid"));
            backend.checkFailure = null;
            backend.result = new ReleaseUpdate.CheckResult(CANDIDATE.version(), CANDIDATE);
            compose.awaitComposition();
            assertTrue("Visible row "+ConsoleSemantics.rowSummary(root,"检查更新"),ConsoleSemantics.click(root, "检查更新，检查失败"));
            ReleaseSettingsLayoutTest.open(root, "关于");
            ReleaseSettingsLayoutTest.settleMotion();
            executor.runNext(); updates.refresh();
            assertNull(modal(updates));
            assertEquals(ReleaseSettings.Page.ABOUT, settings(activity).page);
            activity.onBackPressed();
            ReleaseSettingsLayoutTest.settleMotion();
            updates.refresh();
            assertNull(modal(updates));
            compose.awaitComposition();
            assertTrue("Visible row "+ConsoleSemantics.rowSummary(root,"检查更新"),ConsoleSemantics.has(root, "检查更新，发现 v1.0.15"));
        } finally {
            controller.pause().stop().destroy();
        }
    }

    @Test @Config(qualifiers = "w320dp-h568dp-night")
    public void largeFontDarkSmallDialogKeepsActionsAndScrollableNotesAndRestoresOnlyOnce() {
        var controller = Robolectric.buildActivity(ReleaseActivity.class);
        var activity = controller.get();
        activity.getPreferences(0).edit().putInt("release_console_tab", 3).commit();
        var configuration = new android.content.res.Configuration(activity.getResources().getConfiguration());
        configuration.fontScale = 1.35f;
        activity.getResources().updateConfiguration(configuration, activity.getResources().getDisplayMetrics());
        controller.setup();
        try {
            var executor = new ManualExecutor();
            var backend = new Fixture();
            var longNotes = "## 更新说明\n" + "- 合成的长更新说明，验证在小屏幕字体放大后仍可上下滚动。\n".repeat(25);
            var update = new ReleaseUpdate.Update(CANDIDATE.version(), CANDIDATE.size(),
                    CANDIDATE.releaseUrl(), CANDIDATE.assetUrl(), CANDIDATE.sha256(), longNotes);
            backend.result = new ReleaseUpdate.CheckResult(update.version(), update);
            var coordinator = new ReleaseUpdateCoordinator(backend, (c,f,u,k) -> {
                throw new AssertionError("reading cannot download");
            }, executor);
            var updates = installFixture(activity, coordinator, ignored -> {});
            assertTrue(ConsoleSemantics.click(activity.getWindow().getDecorView(), "检查更新"));
            executor.runNext(); updates.refresh();
            var first = modal(updates);
            assertNotNull(first);
            var ui = new ReleaseUi(activity);
            var decor = first.getWindow().getDecorView();
            int w = ui.dp(288), h = ui.dp(520);
            decor.measure(View.MeasureSpec.makeMeasureSpec(w, View.MeasureSpec.EXACTLY),
                    View.MeasureSpec.makeMeasureSpec(h, View.MeasureSpec.AT_MOST));
            decor.layout(0, 0, w, decor.getMeasuredHeight());
            ScrollView notes = ReflectionHelpers.getField(updates, "notesScroll");
            assertTrue(notes.getChildAt(0).getMeasuredHeight() > notes.getMeasuredHeight());
            assertTrue(notes.getMeasuredHeight() <= ui.dp(270));
            assertTrue(button(updates, "primary").getMeasuredHeight() >= ui.dp(48));
            assertTrue(button(updates, "later").getMeasuredHeight() >= ui.dp(48));
            assertTrue(button(updates, "primary").getMeasuredWidth() > 0);
            assertEquals(2, updates.savedUiMode());
            // Rebind a new UI controller to the same process-local worker (as Activity recreation does).
            updates.detach();
            var recreated = installFixture(activity, coordinator, ignored -> {});
            recreated.restoreUi(2);
            recreated.refresh();
            assertNotNull(modal(recreated));
            Dialog restored = modal(recreated);
            assertNotSame(first, restored);
            recreated.refresh();
            assertSame(restored, modal(recreated));
            assertEquals(1, backend.checks);
            assertTrue(executor.jobs.isEmpty());
        } finally {
            controller.pause().stop().destroy();
        }
    }

    static ReleaseUpdateDialog installFixture(ReleaseActivity activity, ReleaseUpdateCoordinator coordinator,
            java.util.function.Consumer<String> toast) {
        var settings = settings(activity);
        var previous = ReflectionHelpers.<ReleaseUpdateDialog>getField(settings, "updateDialog");
        previous.detach();
        var updates = new ReleaseUpdateDialog(activity, ReflectionHelpers.getField(activity, "ui"), coordinator, toast);
        ReflectionHelpers.setField(settings, "updateDialog", updates);
        ReflectionHelpers.setField(settings, "homeContent", null);
        ReflectionHelpers.callInstanceMethod(activity, "render");
        ReleaseSettingsLayoutTest.settleMotion();
        return updates;
    }

    static ReleaseSettings settings(ReleaseActivity activity) {
        return ReflectionHelpers.getField(activity, "settings");
    }
    static Dialog modal(ReleaseUpdateDialog updates) {
        return ReflectionHelpers.getField(updates, "dialog");
    }
    static Button button(ReleaseUpdateDialog updates, String field) {
        return ReflectionHelpers.getField(updates, field);
    }
    static String value(ReleaseUpdateDialog updates, String field) {
        return ReflectionHelpers.<TextView>getField(updates, field).getText().toString();
    }
    static View description(View root, String value) {
        return find(root, view -> value.contentEquals(view.getContentDescription() == null
                ? "" : view.getContentDescription()));
    }
    private static View text(View root, String value) {
        return find(root, view -> value.contentEquals(ReleaseSettingsLayoutTest.displayedText(view)));
    }
    private static View find(View root, Predicate<View> test) {
        if (root.getVisibility() != View.VISIBLE) return null;
        if (test.test(root)) return root;
        if (root instanceof ViewGroup group) for (int i = 0; i < group.getChildCount(); i++) {
            View found = find(group.getChildAt(i), test);
            if (found != null) return found;
        }
        return null;
    }
    static void settle() {
        org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper())
                .idleFor(java.time.Duration.ofMillis(200));
    }

    static class ManualExecutor implements java.util.concurrent.Executor {
        final ArrayDeque<Runnable> jobs = new ArrayDeque<>();
        @Override public void execute(Runnable command) { jobs.add(command); }
        void runNext() { jobs.removeFirst().run(); }
    }

    static class Fixture implements ReleaseUpdateCoordinator.Backend {
        int checks, downloads;
        Exception checkFailure;
        Runnable duringProgress = () -> {};
        ReleaseUpdate.CheckResult result = new ReleaseUpdate.CheckResult(CANDIDATE.version(), CANDIDATE);
        @Override public ReleaseUpdate.CheckResult check(Context context, ReleaseUpdate.Cancellation cancellation) throws Exception {
            checks++;
            cancellation.check();
            if (checkFailure != null) throw checkFailure;
            return result;
        }
        @Override public File download(Context context, ReleaseUpdate.Update update,
                ReleaseUpdate.Cancellation cancellation, ReleaseUpdate.Progress progress) throws Exception {
            downloads++;
            cancellation.check();
            progress.bytes(4, 10);
            duringProgress.run();
            progress.bytes(10, 10);
            cancellation.check();
            var file = File.createTempFile("opush-fixture-", ".apk", context.getCacheDir());
            Files.write(file.toPath(), new byte[10]);
            return file;
        }
    }
}
