package com.coloros.mcs;

import android.app.Activity;
import android.view.Gravity;
import android.view.View;
import android.view.inputmethod.InputMethodManager;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.PopupMenu;
import android.widget.TextView;
import com.google.android.material.materialswitch.MaterialSwitch;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

/** One selected forwarding provider; the configuration is displayed on this same page. */
final class ReleaseForwardingSettings {
    interface ChannelPage {
        void render(LinearLayout content);
        boolean refresh(LinearLayout content);
        boolean dirty();
        String deliveryStatus();
        void clear();
    }

    private final Activity activity;
    private final ReleaseUi ui;
    private final Consumer<String> toast;
    private final Map<String, ChannelPage> pages;
    // Lazily created forms keep separate unsaved drafts for the current page.
    // Nothing from a draft is sent or stored in instance state.
    private final Map<String, LinearLayout> panels = new LinkedHashMap<>();
    private LinearLayout overviewContent, controls, toggleRow, channelRow, configHost;
    private MaterialSwitch masterToggle;
    private TextView summary, channelValue;
    private PopupMenu menu;
    private String selected;
    private boolean binding;

    ReleaseForwardingSettings(Activity activity, ReleaseUi ui, Consumer<String> toast) {
        this.activity = activity;
        this.ui = ui;
        this.toast = toast;
        // Additional providers add only their independent configuration page here.
        pages = Map.of(NotificationForwarding.NTFY_ID,
                new ReleaseNtfySettings(activity, ui, toast, this::updateControls));
    }

    private List<NotificationForwarding.Channel> channels() {
        return NotificationForwarding.channels(activity).stream()
                .filter(channel -> pages.containsKey(channel.id()))
                .collect(java.util.stream.Collectors.toList());
    }

    private NotificationForwarding.Channel channel(String id) {
        for (var channel : channels()) if (channel.id().equals(id)) return channel;
        return null;
    }

    String homeStatus() {
        return NotificationForwarding.status(activity);
    }

    void render(LinearLayout destination) {
        clear();
        overviewContent = destination;
        controls = ui.card();
        controls.setPadding(ui.dp(18), ui.dp(10), ui.dp(18), ui.dp(6));
        masterToggle = ui.settingsToggle("自动转发通知", NotificationForwarding.masterEnabled(activity),
                false, (button, checked) -> changeMaster(checked));
        toggleRow = ui.settingRow("自动转发", null, masterToggle, false);
        toggleRow.setMinimumHeight(ui.dp(54));
        toggleRow.setOnClickListener(view -> {
            if (overviewContent == destination && masterToggle != null && masterToggle.isEnabled())
                masterToggle.performClick();
        });
        controls.addView(toggleRow, ui.matchWrap());
        summary = ui.text("", 13, ui.MUTED, ui.medium);
        summary.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        controls.addView(summary, ui.matchWrap());
        controls.addView(ui.gap(10));
        controls.addView(ui.body("开启后，OPush 正常发布的新通知（来源应用、标题和正文）发送至所选渠道。接收服务器可能保留这些内容。", 12, 0),
                ui.matchWrap());
        controls.addView(ui.gap(12));
        controls.addView(ui.divider());

        var trailing = ui.horizontal();
        channelValue = ui.text("", 14, ui.INK_SOFT, ui.medium);
        trailing.addView(channelValue);
        trailing.addView(ui.gap(8));
        var arrow = new ImageView(activity);
        arrow.setImageResource(R.drawable.ic_expand_more);
        arrow.setColorFilter(ui.MUTED);
        trailing.addView(arrow, new LinearLayout.LayoutParams(ui.dp(20), ui.dp(20)));
        trailing.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS);
        channelRow = ui.settingRow("转发渠道", null, trailing, false);
        channelRow.setMinimumHeight(ui.dp(56));
        channelRow.setFocusable(true);
        channelRow.setOnClickListener(view -> {
            if (overviewContent == destination) showSelector(view);
        });
        controls.addView(channelRow, ui.matchWrap());
        destination.addView(controls, ui.matchWrap());
        destination.addView(ui.gap(12));

