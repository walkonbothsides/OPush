package com.coloros.mcs;

import android.app.Activity;
import android.text.Editable;
import android.text.InputType;
import android.text.TextWatcher;
import android.text.method.PasswordTransformationMethod;
import android.view.View;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;
import java.util.function.Consumer;

/** The user's explicitly enabled destination; never use the live widget text for forwarding. */
final class ReleaseNtfySettings implements ReleaseForwardingSettings.ChannelPage {
    private static final String DEFAULT_SERVER = "https://ntfy.sh";
    private final Activity activity;
    private final ReleaseUi ui;
    private final Consumer<String> toast;
    private final Runnable changed;
    private LinearLayout content, configCard;
    private EditText server, topic, token;
    private TextView error;
    private Button clearToken;
    private NotificationForwarding.Settings saved;
    private boolean clearingToken, binding;
    private TextWatcher watcher;

    ReleaseNtfySettings(Activity activity, ReleaseUi ui, Consumer<String> toast, Runnable changed) {
        this.activity = activity;
        this.ui = ui;
        this.toast = toast;
        this.changed = changed;
    }

    @Override public void render(LinearLayout destination) {
        clear();
        content = destination;
        saved = NotificationForwarding.settings(activity);
        var config = configCard = ui.card();
        config.setPadding(ui.dp(18), ui.dp(16), ui.dp(18), ui.dp(18));
        var heading = ui.settingTitle("ntfy 配置");
        heading.setAccessibilityHeading(true);
        config.addView(heading, ui.matchWrap());
        config.addView(ui.gap(8));
        config.addView(ui.body("公开主题不等于私密，建议使用有访问控制的私有主题。", 12, 0), ui.matchWrap());
        config.addView(ui.gap(14));
        server = field(config, "服务器地址", DEFAULT_SERVER,
                InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI);
        config.addView(ui.gap(14));
        topic = field(config, "Topic", "请输入 Topic",
                InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        config.addView(ui.gap(14));
        token = field(config, "访问令牌（选填）", "Bearer 访问令牌",
                InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        token.setTypeface(ui.mono);
        token.setTransformationMethod(PasswordTransformationMethod.getInstance());
        token.setImeOptions(EditorInfo.IME_ACTION_DONE | EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING);
        clearToken = ui.textButton("清除已保存令牌");
        clearToken.setOnClickListener(view -> {
            if (token == null) return;
            clearingToken = !clearingToken;
            if (clearingToken && token.getText().length() > 0) {
                binding = true;
                token.getText().clear();
                binding = false;
            }
            updateState();
        });
        config.addView(clearToken);
        config.addView(ui.gap(10));
        error = ReleaseDialog.error(ui);
        config.addView(error, ui.matchWrap());
        config.addView(ui.gap(6));
        var save = ui.button("保存配置", true);
        save.setOnClickListener(view -> save());
        config.addView(save, ui.matchWrap());
        destination.addView(config, ui.matchWrap());

        bindSavedFields();
        watcher = new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence text, int start, int count, int after) {}
            @Override public void onTextChanged(CharSequence text, int start, int before, int count) {}
            @Override public void afterTextChanged(Editable value) {
                if (binding || token == null) return;
                if (token.getText().length() > 0) clearingToken = false;
                hideError();
                updateState();
            }
        };
        server.addTextChangedListener(watcher);
        topic.addTextChangedListener(watcher);
        token.addTextChangedListener(watcher);
        updateState();
    }

    private EditText field(LinearLayout card, String name, String hint, int inputType) {
        var label = ui.text(name, 13, ui.MUTED, ui.medium);
        var edit = ReleaseDialog.input(activity, ui, false);
        edit.setId(View.generateViewId());
        label.setLabelFor(edit.getId());
        card.addView(label, ui.matchWrap());
        card.addView(ui.gap(6));
        edit.setHint(hint);
        edit.setInputType(inputType | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        edit.setSingleLine(true);
        edit.setTypeface(ui.regular);
        edit.setImeOptions(EditorInfo.IME_ACTION_NEXT | EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING);
        edit.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO);
        edit.setSaveEnabled(false);
        edit.setSaveFromParentEnabled(false);
        card.addView(edit, ui.matchWrap());
        return edit;
    }

