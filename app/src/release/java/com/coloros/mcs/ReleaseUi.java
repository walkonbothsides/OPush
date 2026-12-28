package com.coloros.mcs;

import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.ColorFilter;
import android.graphics.Paint;
import android.graphics.PixelFormat;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.LayerDrawable;
import android.os.Build;
import android.provider.Settings;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.CompoundButton;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.ImageView;
import android.widget.RadioButton;
import android.widget.RadioGroup;
import android.widget.Space;
import com.google.android.material.materialswitch.MaterialSwitch;
import android.widget.TextView;
import java.text.DateFormat;
import java.util.Date;
import java.util.Locale;

/** UI primitives for the release console, including Material 3 switches. */
class ReleaseUi {
    final int GROUND;
    final int GROUND_SOFT;
    final int SURFACE;
    final int RAISED;
    final int ACTIVE;
    final int BORDER;
    final int RULE;
    final int INK;
    final int INK_SOFT;
    final int MUTED;
    final int FAINT;
    final int ACCENT;
    final int ACCENT_SOFT;
    final int POSITIVE;
    final int POSITIVE_SOFT;
    final int NEGATIVE;
    final int NEGATIVE_SOFT;
    final int WARNING;
    final int WARNING_SOFT;
    final int STONE_TOP;
    final int STONE_MID;
    final int STONE_BASE;
    final int STONE_SUNK;
    final int STONE_EDGE;
    final int GHOST_OUTLINE;
    final Context context;
    private final TiqianText paragraphs;
    final float density;
    protected Typeface regular;
    protected Typeface medium;
    protected Typeface bold;
    protected Typeface mono;
    protected Typeface monoMedium;
    static final int MOTION_PAGE_MS = 390;
    static final int MOTION_PAGE_OUT_MS = 254;
    static final int MOTION_PAGE_OFFSET_DP = 32;
    static final int MOTION_CONTENT_MS = 320;
    static final int MOTION_TEXT_OUT_MS = 150;
    static final int MOTION_TEXT_IN_MS = 240;
    static final int MOTION_NAVIGATION_MS = 220;
    static final int MOTION_DOCK_MS = 260;
    static final int MOTION_TAB_OFFSET_DP = 13;
    static final int SEGMENT_DURATION_MS = MOTION_CONTENT_MS;
    static final android.view.animation.Interpolator STANDARD_EASING =
            new android.view.animation.PathInterpolator(.18f, .65f, .25f, 1f);
    private final java.util.WeakHashMap<RadioGroup, SegmentMotion> segmentMotions =
            new java.util.WeakHashMap<>();
    private final java.util.WeakHashMap<TextView, Integer> chipGenerations =
            new java.util.WeakHashMap<>();
    private final java.util.WeakHashMap<TextView, android.animation.ValueAnimator> chipColorAnimators =
            new java.util.WeakHashMap<>();

    ReleaseUi(Context context) {
        this.context = context;
        density = context.getResources().getDisplayMetrics().density;
        GROUND = context.getColor(R.color.opush_ground);
        GROUND_SOFT = context.getColor(R.color.opush_ground_soft);
        SURFACE = context.getColor(R.color.opush_surface);
        RAISED = context.getColor(R.color.opush_raised);
        ACTIVE = context.getColor(R.color.opush_active);
        BORDER = context.getColor(R.color.opush_border);
        RULE = context.getColor(R.color.opush_rule);
        INK = context.getColor(R.color.opush_ink);
        INK_SOFT = context.getColor(R.color.opush_ink_soft);
        MUTED = context.getColor(R.color.opush_muted);
        FAINT = context.getColor(R.color.opush_faint);
        ACCENT = context.getColor(R.color.opush_accent);
        ACCENT_SOFT = context.getColor(R.color.opush_accent_soft);
        POSITIVE = context.getColor(R.color.opush_positive);
        POSITIVE_SOFT = context.getColor(R.color.opush_positive_soft);
        NEGATIVE = context.getColor(R.color.opush_negative);
        NEGATIVE_SOFT = context.getColor(R.color.opush_negative_soft);
        WARNING = context.getColor(R.color.opush_warning);
        WARNING_SOFT = context.getColor(R.color.opush_warning_soft);
        STONE_TOP = context.getColor(R.color.opush_stone_top);
        STONE_MID = context.getColor(R.color.opush_stone_mid);
        STONE_BASE = context.getColor(R.color.opush_stone_base);
        STONE_SUNK = context.getColor(R.color.opush_stone_sunk);
        STONE_EDGE = context.getColor(R.color.opush_stone_edge);
        GHOST_OUTLINE = context.getColor(R.color.opush_ghost_outline);
        regular = font("sans-serif", Typeface.NORMAL);
        medium = font("sans-serif-medium", Typeface.NORMAL);
        bold = font("sans-serif", Typeface.BOLD);
        mono = font("monospace", Typeface.NORMAL);
        monoMedium = font("monospace", Typeface.BOLD);
        try { regular = context.getResources().getFont(R.font.oppo_sans); } catch (RuntimeException ignored) { }
        paragraphs = new TiqianText(regular);
        try {
            medium = Build.VERSION.SDK_INT >= 28 ? Typeface.create(regular, 500, false)
                    : Typeface.create(regular, Typeface.NORMAL);
        } catch (RuntimeException ignored) { }
        try {
            bold = Build.VERSION.SDK_INT >= 28 ? Typeface.create(regular, 700, false)
                    : Typeface.create(regular, Typeface.BOLD);
        } catch (RuntimeException ignored) { }
        try { mono = context.getResources().getFont(R.font.geist_mono); } catch (RuntimeException ignored) { }
        try {
            monoMedium = Build.VERSION.SDK_INT >= 28 ? Typeface.create(mono, 500, false)
                    : Typeface.create(mono, Typeface.NORMAL);
        } catch (RuntimeException ignored) { }
    }