        configHost = ui.vertical();
        destination.addView(configHost, ui.matchWrap());
        showChannel(NotificationForwarding.selectedChannel(activity));
        updateControls();
    }

    private void showSelector(View anchor) {
        if (menu != null) menu.dismiss();
        var available = channels();
        if (available.isEmpty()) return;
        // Native anchored, single-choice dropdown. No unavailable or placeholder entries.
        var popup = new PopupMenu(activity, anchor, Gravity.END);
        menu = popup;
        for (int index = 0; index < available.size(); index++) {
            var channel = available.get(index);
            popup.getMenu().add(1, index + 1, index, channel.displayName())
                    .setCheckable(true).setChecked(channel.id().equals(selected));
        }
        popup.getMenu().setGroupCheckable(1, true, true);
        popup.setOnMenuItemClickListener(item -> {
            int index = item.getItemId() - 1;
            if (menu != popup || index < 0 || index >= available.size()) return false;
            select(available.get(index).id());
            return true;
        });
        popup.setOnDismissListener(dismissed -> {
            if (menu == popup) menu = null;
        });
        popup.show();
    }

    private void select(String id) {
        if (configHost == null || !pages.containsKey(id) || id.equals(selected)) return;
        try {
            NotificationForwarding.selectChannel(activity, id);
            showChannel(NotificationForwarding.selectedChannel(activity));
        } catch (RuntimeException unavailable) {
            toast.accept("无法切换转发渠道，请重试。");
        }
        updateControls();
    }

    private void showChannel(String id) {
        if (configHost == null || !pages.containsKey(id) || id.equals(selected)) return;
        LinearLayout previous = panels.get(selected);
        if (previous != null) {
            View focused = previous.findFocus();
            if (focused != null) {
                var keyboard = activity.getSystemService(InputMethodManager.class);
                if (keyboard != null) keyboard.hideSoftInputFromWindow(focused.getWindowToken(), 0);
                focused.clearFocus();
            }
            previous.setVisibility(View.GONE);
        }
        selected = id;
        var panel = panels.get(id);
        if (panel == null) {
            panel = ui.vertical();
            panels.put(id, panel);
            configHost.addView(panel, ui.matchWrap());
            pages.get(id).render(panel);
        } else {
            panel.setVisibility(View.VISIBLE);
            pages.get(id).refresh(panel);
        }
    }

    boolean refresh(LinearLayout destination) {
        if (masterToggle == null || overviewContent != destination || controls.getParent() != destination
                || configHost.getParent() != destination) return false;
        showChannel(NotificationForwarding.selectedChannel(activity));
        var panel = panels.get(selected);
        if (panel != null && !pages.get(selected).refresh(panel)) return false;
        updateControls();
        return true;
    }

    private void changeMaster(boolean enabled) {
        if (binding || masterToggle == null) return;
        var page = selected == null ? null : pages.get(selected);
        if (enabled && (page == null || page.dirty())) {
            toast.accept("请先保存配置，再开启转发。");
            updateControls();
            return;
        }
        try {
            NotificationForwarding.setMasterEnabled(activity, enabled);
        } catch (RuntimeException unavailable) {
            toast.accept("无法切换转发，请检查配置。");
        }
        updateControls();
    }

    private void updateControls() {
        if (masterToggle == null || channelValue == null) return;
        var channel = channel(selected);
        var page = selected == null ? null : pages.get(selected);
        boolean enabled = NotificationForwarding.masterEnabled(activity);
        boolean dirty = page != null && page.dirty();
        boolean configured = channel != null && channel.configured();
        boolean canToggle = enabled || configured && !dirty;
        binding = true;
        if (masterToggle.isChecked() != enabled) masterToggle.setChecked(enabled);
        masterToggle.setEnabled(canToggle);
        masterToggle.setAlpha(canToggle ? 1f : .65f);
        masterToggle.setContentDescription("自动转发通知，" + (enabled ? "已开启" : "已关闭")
                + (canToggle ? "，点按切换" : "，请先保存配置"));
        toggleRow.setClickable(canToggle);
        toggleRow.setFocusable(canToggle);
        binding = false;

        String result = page == null ? "" : page.deliveryStatus();
        String state = enabled ? (dirty ? "使用已保存的配置 · 修改尚未保存" : "已开启 · " + result)
                : dirty ? "配置尚未保存" : configured ? "已配置 · 手动开启后才会发送"
                : "未配置 · 请先填写并保存";
        if (!state.contentEquals(summary.getText())) summary.setText(state);
        summary.setTextColor(!enabled ? ui.MUTED : "转发失败".equals(result) ? ui.NEGATIVE
                : "队列已满".equals(result) ? ui.WARNING : ui.POSITIVE);

        String name = channel == null ? "请选择" : channel.displayName();
        if (!name.contentEquals(channelValue.getText())) channelValue.setText(name);
        channelRow.setContentDescription("转发渠道，" + name + "，点按选择");
    }

    void clear() {
        if (menu != null) menu.dismiss();
        menu = null;
        for (var page : pages.values()) page.clear();
        panels.clear();
        overviewContent = controls = toggleRow = channelRow = configHost = null;
        masterToggle = null;
        summary = channelValue = null;
        selected = null;
        binding = false;
    }
}