    @Override public boolean refresh(LinearLayout destination) {
        if (content != destination || configCard == null || configCard.getParent() != destination)
            return false;
        var current = NotificationForwarding.settings(activity);
        boolean hadDraft = dirty();
        boolean changedDestination = !current.server().equals(saved.server())
                || !current.topic().equals(saved.topic()) || current.hasToken() != saved.hasToken();
        saved = current;
        if (changedDestination && !hadDraft) bindSavedFields();
        updateState();
        return true;
    }

    // A new form offers the official address without saving or enabling it.
    // Any previously saved destination (including self-hosted) wins.
    private static String displayedServer(NotificationForwarding.Settings settings) {
        return settings.server().isEmpty() && settings.topic().isEmpty() && !settings.hasToken()
                ? DEFAULT_SERVER : settings.server();
    }

    private void bindSavedFields() {
        binding = true;
        server.setText(displayedServer(saved));
        topic.setText(saved.topic());
        token.getText().clear();
        clearingToken = false;
        binding = false;
    }

    @Override public boolean dirty() {
        return saved != null && server != null && (!server.getText().toString().trim().equals(displayedServer(saved))
                || !topic.getText().toString().trim().equals(saved.topic())
                || token.getText().length() > 0 || clearingToken);
    }

    @Override public String deliveryStatus() {
        return saved == null ? "" : saved.status();
    }

    private void updateState() {
        String hint = clearingToken ? "保存后清除令牌"
                : saved.hasToken() ? "已保存 · 同服务器留空保留" : "Bearer 访问令牌";
        if (!hint.contentEquals(token.getHint())) token.setHint(hint);
        clearToken.setVisibility(saved.hasToken() ? View.VISIBLE : View.GONE);
        String clearLabel = clearingToken ? "撤销清除令牌" : "清除已保存令牌";
        if (!clearLabel.contentEquals(clearToken.getText())) clearToken.setText(clearLabel);
        changed.run();
    }

    private void save() {
        if (server == null || content == null) return;
        try {
            // No error or toast ever includes the entered address/topic/token.
            NotificationForwarding.save(activity, server.getText().toString(), topic.getText().toString(),
                    token.getText().toString(), clearingToken && token.getText().length() == 0);
            saved = NotificationForwarding.settings(activity);
            bindSavedFields();
            hideError();
            updateState();
            var manager = activity.getSystemService(InputMethodManager.class);
            if (manager != null) manager.hideSoftInputFromWindow(server.getWindowToken(), 0);
            server.clearFocus();
            topic.clearFocus();
            token.clearFocus();
            toast.accept("配置已保存，请手动开启转发");
        } catch (IllegalArgumentException invalid) {
            showError("请输入有效的 HTTPS 服务器根地址、1–64 位字母/数字/下划线/连字符 Topic，并检查访问令牌。");
        } catch (RuntimeException unavailable) {
            showError("无法安全保存配置，请重试。");
        }
    }

    private void hideError() {
        if (error == null) return;
        error.setText("");
        error.setVisibility(View.GONE);
    }

    private void showError(String text) {
        error.setText(text);
        error.setVisibility(View.VISIBLE);
    }

    /** Unsaved credentials are never retained in the previous page or saved instance. */
    @Override public void clear() {
        binding = true;
        if (token != null) {
            if (watcher != null) {
                server.removeTextChangedListener(watcher);
                topic.removeTextChangedListener(watcher);
                token.removeTextChangedListener(watcher);
            }
            if (server.hasFocus() || topic.hasFocus() || token.hasFocus()) {
                var manager = activity.getSystemService(InputMethodManager.class);
                if (manager != null) manager.hideSoftInputFromWindow(token.getWindowToken(), 0);
            }
            token.getText().clear();
        }
        watcher = null;
        binding = false;
        content = configCard = null;
        server = topic = token = null;
        error = null;
        clearToken = null;
        saved = null;
        clearingToken = false;
    }
}