    protected Typeface font(String family, int style) {
        return Typeface.create(family, style);
    }

    int dp(float value) { return Math.round(value * density); }

    LinearLayout vertical() {
        var layout = new LinearLayout(context);
        layout.setOrientation(LinearLayout.VERTICAL);
        layout.setClipToPadding(false);
        return layout;
    }

    LinearLayout horizontal() {
        var layout = new LinearLayout(context);
        layout.setOrientation(LinearLayout.HORIZONTAL);
        layout.setGravity(Gravity.CENTER_VERTICAL);
        return layout;
    }

    TextView text(CharSequence value, float sp, int color, Typeface face) {
        var view = new TextView(context);
        view.setText(value);
        view.setTextSize(sp);
        view.setTextColor(color);
        view.setTypeface(face);
        view.setIncludeFontPadding(false);
        view.setLineSpacing(0, 1.3f);
        if (Build.VERSION.SDK_INT >= 28) view.setFallbackLineSpacing(false);
        return view;
    }

    TextView title(CharSequence value) {
        var view = text(value, 28, INK, bold);
        view.setLetterSpacing(-.02f);
        return view;
    }

    TextView sectionTitle(CharSequence value) {
        var view = text(value, 20, INK, bold);
        view.setLetterSpacing(-.01f);
        return view;
    }

    TextView body(CharSequence value) {
        return text(value, 15, INK, regular);
    }

    org.tiqian.android.view.CjkTextView body(String value, int sizeSp, int extraPx) {
        return paragraphs.body(context, value, sizeSp, MUTED, extraPx);
    }

    TextView muted(CharSequence value) {
        return text(value, 13, MUTED, regular);
    }

    TextView label(CharSequence value) {
        var view = text(value, 11, FAINT, mono);
        view.setLetterSpacing(.06f);
        return view;
    }

    TextView settingTitle(CharSequence value) {
        var view = text(value, 17, INK, bold);
        view.setLetterSpacing(-.012f);
        return view;
    }

    TextView mono(CharSequence value) {
        return text(value, 12, MUTED, mono);
    }

    TextView number(CharSequence value, float sp) {
        var view = text(value, sp, INK, bold);
        view.setLetterSpacing(-.035f);
        return view;
    }

    LinearLayout card() {
        var card = new ReleaseStoneLayout(context, density);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setClipToPadding(false);
        card.setPadding(dp(20), dp(20), dp(20), dp(20));
        return card;
    }

    LinearLayout cardWithMessage(String title, String message) {
        var card = card();
        card.addView(sectionTitle(title));
        card.addView(gap(10));
        card.addView(body(message));
        return card;
    }

    LinearLayout inset() {
        var inset = new ReleaseStoneLayout(context, density);
        inset.setOrientation(LinearLayout.VERTICAL);
        inset.setPadding(dp(16), dp(16), dp(16), dp(16));
        inset.configure(dp(20), STONE_SUNK, STONE_SUNK, STONE_EDGE);
        return inset;
    }

    GradientDrawable round(int fill, int radius, int stroke, int strokeWidth) {
        var drawable = new GradientDrawable();
        drawable.setColor(fill);
        drawable.setCornerRadius(radius);
        if (strokeWidth > 0) drawable.setStroke(strokeWidth, stroke);
        return drawable;
    }

    GradientDrawable pill(int fill) {
        var drawable = new GradientDrawable();
        drawable.setColor(fill);
        drawable.setCornerRadius(dp(999));
        return drawable;
    }

    TextView badge(CharSequence value, int fill, int color) {
        var badge = text(value, 11, color, monoMedium);
        badge.setLetterSpacing(.05f);
        badge.setGravity(Gravity.CENTER);
        badge.setPadding(dp(10), dp(5), dp(10), dp(5));
        badge.setBackground(pill(fill));
        return badge;
    }

    TextView pendingBadge() {
        var badge = badge("待接入", Color.TRANSPARENT, FAINT);
        badge.setBackground(outlinedPill(RULE));
        return badge;
    }

    Button button(CharSequence value, boolean primary) {
        var button = new Button(context);
        button.setText(value);
        button.setTextSize(13);
        button.setAllCaps(false);
        button.setTypeface(medium);
        button.setMinHeight(dp(46));
        button.setMinimumHeight(dp(46));
        button.setPadding(dp(18), 0, dp(18), 0);
        button.setTextColor(primary ? SURFACE : INK);
        button.setBackgroundTintList(null);
        button.setBackground(primary ? primaryButton() : ghostButton());
        button.setElevation(primary ? dp(2) : 0f);
        button.setLetterSpacing(.01f);
        button.setStateListAnimator(null);
        return button;
    }

    Button textButton(CharSequence value) {
        var button = new Button(context);
        button.setText(value);
        button.setTextSize(13);
        button.setAllCaps(false);
        button.setTypeface(medium);
        button.setTextColor(ACCENT);
        button.setMinHeight(dp(46));
        button.setMinimumHeight(dp(46));
        button.setPadding(dp(12), 0, dp(12), 0);
        button.setBackground(round(Color.TRANSPARENT, dp(14), Color.TRANSPARENT, 0));
        button.setElevation(0);
        button.setLetterSpacing(.01f);
        button.setStateListAnimator(null);
        return button;
    }

    Button editButton(CharSequence value) {
        var button = textButton(value);
        var icon = context.getDrawable(R.drawable.ic_edit).mutate();
        icon.setTint(ACCENT);
        button.setCompoundDrawablesRelativeWithIntrinsicBounds(icon, null, null, null);
        button.setCompoundDrawablePadding(dp(6));
        button.setGravity(Gravity.CENTER_VERTICAL | Gravity.END);
        button.setMinWidth(0);
        button.setMinimumWidth(0);
        button.setPadding(dp(8), 0, 0, 0);
        return button;
    }

    TextView iconAction(String glyph) {
        var action = text(glyph, 20, INK_SOFT, medium);
        action.setGravity(Gravity.CENTER);
        action.setBackground(iconButton());
        action.setMinWidth(dp(44));
        action.setMinHeight(dp(44));
        action.setElevation(dp(2));
        action.setClickable(true);
        action.setFocusable(true);
        return action;
    }

    LinearLayout iconTile(String glyph, int size) {
        var tile = new ReleaseStoneLayout(context, density);
        tile.setOrientation(LinearLayout.VERTICAL);
        tile.setGravity(Gravity.CENTER);
        tile.configure(dp(14), STONE_TOP, STONE_BASE, STONE_EDGE);
        var icon = text(glyph, size * .58f, INK_SOFT, medium);
        icon.setGravity(Gravity.CENTER);
        tile.addView(icon, new LinearLayout.LayoutParams(dp(size), dp(size)));
        return tile;
    }

    View divider() {
        var divider = new View(context);
        divider.setBackgroundColor(RULE);
        divider.setLayoutParams(new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(1)));
        return divider;
    }

    Space gap(int dp) {
        var space = new Space(context);
        // One physical size for both axes: vertical parents use the height, horizontal
        // parents use the width, so the same spacer behaves correctly in either row.
        space.setLayoutParams(new LinearLayout.LayoutParams(dp(dp), dp(dp)));
        return space;
    }

    LinearLayout.LayoutParams matchWrap() {
        return new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
    }

    LinearLayout.LayoutParams weight(float value) {
        return new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, value);
    }

    MaterialSwitch switchControl(boolean checked, boolean enabled) {
        var value = new MaterialSwitch(context);
        value.setChecked(checked);
        value.setText("");
        value.setGravity(Gravity.CENTER);
        value.setPadding(0, 0, 0, 0);
        value.setThumbTintList(switchThumbColors());
        value.setTrackTintList(switchTrackColors());
        value.setAlpha(enabled ? 1f : .65f);
        value.setMinWidth(dp(52));
        value.setMinHeight(dp(48));
        value.setEnabled(enabled);
        value.setContentDescription(checked ? "已开启" : "已关闭");
        // Only user clicks produce haptics; setting checked state while rendering must stay silent.
        // Row clicks forward to performClick(), so both touch targets give one feedback.
        value.setOnClickListener(view -> view.performHapticFeedback(
                android.view.HapticFeedbackConstants.CLOCK_TICK));
        return value;
    }

    LinearLayout clientSwitch(int icon, String title, String description, boolean checked,
            boolean enabled, CompoundButton.OnCheckedChangeListener listener) {
        return clientSwitch(icon, title, description, checked, enabled, 3, listener);
    }

    LinearLayout clientSwitch(int icon, String title, String description, boolean checked,
            boolean enabled, int descriptionMaxLines, CompoundButton.OnCheckedChangeListener listener) {
        var row = switchSettingRow(title, description, checked, enabled, true, descriptionMaxLines, listener);
        var image = new ImageView(context);
        image.setImageResource(icon);
        image.setColorFilter(ACCENT);
        var params = new LinearLayout.LayoutParams(dp(21), dp(21));
        params.setMarginEnd(dp(12));
        row.addView(image, 0, params);
        row.setMinimumHeight(dp(62));
        row.setPadding(0, dp(8), 0, dp(8));
        return row;
    }

    LinearLayout switchSettingRow(String title, String description, boolean checked,
            boolean enabled, CompoundButton.OnCheckedChangeListener listener) {
        return switchSettingRow(title, description, checked, enabled, true, listener);
    }

    LinearLayout switchSettingRow(String title, String description, boolean checked,
            boolean enabled, boolean rowClickable, CompoundButton.OnCheckedChangeListener listener) {
        return switchSettingRow(title, description, checked, enabled, rowClickable, 3, listener);
    }

    private LinearLayout switchSettingRow(String title, String description, boolean checked,
            boolean enabled, boolean rowClickable, int descriptionMaxLines,
            CompoundButton.OnCheckedChangeListener listener) {
        var toggle = settingsToggle(title, checked, enabled, listener);
        var row = settingRow(title, description, toggle, false, descriptionMaxLines);
        row.setClickable(enabled && rowClickable);
        row.setFocusable(enabled && rowClickable);
        if (enabled && rowClickable) row.setOnClickListener(view -> toggle.performClick());
        return row;
    }

    MaterialSwitch settingsToggle(String title, boolean checked, boolean enabled,
            CompoundButton.OnCheckedChangeListener listener) {
        var toggle = switchControl(checked, enabled);
        toggle.setContentDescription(title + "，" + (checked ? "已开启" : "已关闭")
                + (enabled ? "，点按切换" : "，当前不可用"));
        toggle.setOnCheckedChangeListener((button, value) -> {
            button.setContentDescription(title + "，" + (value ? "已开启" : "已关闭")
                    + (enabled ? "，点按切换" : "，当前不可用"));
            float scale = android.provider.Settings.Global.getFloat(context.getContentResolver(),
                    android.provider.Settings.Global.ANIMATOR_DURATION_SCALE, 1f);
            if (button.isAttachedToWindow() && scale > 0) {
                // Keep the native 250ms thumb animation attached through synchronous UI refreshes.
                button.setHasTransientState(true);
                button.postDelayed(() -> button.setHasTransientState(false), Math.round(250 * scale) + 32L);
            }
            listener.onCheckedChanged(button, value);
        });
        return toggle;
    }

    ImageView applicationIcon(String app, String label, int size) {
        var image = new ImageView(context);
        try { image.setImageDrawable(context.getPackageManager().getApplicationIcon(app)); }
        catch (android.content.pm.PackageManager.NameNotFoundException missing) {
            image.setImageDrawable(context.getPackageManager().getDefaultActivityIcon());
        }
        image.setScaleType(ImageView.ScaleType.FIT_CENTER);
        image.setContentDescription(label + "应用图标");
        image.setLayoutParams(new LinearLayout.LayoutParams(dp(size), dp(size)));
        return image;
    }

    RadioGroup appearanceSelector(ReleaseAppearance.Mode selected,
            java.util.function.Consumer<ReleaseAppearance.Mode> listener) {
        var modes = ReleaseAppearance.Mode.values();
        int selectedIndex = 0;
        var labels = new String[modes.length];
        for (int i = 0; i < modes.length; i++) {
            labels[i] = modes[i].label;
            if (modes[i] == selected) selectedIndex = i;
        }
        return segmentSelector(labels, selectedIndex,
                index -> listener.accept(modes[index]));
    }

    RadioGroup iconModeSelector(NotificationIconCatalog.Mode selected,
            java.util.function.Consumer<NotificationIconCatalog.Mode> listener) {
        var modes = NotificationIconCatalog.Mode.values();
        int selectedIndex = 0;
        var labels = new String[modes.length];
        for (int i = 0; i < modes.length; i++) {
            labels[i] = modes[i].label;
            if (modes[i] == selected) selectedIndex = i;
        }
        return segmentSelector(labels, selectedIndex,
                index -> listener.accept(modes[index]));
    }

    /** Only the settings controls opt into taller, wrapped labels on narrow or large-text screens. */
    void fitSettingsSegments(RadioGroup group) {
        var configuration = context.getResources().getConfiguration();
        if (configuration.fontScale <= 1.2f && configuration.screenWidthDp >= 340) return;
        int height = dp(Math.max(52f, 36f * configuration.fontScale + 10f));
        for (int i = 0; i < group.getChildCount(); i++) {
            var button = (RadioButton) group.getChildAt(i);
            button.setSingleLine(false);
            button.setMaxLines(2);
            button.setMinHeight(height);
            var params = button.getLayoutParams();
            params.height = height;
            button.setLayoutParams(params);
        }
    }

    RadioGroup segmentSelector(String[] labels, int selectedIndex,
            java.util.function.IntConsumer listener) {
        return segmentSelector(labels, selectedIndex, listener, null);
    }

    /** Optional observer of the actual, eased selection position (0..count-1). */
    interface SegmentProgress {
        void frame(float position, boolean settled);
    }

    RadioGroup segmentSelector(String[] labels, int selectedIndex,
            java.util.function.IntConsumer listener, SegmentProgress progress) {
        var group = new RadioGroup(context);
        group.setOrientation(RadioGroup.HORIZONTAL);
        group.setPadding(dp(4), dp(4), dp(4), dp(4));
        for (int i = 0; i < labels.length; i++) {
            var button = new RadioButton(context);
            button.setId(View.generateViewId());
            button.setButtonDrawable((Drawable) null);
            button.setText(labels[i]);
            button.setTextSize(12);
            button.setTypeface(medium);
            button.setGravity(Gravity.CENTER);
            button.setPadding(dp(4), 0, dp(4), 0);
            button.setMinHeight(dp(44));
            button.setTextColor(i == selectedIndex ? SURFACE : INK_SOFT);
            button.setBackground(round(Color.TRANSPARENT, dp(18),
                    Color.TRANSPARENT, 0));
            group.addView(button, new RadioGroup.LayoutParams(0, dp(44), 1));
            button.setChecked(i == selectedIndex);
        }
        var pill = new SegmentPillDrawable(INK, dp(18));
        group.setBackground(new LayerDrawable(new Drawable[]{
                round(ACTIVE, dp(22), Color.TRANSPARENT, 0), pill}));
        var motion = new SegmentMotion(pill, selectedIndex);
        segmentMotions.put(group, motion);
        group.addOnLayoutChangeListener((view, left, top, right, bottom,
                oldLeft, oldTop, oldRight, oldBottom) -> {
            if (motion.animator == null) placeSegment(group, motion, motion.selectedIndex);
        });
        group.setOnCheckedChangeListener((row, id) -> {
            var button = row.findViewById(id);
            if (!(button instanceof RadioButton)) return;
            int index = row.indexOfChild(button);
            // Synchronized content must be prepared before the first pill frame.
            if (progress != null) listener.accept(index);
            animateSegmentSelection(row, index, progress);
            if (progress == null) listener.accept(index);
        });
        return group;
    }

    private void animateSegmentSelection(RadioGroup group, int index, SegmentProgress progress) {
        var motion = segmentMotions.get(group);
        if (motion == null || index < 0 || index >= group.getChildCount()) return;
        motion.selectedIndex = index;
        var target = group.getChildAt(index);
        if (motion.animator != null) cancelSegmentMotion(motion);

        if (!motion.boundsReady || target.getWidth() <= 0
                || !motionEnabled(context)) {
            placeSegment(group, motion, index);
            applySegmentInk(group, motion, index);
            if (progress != null) progress.frame(index, true);
            return;
        }
        float startPosition = motion.position;
        float startLeft = motion.pill.left();
        float startTop = motion.pill.top();
        float startRight = motion.pill.right();
        float startBottom = motion.pill.bottom();
        float endLeft = target.getLeft();
        float endTop = target.getTop();
        float endRight = target.getRight();
        float endBottom = target.getBottom();
        if (Math.abs(startLeft - endLeft) < .5f && Math.abs(endRight - startRight) < .5f) {
            placeSegment(group, motion, index);
            applySegmentInk(group, motion, index);
            if (progress != null) progress.frame(index, true);
            return;
        }

        var animator = android.animation.ValueAnimator.ofFloat(0f, 1f);
        animator.setDuration(SEGMENT_DURATION_MS);
        animator.setInterpolator(STANDARD_EASING);
        animator.addUpdateListener(animation -> {
            if (motion.animator != animator) return;
            float fraction = (float) animation.getAnimatedValue();
            motion.position = lerp(startPosition, index, fraction);
            motion.pill.setPill(lerp(startLeft, endLeft, fraction),
                    lerp(startTop, endTop, fraction),
                    lerp(startRight, endRight, fraction),
                    lerp(startBottom, endBottom, fraction));
            applySegmentInk(group, motion, -1);
            if (progress != null) progress.frame(motion.position, false);
        });
        animator.addListener(new android.animation.AnimatorListenerAdapter() {
            @Override public void onAnimationEnd(android.animation.Animator animation) {
                if (motion.animator != animator) return;
                motion.animator = null;
                placeSegment(group, motion, index);
                applySegmentInk(group, motion, index);
                if (progress != null) progress.frame(index, true);
            }
        });
        motion.animator = animator;
        animator.start();
    }

    /** Settle a page-local selector before its owner detaches, without dispatching selection. */
    void finishSegmentSelection(RadioGroup group) {
        var motion = segmentMotions.get(group);
        if (motion == null) return;
        cancelSegmentMotion(motion);
        placeSegment(group, motion, motion.selectedIndex);
        applySegmentInk(group, motion, motion.selectedIndex);
    }

    private void cancelSegmentMotion(SegmentMotion motion) {
        var animator = motion.animator;
        motion.animator = null;
        if (animator != null) animator.cancel();
    }

    private void placeSegment(RadioGroup group, SegmentMotion motion, int index) {
        if (index < 0 || index >= group.getChildCount()) return;
        motion.position = index;
        var target = group.getChildAt(index);
        if (target.getWidth() <= 0 || target.getHeight() <= 0) return;
        motion.pill.setPill(target.getLeft(), target.getTop(),
                target.getRight(), target.getBottom());
        motion.boundsReady = true;
        group.invalidate();
    }

    private void applySegmentInk(RadioGroup group, SegmentMotion motion, int index) {
        int active = index;
        if (active < 0) {
            float center = (motion.pill.left() + motion.pill.right()) / 2f;
            float nearest = Float.MAX_VALUE;
            active = motion.selectedIndex;
            for (int i = 0; i < group.getChildCount(); i++) {
                var child = group.getChildAt(i);
                if (child.getWidth() <= 0) continue;
                float distance = Math.abs((child.getLeft() + child.getRight()) / 2f - center);
                if (distance < nearest) {
                    nearest = distance;
                    active = i;
                }
            }
        }
        for (int i = 0; i < group.getChildCount(); i++) {
            if (!(group.getChildAt(i) instanceof RadioButton button)) continue;
            int color = i == active ? SURFACE : INK_SOFT;
            if (button.getCurrentTextColor() != color) button.setTextColor(color);
        }
    }

    private static float lerp(float start, float end, float fraction) {
        return start + (end - start) * fraction;
    }

    TextView segmentedButton(CharSequence value, boolean selected) {
        var text = text(value, 12, selected ? SURFACE : INK_SOFT,
                selected ? medium : regular);
        text.setGravity(Gravity.CENTER);
        text.setPadding(dp(16), dp(10), dp(16), dp(10));
        text.setBackground(selected ? pill(INK) : chipDrawable());
        text.setMinHeight(dp(40));
        text.setContentDescription(value + (selected ? "，当前筛选" : ""));
        text.setSelected(selected);
        return text;
    }

    void applySegmentedSelection(TextView chip, boolean selected) {
        if (chip == null) return;
        boolean changed = chip.isSelected() != selected;
        chip.setSelected(selected);
        chip.setTypeface(selected ? medium : regular);
        if (!changed) return;
        var previousAnimator = chipColorAnimators.remove(chip);
        if (previousAnimator != null) previousAnimator.cancel();
        int startInk = chip.getCurrentTextColor();
        int targetInk = selected ? SURFACE : INK_SOFT;
        var target = selected ? pill(INK) : chipDrawable();
        if (!motionEnabled(context)) {
            chip.setBackground(target);
            chip.setTextColor(targetInk);
            return;
        }
        int generation = chipGenerations.getOrDefault(chip, 0) + 1;
        chipGenerations.put(chip, generation);
        var previous = chip.getBackground();
        if (previous == null) previous = new android.graphics.drawable.ColorDrawable(Color.TRANSPARENT);
        var background = new android.graphics.drawable.TransitionDrawable(
                new Drawable[]{previous, target});
        background.setCrossFadeEnabled(true);
        chip.setBackground(background);
        background.startTransition(MOTION_CONTENT_MS);

        var colors = android.animation.ValueAnimator.ofArgb(startInk, targetInk);
        colors.setDuration(MOTION_CONTENT_MS);
        colors.setInterpolator(STANDARD_EASING);
        colors.addUpdateListener(animation ->
                chip.setTextColor((int) animation.getAnimatedValue()));
        colors.addListener(new android.animation.AnimatorListenerAdapter() {
            @Override public void onAnimationEnd(android.animation.Animator animation) {
                if (chipColorAnimators.get(chip) != colors) return;
                chipColorAnimators.remove(chip);
                Integer current = chipGenerations.get(chip);
                if (current != null && current.intValue() == generation) {
                    chip.setBackground(target);
                }
            }
        });
        chipColorAnimators.put(chip, colors);
        colors.start();
    }

    HorizontalScrollView horizontalScroll() {
        var scroll = new HorizontalScrollView(context);
        scroll.setHorizontalScrollBarEnabled(false);
        scroll.setFillViewport(false);
        return scroll;
    }

    LinearLayout rowHeader(CharSequence title, View subtitle, View trailing) {
        var row = horizontal();
        var copy = vertical();
        copy.addView(sectionTitle(title));
        if (subtitle != null) {
            copy.addView(gap(4));
            copy.addView(subtitle);
        }
        row.addView(copy, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        if (trailing != null) row.addView(trailing, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        return row;
    }

    LinearLayout settingRow(String title, String description, View trailing, boolean pending) {
        return settingRow(title, description, trailing, pending, 3);
    }

    private LinearLayout settingRow(String title, String description, View trailing, boolean pending,
            int descriptionMaxLines) {
        var row = horizontal();
        var copy = vertical();
        var heading = horizontal();
        var label = settingTitle(title);
        heading.addView(label, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        if (pending) {
            heading.addView(gap(6));
            var badge = pendingBadge();
            heading.addView(badge);
        }
        copy.addView(heading);
        if (description != null && !description.isEmpty()) {
            copy.addView(gap(7));
            var note = body(description, 12, 0);
            note.setMaxLines(descriptionMaxLines);
            copy.addView(note);
        }
        row.addView(copy, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        if (trailing != null) {
            var params = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT);
            params.setMarginStart(dp(14));
            row.addView(trailing, params);
        }
        return row;
    }

    LinearLayout metric(String label, String value, String unit) {
        return metric(label, number(value, 28), unit);
    }

    LinearLayout durationMetric(String value) {
        var duration = number(value, 28);
        duration.setMaxLines(1);
        duration.setGravity(Gravity.CENTER_VERTICAL);
        var font = duration.getPaint().getFontMetricsInt();
        duration.setHeight(font.descent - font.ascent);
        duration.setAutoSizeTextTypeUniformWithConfiguration(10, 28, 1,
                android.util.TypedValue.COMPLEX_UNIT_SP);
        return metric("长连接时长", duration, "");
    }

    private LinearLayout metric(String label, TextView value, String unit) {
        var metric = new ReleaseStoneLayout(context, density);
        metric.setOrientation(LinearLayout.VERTICAL);
        metric.setPadding(dp(16), dp(16), dp(16), dp(14));
        metric.configure(dp(20), STONE_TOP, STONE_BASE, STONE_EDGE);
        var caption = label(label);
        caption.setTextColor(MUTED);
        caption.setLetterSpacing(.02f);
        metric.addView(caption);
        metric.addView(gap(10));
        var figure = horizontal();
        figure.setGravity(Gravity.BOTTOM);
        figure.addView(value, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        if (unit != null && !unit.isEmpty()) {
            var suffix = label(unit);
            var params = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT);
            params.setMarginStart(dp(4));
            figure.addView(suffix, params);
        }
        metric.addView(figure);
        return metric;
    }

    LinearLayout keyValue(String key, String value) {
        var row = horizontal();
        row.addView(label(key), new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        var right = text(value, 12, INK, monoMedium);
        right.setGravity(Gravity.END);
        row.addView(right, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1.3f));
        return row;
    }

    LinearLayout emptyState(String message) {
        var box = new ReleaseStoneLayout(context, density);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setClipToPadding(false);
        box.setGravity(Gravity.CENTER);
        box.setPadding(dp(20), dp(28), dp(20), dp(28));
        box.configure(dp(20), STONE_SUNK, STONE_SUNK, STONE_EDGE);
        var title = body(message);
        title.setGravity(Gravity.CENTER);
        box.addView(title);
        return box;
    }

    void applyCardTier(View card, int tier) {
        if (card instanceof ReleaseStoneLayout stone) {
            stone.configure(dp(tier >= 3 ? 28 : 22), STONE_TOP, STONE_BASE, STONE_EDGE);
        }
    }

    void applySunk(View view) {
        if (view instanceof ReleaseStoneLayout stone) {
            stone.configure(dp(20), STONE_SUNK, STONE_SUNK, STONE_EDGE);
            view.setElevation(0);
        }
    }

    static boolean motionEnabled(Context context) {
        try {
            return Settings.Global.getFloat(context.getContentResolver(),
                    Settings.Global.ANIMATOR_DURATION_SCALE, 1f) > 0f;
        } catch (RuntimeException ignored) {
            return true;
        }
    }

    static android.transition.TransitionSet contentTransition() {
        var transition = new android.transition.TransitionSet();
        transition.setOrdering(android.transition.TransitionSet.ORDERING_TOGETHER);
        transition.addTransition(new android.transition.Fade(
                android.transition.Fade.IN | android.transition.Fade.OUT));
        transition.addTransition(new android.transition.ChangeBounds());
        transition.setDuration(MOTION_CONTENT_MS);
        transition.setInterpolator(STANDARD_EASING);
        return transition;
    }

    static android.transition.Transition beginLayoutTransition(ViewGroup root) {
        if (root == null || !root.isAttachedToWindow() || !motionEnabled(root.getContext()))
            return null;
        var transition = contentTransition();
        android.transition.TransitionManager.beginDelayedTransition(root, transition);
        return transition;
    }

    private static final class SegmentMotion {
        final SegmentPillDrawable pill;
        int selectedIndex;
        float position;
        boolean boundsReady;
        android.animation.ValueAnimator animator;

        SegmentMotion(SegmentPillDrawable pill, int selectedIndex) {
            this.pill = pill;
            this.selectedIndex = selectedIndex;
            this.position = selectedIndex;
        }
    }

    static final class SegmentPillDrawable extends Drawable {
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF pill = new RectF();
        private final float radius;

        SegmentPillDrawable(int color, float radius) {
            paint.setColor(color);
            this.radius = radius;
        }

        void setPill(float left, float top, float right, float bottom) {
            pill.set(left, top, right, bottom);
            invalidateSelf();
        }

        float left() { return pill.left; }
        float top() { return pill.top; }
        float right() { return pill.right; }
        float bottom() { return pill.bottom; }
        float radius() { return radius; }

        @Override public void draw(Canvas canvas) {
            if (pill.width() <= 0 || pill.height() <= 0) return;
            canvas.drawRoundRect(pill, radius, radius, paint);
        }

        @Override public void setAlpha(int alpha) {
            paint.setAlpha(alpha);
            invalidateSelf();
        }

        @Override public void setColorFilter(ColorFilter filter) {
            paint.setColorFilter(filter);
            invalidateSelf();
        }

        @Override public int getOpacity() {
            return PixelFormat.TRANSLUCENT;
        }
    }

    Drawable primaryButton() {
        return round(INK, dp(16), Color.TRANSPARENT, 0);
    }

    Drawable ghostButton() {
        return round(STONE_TOP, dp(16), GHOST_OUTLINE, dp(1));
    }

    Drawable chipDrawable() {
        return round(STONE_MID, dp(999), STONE_EDGE, dp(1));
    }

    Drawable iconButton() {
        var layers = new LayerDrawable(new Drawable[]{
                round(STONE_TOP, dp(999), Color.TRANSPARENT, 0),
                round(Color.TRANSPARENT, dp(999), STONE_EDGE, dp(1))
        });
        return layers;
    }

    private boolean darkTheme() {
        return (context.getResources().getConfiguration().uiMode
                & android.content.res.Configuration.UI_MODE_NIGHT_MASK)
                == android.content.res.Configuration.UI_MODE_NIGHT_YES;
    }

    ColorStateList switchThumbColors() {
        return new ColorStateList(new int[][]{
                {-android.R.attr.state_enabled},
                {android.R.attr.state_checked},
                {}
        }, new int[]{FAINT, SURFACE, darkTheme() ? INK_SOFT : SURFACE});
    }

    ColorStateList switchTrackColors() {
        return new ColorStateList(new int[][]{
                {-android.R.attr.state_enabled},
                {android.R.attr.state_checked},
                {}
        }, new int[]{BORDER, darkTheme() ? ACCENT : INK, ACTIVE});
    }

    Drawable outlinedPill(int stroke) {
        var drawable = new GradientDrawable();
        drawable.setColor(Color.TRANSPARENT);
        drawable.setCornerRadius(dp(999));
        drawable.setStroke(dp(1), stroke, dp(5), dp(5));
        return drawable;
    }

    static float densityOf(View view) {
        return view.getResources().getDisplayMetrics().density;
    }

    static String date(long millis) {
        if (millis <= 0) return "从未";
        return DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT, Locale.SIMPLIFIED_CHINESE)
                .format(new Date(millis));
    }

    static String count(int value) {
        return String.format(Locale.ROOT, "%,d", value);
    }
}
