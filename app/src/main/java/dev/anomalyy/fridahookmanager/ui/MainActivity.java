package dev.anomalyy.fridahookmanager.ui;

import android.app.Activity;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.graphics.Typeface;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.SpannableStringBuilder;
import android.text.Spanned;
import android.text.style.ForegroundColorSpan;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.SoundEffectConstants;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Switch;
import android.widget.TextView;
import android.widget.Toast;

import java.util.ArrayList;
import java.util.List;

import dev.anomalyy.fridahookmanager.R;
import dev.anomalyy.fridahookmanager.ipc.FridaDaemonClient;
import dev.anomalyy.fridahookmanager.model.HookModels;
import dev.anomalyy.voyahlibui.oem.VoyahOemConfirmDialog;
import dev.anomalyy.voyahlibui.oem.VoyahOemTokens;
import dev.anomalyy.voyahlibui.oled.VoyahOledToggleRow;

/**
 * Pure Android SDK automotive landscape UI for VOYAH Frida Hook Manager.
 * Uses third_party/voyah-ui-lib tokens & components (VoyahOemConfirmDialog, VoyahOledToggleRow,
 * zero-stroke OEM surfaces, sans-serif Regular, Switch instead of CheckBox, vector icons).
 */
public final class MainActivity extends Activity {

    private static final String APPLE_MUSIC_PKG = "com.apple.android.music";
    private static final String APPLE_MUSIC_REQUIRED_VER = "7.0.3";

    private static final int TAB_HOOKS = 0;
    private static final int TAB_TOOLS = 1;
    private static final int TAB_LOGS = 2;
    private static final int TAB_OTA = 3;

    private final FridaDaemonClient client = new FridaDaemonClient();
    private final Handler uiHandler = new Handler(Looper.getMainLooper());

    private FrameLayout rootHost;
    private LinearLayout sidebarNav;
    private TextView tvDaemonDotLabel;
    private View daemonDot;
    private TextView tvHeaderTitle;
    private TextView tvHeaderMeta;
    private LinearLayout contentContainer;
    private TextView tvBanner;

    private int activeTab = TAB_HOOKS;
    private boolean daemonConnected = false;
    private String lastError = "";
    private HookModels.DaemonStatus status = new HookModels.DaemonStatus();
    private HookModels.AmSession amSession = new HookModels.AmSession();
    private HookModels.LogResult lastLog = new HookModels.LogResult();
    private HookModels.OtaReport otaReport = null;

    private String selectedLogSource = "supervisor";
    private String selectedLogLevel = "all";
    private boolean otaBusy = false;
    private boolean amBusy = false;
    private HookDetailDialog activeHookDialog;

    private final Runnable amCountdownTick = new Runnable() {
        @Override
        public void run() {
            if (amSession != null && amSession.active && amSession.remainingSec > 0) {
                amSession.remainingSec--;
                if (activeTab == TAB_TOOLS) {
                    renderActiveTab();
                }
                uiHandler.postDelayed(this, 1000L);
            }
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        buildRootUi();
        switchTab(TAB_HOOKS);
        refreshStatus(true);
    }

    @Override
    protected void onResume() {
        super.onResume();
        refreshStatus(false);
    }

    @Override
    protected void onDestroy() {
        uiHandler.removeCallbacksAndMessages(null);
        if (activeHookDialog != null) {
            activeHookDialog.dismiss();
        }
        client.shutdown();
        super.onDestroy();
    }

    @Override
    public void onBackPressed() {
        if (activeHookDialog != null && activeHookDialog.isShowing()) {
            activeHookDialog.dismiss();
            return;
        }
        super.onBackPressed();
    }

    // =========================================================================
    // Root Layout (Landscape Left Sidebar + Right Content)
    // =========================================================================

    private void buildRootUi() {
        rootHost = new FrameLayout(this);
        rootHost.setBackgroundColor(getColor(R.color.fm_bg_root));

        LinearLayout shell = new LinearLayout(this);
        shell.setOrientation(LinearLayout.HORIZONTAL);

        // Left Sidebar (220dp, com.voyah.car navigation pattern)
        LinearLayout sidebar = new LinearLayout(this);
        sidebar.setOrientation(LinearLayout.VERTICAL);
        sidebar.setBackgroundColor(getColor(R.color.fm_bg_sidebar));
        sidebar.setPadding(UiHelper.dp(this, 14), UiHelper.dp(this, 20), UiHelper.dp(this, 14), UiHelper.dp(this, 16));
        sidebar.setLayoutParams(new LinearLayout.LayoutParams(
                UiHelper.dp(this, 224), ViewGroup.LayoutParams.MATCH_PARENT));

        // Brand block
        LinearLayout brandRow = new LinearLayout(this);
        brandRow.setOrientation(LinearLayout.HORIZONTAL);
        brandRow.setGravity(Gravity.CENTER_VERTICAL);
        brandRow.setPadding(UiHelper.dp(this, 6), 0, UiHelper.dp(this, 6), UiHelper.dp(this, 16));
        ImageView logo = UiHelper.icon(this, R.drawable.ic_launcher, 36, 0);
        logo.clearColorFilter();
        brandRow.addView(logo);

        LinearLayout brandText = new LinearLayout(this);
        brandText.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams btLp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        btLp.setMarginStart(UiHelper.dp(this, 10));
        brandText.setLayoutParams(btLp);
        brandText.addView(UiHelper.label(this, "Frida Manager", 17f, Color.WHITE));
        brandText.addView(UiHelper.label(this, "VOYAH H53", 12f, getColor(R.color.fm_text_secondary)));
        brandRow.addView(brandText);
        sidebar.addView(brandRow);

        sidebar.addView(UiHelper.divider(this));

        sidebarNav = new LinearLayout(this);
        sidebarNav.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams navLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f);
        navLp.topMargin = UiHelper.dp(this, 14);
        sidebar.addView(sidebarNav, navLp);

        // Footer daemon indicator
        LinearLayout daemonBox = new LinearLayout(this);
        daemonBox.setOrientation(LinearLayout.HORIZONTAL);
        daemonBox.setGravity(Gravity.CENTER_VERTICAL);
        daemonBox.setBackground(UiHelper.oemCard(this));
        daemonBox.setPadding(UiHelper.dp(this, 12), UiHelper.dp(this, 10), UiHelper.dp(this, 12), UiHelper.dp(this, 10));
        daemonDot = new View(this);
        daemonDot.setBackground(UiHelper.roundRect(getColor(R.color.fm_status_neutral), UiHelper.dp(this, 6)));
        daemonBox.addView(daemonDot, new LinearLayout.LayoutParams(UiHelper.dp(this, 10), UiHelper.dp(this, 10)));

        tvDaemonDotLabel = UiHelper.label(this, getString(R.string.status_loading), 13f, Color.WHITE);
        LinearLayout.LayoutParams dlLp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        dlLp.setMarginStart(UiHelper.dp(this, 8));
        daemonBox.addView(tvDaemonDotLabel, dlLp);
        sidebar.addView(daemonBox);

        shell.addView(sidebar);

        // Right Main Area
        LinearLayout mainCol = new LinearLayout(this);
        mainCol.setOrientation(LinearLayout.VERTICAL);
        mainCol.setLayoutParams(new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f));

        // Header bar
        LinearLayout header = new LinearLayout(this);
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setGravity(Gravity.CENTER_VERTICAL);
        header.setPadding(UiHelper.dp(this, 24), UiHelper.dp(this, 16), UiHelper.dp(this, 24), UiHelper.dp(this, 12));

        LinearLayout headerTitles = new LinearLayout(this);
        headerTitles.setOrientation(LinearLayout.VERTICAL);
        headerTitles.setLayoutParams(new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        tvHeaderTitle = UiHelper.label(this, getString(R.string.tab_hooks), 24f, Color.WHITE);
        tvHeaderMeta = UiHelper.label(this, "v" + getOwnVersionName() + "  •  IPC: " + FridaDaemonClient.SOCKET_NAME,
                13f, getColor(R.color.fm_text_secondary));
        headerTitles.addView(tvHeaderTitle);
        headerTitles.addView(tvHeaderMeta);
        header.addView(headerTitles);

        Button btnRefresh = UiHelper.secondaryButton(this, getString(R.string.action_refresh), v -> refreshCurrentTab());
        header.addView(btnRefresh);
        mainCol.addView(header);

        mainCol.addView(UiHelper.divider(this));

        // Optional status/error banner
        tvBanner = UiHelper.label(this, "", 14f, Color.WHITE);
        tvBanner.setPadding(UiHelper.dp(this, 20), UiHelper.dp(this, 10), UiHelper.dp(this, 20), UiHelper.dp(this, 10));
        tvBanner.setVisibility(View.GONE);
        LinearLayout.LayoutParams bLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        bLp.setMargins(UiHelper.dp(this, 24), UiHelper.dp(this, 12), UiHelper.dp(this, 24), 0);
        mainCol.addView(tvBanner, bLp);

        ScrollView scroll = new ScrollView(this);
        scroll.setFillViewport(true);
        scroll.setLayoutParams(new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        contentContainer = new LinearLayout(this);
        contentContainer.setOrientation(LinearLayout.VERTICAL);
        contentContainer.setPadding(UiHelper.dp(this, 24), UiHelper.dp(this, 16), UiHelper.dp(this, 24), UiHelper.dp(this, 24));
        scroll.addView(contentContainer);
        mainCol.addView(scroll);

        shell.addView(mainCol);
        rootHost.addView(shell, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        setContentView(rootHost);
    }

    private void renderSidebarNav() {
        sidebarNav.removeAllViews();
        sidebarNav.addView(navItem(TAB_HOOKS, getString(R.string.tab_hooks), R.drawable.ic_hooks));
        sidebarNav.addView(navItem(TAB_TOOLS, getString(R.string.tab_tools), R.drawable.ic_tools));
        sidebarNav.addView(navItem(TAB_LOGS, getString(R.string.tab_logs), R.drawable.ic_logs));
        sidebarNav.addView(navItem(TAB_OTA, getString(R.string.tab_ota), R.drawable.ic_update));
    }

    private View navItem(int tabId, String title, int iconRes) {
        boolean selected = (tabId == activeTab);
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(UiHelper.dp(this, 14), UiHelper.dp(this, 13), UiHelper.dp(this, 14), UiHelper.dp(this, 13));
        if (selected) {
            row.setBackground(UiHelper.roundRect(getColor(R.color.fm_accent_dim), UiHelper.dp(this, 16)));
        }
        int tint = selected ? VoyahOemTokens.COLOR_TILE_ACTIVE : getColor(R.color.fm_text_secondary);
        ImageView iv = UiHelper.icon(this, iconRes, 22, tint);
        row.addView(iv);

        TextView tv = UiHelper.label(this, title, 16f, selected ? Color.WHITE : getColor(R.color.fm_text_body));
        LinearLayout.LayoutParams tLp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        tLp.setMarginStart(UiHelper.dp(this, 12));
        row.addView(tv, tLp);

        LinearLayout.LayoutParams rLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        rLp.bottomMargin = UiHelper.dp(this, 6);
        row.setLayoutParams(rLp);
        row.setClickable(true);
        row.setFocusable(true);
        row.setOnClickListener(v -> {
            v.playSoundEffect(SoundEffectConstants.CLICK);
            switchTab(tabId);
        });
        return row;
    }

    private void switchTab(int tabId) {
        activeTab = tabId;
        renderSidebarNav();
        switch (tabId) {
            case TAB_HOOKS:
                tvHeaderTitle.setText(getString(R.string.tab_hooks));
                break;
            case TAB_TOOLS:
                tvHeaderTitle.setText(getString(R.string.tab_tools));
                refreshAmStatus();
                break;
            case TAB_LOGS:
                tvHeaderTitle.setText(getString(R.string.tab_logs));
                refreshLog();
                break;
            case TAB_OTA:
                tvHeaderTitle.setText(getString(R.string.tab_ota));
                break;
        }
        renderActiveTab();
    }

    private void refreshCurrentTab() {
        refreshStatus(false);
        if (activeTab == TAB_TOOLS) {
            refreshAmStatus();
        } else if (activeTab == TAB_LOGS) {
            refreshLog();
        } else if (activeTab == TAB_OTA) {
            checkOta();
        }
    }

    // =========================================================================
    // IPC Data Loaders
    // =========================================================================

    private void refreshStatus(boolean silent) {
        client.runAsync(client::getStatus, new FridaDaemonClient.Callback<HookModels.DaemonStatus>() {
            @Override
            public void onSuccess(HookModels.DaemonStatus result) {
                daemonConnected = true;
                lastError = "";
                status = result;
                if (result.amSession != null) {
                    amSession = result.amSession;
                    scheduleAmCountdown();
                }
                updateDaemonIndicator();
                updateBanner();
                renderActiveTab();
            }

            @Override
            public void onError(FridaDaemonClient.IpcException error) {
                daemonConnected = false;
                lastError = error.getMessage();
                updateDaemonIndicator();
                updateBanner();
                renderActiveTab();
                if (!silent) {
                    toast(error.getMessage());
                }
            }
        });
    }

    private void refreshAmStatus() {
        client.runAsync(client::amStatus, new FridaDaemonClient.Callback<HookModels.AmSession>() {
            @Override
            public void onSuccess(HookModels.AmSession result) {
                amSession = result;
                scheduleAmCountdown();
                if (activeTab == TAB_TOOLS) renderActiveTab();
            }

            @Override
            public void onError(FridaDaemonClient.IpcException error) {
                if (activeTab == TAB_TOOLS) renderActiveTab();
            }
        });
    }

    private void refreshLog() {
        final String source = selectedLogSource;
        final String level = selectedLogLevel;
        client.runAsync(() -> client.getLog(source, 150, level),
                new FridaDaemonClient.Callback<HookModels.LogResult>() {
                    @Override
                    public void onSuccess(HookModels.LogResult result) {
                        lastLog = result;
                        if (activeTab == TAB_LOGS) renderActiveTab();
                    }

                    @Override
                    public void onError(FridaDaemonClient.IpcException error) {
                        lastLog = new HookModels.LogResult();
                        lastLog.name = source;
                        lastLog.lines.add("[ERR] " + error.getMessage());
                        if (activeTab == TAB_LOGS) renderActiveTab();
                    }
                });
    }

    private void checkOta() {
        if (otaBusy) return;
        otaBusy = true;
        renderActiveTab();
        client.runAsync(client::otaCheck, new FridaDaemonClient.Callback<HookModels.OtaReport>() {
            @Override
            public void onSuccess(HookModels.OtaReport result) {
                otaBusy = false;
                otaReport = result;
                renderActiveTab();
                toast("Проверка обновлений завершена");
            }

            @Override
            public void onError(FridaDaemonClient.IpcException error) {
                otaBusy = false;
                renderActiveTab();
                toast("OTA: " + error.getMessage());
            }
        });
    }

    private void scheduleAmCountdown() {
        uiHandler.removeCallbacks(amCountdownTick);
        if (amSession != null && amSession.active && amSession.remainingSec > 0) {
            uiHandler.postDelayed(amCountdownTick, 1000L);
        }
    }

    private void updateDaemonIndicator() {
        if (daemonConnected) {
            daemonDot.setBackground(UiHelper.roundRect(getColor(R.color.fm_status_ok), UiHelper.dp(this, 6)));
            tvDaemonDotLabel.setText("Core " + status.coreVersion);
            tvHeaderMeta.setText("APK v" + getOwnVersionName()
                    + "  •  Core " + status.coreVersion
                    + "  •  SELinux: " + status.selinux);
        } else {
            daemonDot.setBackground(UiHelper.roundRect(getColor(R.color.fm_status_danger), UiHelper.dp(this, 6)));
            tvDaemonDotLabel.setText(getString(R.string.status_disconnected));
            tvHeaderMeta.setText("APK v" + getOwnVersionName() + "  •  IPC: " + FridaDaemonClient.SOCKET_NAME);
        }
    }

    private void updateBanner() {
        if (!daemonConnected) {
            tvBanner.setText("Демон fridamgrd недоступен: " + lastError);
            tvBanner.setBackground(UiHelper.roundRect(getColor(R.color.fm_status_danger_bg), UiHelper.dp(this, 14)));
            tvBanner.setTextColor(getColor(R.color.fm_status_danger));
            tvBanner.setVisibility(View.VISIBLE);
        } else if (status.safeMode) {
            tvBanner.setText("Обнаружен внешний safe_mode (/data/local/tmp/voyah_safe_mode). Хуки приостановлены (read-only).");
            tvBanner.setBackground(UiHelper.roundRect(getColor(R.color.fm_status_warn_bg), UiHelper.dp(this, 14)));
            tvBanner.setTextColor(getColor(R.color.fm_status_warn));
            tvBanner.setVisibility(View.VISIBLE);
        } else if (status.killswitch) {
            tvBanner.setText("Глобальный killswitch включён — инъекция всех хуков приостановлена.");
            tvBanner.setBackground(UiHelper.roundRect(getColor(R.color.fm_status_warn_bg), UiHelper.dp(this, 14)));
            tvBanner.setTextColor(getColor(R.color.fm_status_warn));
            tvBanner.setVisibility(View.VISIBLE);
        } else {
            tvBanner.setVisibility(View.GONE);
        }
    }

    private void renderActiveTab() {
        contentContainer.removeAllViews();
        switch (activeTab) {
            case TAB_HOOKS:
                renderHooksTab();
                break;
            case TAB_TOOLS:
                renderToolsTab();
                break;
            case TAB_LOGS:
                renderLogsTab();
                break;
            case TAB_OTA:
                renderOtaTab();
                break;
        }
    }

    // =========================================================================
    // Tab 1: Хуки
    // =========================================================================

    private void renderHooksTab() {
        if (status.hooks.isEmpty()) {
            LinearLayout empty = new LinearLayout(this);
            empty.setOrientation(LinearLayout.VERTICAL);
            empty.setGravity(Gravity.CENTER);
            empty.setBackground(UiHelper.oemCard(this));
            empty.setPadding(UiHelper.dp(this, 32), UiHelper.dp(this, 48), UiHelper.dp(this, 32), UiHelper.dp(this, 48));
            empty.addView(UiHelper.label(this,
                    daemonConnected ? "Установленные хуки отсутствуют" : "Ожидание подключения к демону fridamgrd",
                    20f, Color.WHITE));
            TextView sub = UiHelper.label(this,
                    daemonConnected
                            ? "Установите хуки через вкладку «Обновления» или скрипт deploy_hook.sh."
                            : "Убедитесь, что fridamgrd запущен (supervisor.sh / 60-voyahmods.sh).",
                    14f, getColor(R.color.fm_text_secondary));
            LinearLayout.LayoutParams sLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            sLp.topMargin = UiHelper.dp(this, 8);
            empty.addView(sub, sLp);
            contentContainer.addView(empty);
            return;
        }

        for (HookModels.HookStatus hook : status.hooks) {
            contentContainer.addView(buildHookCard(hook));
        }
    }

    private View buildHookCard(final HookModels.HookStatus hook) {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.HORIZONTAL);
        card.setGravity(Gravity.CENTER_VERTICAL);
        card.setBackground(UiHelper.oemCard(this));
        card.setPadding(UiHelper.dp(this, 20), UiHelper.dp(this, 16), UiHelper.dp(this, 20), UiHelper.dp(this, 16));
        LinearLayout.LayoutParams cLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        cLp.bottomMargin = UiHelper.dp(this, 12);
        card.setLayoutParams(cLp);

        // Info column
        LinearLayout info = new LinearLayout(this);
        info.setOrientation(LinearLayout.VERTICAL);
        info.setLayoutParams(new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        LinearLayout titleRow = new LinearLayout(this);
        titleRow.setOrientation(LinearLayout.HORIZONTAL);
        titleRow.setGravity(Gravity.CENTER_VERTICAL);
        titleRow.addView(UiHelper.label(this, hook.displayName(), 20f, Color.WHITE));

        TextView badge = UiHelper.hookStateBadge(this, hook.state, hook.enabled, hook.tripped);
        LinearLayout.LayoutParams bLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        bLp.setMarginStart(UiHelper.dp(this, 12));
        titleRow.addView(badge, bLp);

        if (!hook.hasMeta) {
            TextView leg = UiHelper.badge(this, "Legacy",
                    getColor(R.color.fm_status_info), getColor(R.color.fm_status_info_bg));
            LinearLayout.LayoutParams lLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            lLp.setMarginStart(UiHelper.dp(this, 8));
            titleRow.addView(leg, lLp);
        }
        info.addView(titleRow);

        String metaLine = hook.id
                + (!hook.version.isEmpty() ? "  •  v" + hook.version : "")
                + (!hook.target.isEmpty() ? "  •  " + hook.target : "")
                + (hook.crashes > 0 ? "  •  сбоев: " + hook.crashes : "");
        TextView tvMeta = UiHelper.label(this, metaLine, 13f, getColor(R.color.fm_text_secondary));
        LinearLayout.LayoutParams mLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        mLp.topMargin = UiHelper.dp(this, 4);
        info.addView(tvMeta, mLp);

        if (hook.description != null && !hook.description.isEmpty()) {
            TextView tvDesc = UiHelper.label(this, hook.description, 14f, getColor(R.color.fm_text_body));
            tvDesc.setMaxLines(2);
            LinearLayout.LayoutParams dLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            dLp.topMargin = UiHelper.dp(this, 4);
            info.addView(tvDesc, dLp);
        }
        card.addView(info);

        // Right controls: Reset trip (if tripped), Params, Switch
        LinearLayout controls = new LinearLayout(this);
        controls.setOrientation(LinearLayout.HORIZONTAL);
        controls.setGravity(Gravity.CENTER_VERTICAL);

        if (hook.tripped) {
            Button btnReset = UiHelper.dangerButton(this, getString(R.string.action_reset_trip), v -> {
                client.runAsync(() -> {
                    client.resetTrip(hook.id);
                    return null;
                }, simpleCallback("Circuit breaker сброшен: " + hook.id));
            });
            LinearLayout.LayoutParams rLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            rLp.setMarginEnd(UiHelper.dp(this, 10));
            controls.addView(btnReset, rLp);
        }

        Button btnDetail = UiHelper.secondaryButton(this, getString(R.string.action_settings), v -> openHookDialog(hook));
        LinearLayout.LayoutParams dtLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        dtLp.setMarginEnd(UiHelper.dp(this, 14));
        controls.addView(btnDetail, dtLp);

        Switch sw = new Switch(this);
        sw.setShowText(false);
        sw.setSwitchMinWidth(VoyahOemTokens.dp2px(this, 72));
        sw.setTrackResource(dev.anomalyy.voyahlibui.R.drawable.voyah_oem_switch_track);
        sw.setThumbResource(dev.anomalyy.voyahlibui.R.drawable.voyah_oem_switch_thumb);
        sw.setTrackTintList(null);
        sw.setThumbTintList(null);
        sw.setChecked(hook.enabled);
        sw.setOnCheckedChangeListener((buttonView, isChecked) -> {
            buttonView.setEnabled(false);
            client.runAsync(() -> {
                if (isChecked) {
                    client.enableHook(hook.id);
                } else {
                    client.disableHook(hook.id);
                }
                return null;
            }, new FridaDaemonClient.Callback<Void>() {
                @Override
                public void onSuccess(Void result) {
                    buttonView.setEnabled(true);
                    toast((isChecked ? "Включён: " : "Отключён: ") + hook.displayName());
                    refreshStatus(true);
                }

                @Override
                public void onError(FridaDaemonClient.IpcException error) {
                    buttonView.setEnabled(true);
                    toast(error.getMessage());
                    refreshStatus(true);
                }
            });
        });
        controls.addView(sw);
        card.addView(controls);

        card.setClickable(true);
        card.setOnClickListener(v -> openHookDialog(hook));
        return card;
    }

    private void openHookDialog(HookModels.HookStatus hook) {
        activeHookDialog = new HookDetailDialog(this, hook, new HookDetailDialog.Actions() {
            @Override
            public void onSaveAndReload(HookModels.HookStatus h, HookModels.HookConfig config) {
                client.runAsync(() -> {
                    client.setConfig(h.id, config);
                    client.reloadHook(h.id);
                    return null;
                }, simpleCallback("Настройки сохранены и применены: " + h.displayName()));
            }

            @Override
            public void onReload(HookModels.HookStatus h) {
                client.runAsync(() -> {
                    client.reloadHook(h.id);
                    return null;
                }, simpleCallback("Хук перезагружен: " + h.displayName()));
            }

            @Override
            public void onResetTrip(HookModels.HookStatus h) {
                client.runAsync(() -> {
                    client.resetTrip(h.id);
                    return null;
                }, simpleCallback("Circuit breaker сброшен: " + h.id));
            }

            @Override
            public void onOpenLogs(HookModels.HookStatus h) {
                selectedLogSource = h.id;
                switchTab(TAB_LOGS);
            }
        });
        activeHookDialog.show(rootHost);
    }

    // =========================================================================
    // Tab 2: Инструменты (Apple Music 7.0.3 Wizard)
    // =========================================================================

    private void renderToolsTab() {
        String installedAmVer = getInstalledPackageVersion(APPLE_MUSIC_PKG);
        boolean amInstalled = installedAmVer != null;
        boolean amVersionOk = APPLE_MUSIC_REQUIRED_VER.equals(installedAmVer);
        boolean lacksCapDac = (status.capKnown && !status.capDacOverride)
                || (amSession.capKnown && !amSession.capDacOverride);

        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackground(UiHelper.oemCard(this));
        int pad = UiHelper.dp(this, 24);
        card.setPadding(pad, pad, pad, pad);

        // Card header
        LinearLayout top = new LinearLayout(this);
        top.setOrientation(LinearLayout.HORIZONTAL);
        top.setGravity(Gravity.CENTER_VERTICAL);
        ImageView musicIc = UiHelper.icon(this, R.drawable.ic_music, 32, VoyahOemTokens.COLOR_TILE_ACTIVE);
        top.addView(musicIc);

        LinearLayout topText = new LinearLayout(this);
        topText.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams ttLp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        ttLp.setMarginStart(UiHelper.dp(this, 14));
        topText.setLayoutParams(ttLp);
        topText.addView(UiHelper.label(this, getString(R.string.am_title), 22f, Color.WHITE));
        topText.addView(UiHelper.label(this,
                "Одноразовая сессия входа через временный инъектор (не попадает в hooks.d/, автостоп через 15 мин)",
                13f, getColor(R.color.fm_text_secondary)));
        top.addView(topText);

        TextView amBadge;
        if (!amInstalled) {
            amBadge = UiHelper.badge(this, "Не установлено",
                    getColor(R.color.fm_status_danger), getColor(R.color.fm_status_danger_bg));
        } else if (amVersionOk) {
            amBadge = UiHelper.badge(this, "v" + installedAmVer + " OK",
                    getColor(R.color.fm_status_ok), getColor(R.color.fm_status_ok_bg));
        } else {
            amBadge = UiHelper.badge(this, "v" + installedAmVer + " ≠ " + APPLE_MUSIC_REQUIRED_VER,
                    getColor(R.color.fm_status_warn), getColor(R.color.fm_status_warn_bg));
        }
        top.addView(amBadge);
        card.addView(top);

        // CAP_DAC_OVERRIDE warning
        if (lacksCapDac) {
            LinearLayout warnBox = new LinearLayout(this);
            warnBox.setOrientation(LinearLayout.HORIZONTAL);
            warnBox.setGravity(Gravity.CENTER_VERTICAL);
            warnBox.setBackground(UiHelper.roundRect(getColor(R.color.fm_status_warn_bg), UiHelper.dp(this, 14)));
            warnBox.setPadding(UiHelper.dp(this, 16), UiHelper.dp(this, 12), UiHelper.dp(this, 16), UiHelper.dp(this, 12));
            LinearLayout.LayoutParams wLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            wLp.topMargin = UiHelper.dp(this, 16);
            warnBox.addView(UiHelper.icon(this, R.drawable.ic_warning, 22, getColor(R.color.fm_status_warn)));
            TextView wTv = UiHelper.label(this,
                    "У демона нет CAP_DAC_OVERRIDE — автоматическая очистка кэша Apple Music может быть недоступна. "
                            + "При ошибке входа очистите кэш вручную в настройках приложения.",
                    13f, getColor(R.color.fm_status_warn));
            LinearLayout.LayoutParams wtLp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
            wtLp.setMarginStart(UiHelper.dp(this, 12));
            warnBox.addView(wTv, wtLp);
            card.addView(warnBox, wLp);
        }

        // Session timer box
        LinearLayout sessionBox = new LinearLayout(this);
        sessionBox.setOrientation(LinearLayout.HORIZONTAL);
        sessionBox.setGravity(Gravity.CENTER_VERTICAL);
        sessionBox.setBackground(UiHelper.roundRect(getColor(R.color.fm_bg_card_solid), UiHelper.dp(this, 16)));
        sessionBox.setPadding(UiHelper.dp(this, 20), UiHelper.dp(this, 16), UiHelper.dp(this, 20), UiHelper.dp(this, 16));
        LinearLayout.LayoutParams sbLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        sbLp.topMargin = UiHelper.dp(this, 16);

        LinearLayout sInfo = new LinearLayout(this);
        sInfo.setOrientation(LinearLayout.VERTICAL);
        sInfo.setLayoutParams(new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        sInfo.addView(UiHelper.label(this,
                amSession.active ? "Сессия фикса активна" : "Сессия не запущена",
                16f, amSession.active ? getColor(R.color.fm_status_ok) : Color.WHITE));
        String detail = amSession.active
                ? "PID инъектора: " + amSession.pid + (amSession.warning != null && !amSession.warning.isEmpty() ? "  •  " + amSession.warning : "")
                : (amSession.message != null && !amSession.message.isEmpty() ? amSession.message : "Нажмите «Запустить фикс входа», затем авторизуйтесь в Apple Music.");
        sInfo.addView(UiHelper.label(this, detail, 13f, getColor(R.color.fm_text_secondary)));
        sessionBox.addView(sInfo);

        TextView tvTimer = UiHelper.label(this,
                amSession.active ? UiHelper.formatDuration(amSession.remainingSec) : "15:00",
                32f, amSession.active ? VoyahOemTokens.COLOR_TILE_ACTIVE : getColor(R.color.fm_text_muted));
        sessionBox.addView(tvTimer);
        card.addView(sessionBox, sbLp);

        // Actions
        LinearLayout actions = new LinearLayout(this);
        actions.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams aLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        aLp.topMargin = UiHelper.dp(this, 18);

        Button btnStart = UiHelper.primaryButton(this, amBusy ? "Запуск…" : getString(R.string.am_start), v -> startAmFix());
        btnStart.setEnabled(!amBusy && !amSession.active && daemonConnected);
        actions.addView(btnStart);

        Button btnStop = UiHelper.dangerButton(this, getString(R.string.am_stop), v -> stopAmFix());
        btnStop.setEnabled(!amBusy && daemonConnected);
        LinearLayout.LayoutParams stLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        stLp.setMarginStart(UiHelper.dp(this, 12));
        actions.addView(btnStop, stLp);

        Button btnCheck = UiHelper.secondaryButton(this, getString(R.string.am_check), v -> refreshAmStatus());
        LinearLayout.LayoutParams ckLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        ckLp.setMarginStart(UiHelper.dp(this, 12));
        actions.addView(btnCheck, ckLp);

        card.addView(actions, aLp);

        // Instructions
        TextView steps = UiHelper.label(this,
                "1. Убедитесь, что установлен Apple Music версии 7.0.3.\n"
                        + "2. Нажмите «Запустить фикс входа» (запустится временный инъектор с таймером 15 минут).\n"
                        + "3. Откройте Apple Music и выполните вход в аккаунт.\n"
                        + "4. После входа нажмите «Остановить и вернуть сток» (или дождитесь автостопа).",
                14f, getColor(R.color.fm_text_body));
        steps.setLineSpacing(0f, 1.35f);
        LinearLayout.LayoutParams stepsLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        stepsLp.topMargin = UiHelper.dp(this, 20);
        card.addView(steps, stepsLp);

        contentContainer.addView(card);
    }

    private void startAmFix() {
        amBusy = true;
        renderActiveTab();
        client.runAsync(client::amStart, new FridaDaemonClient.Callback<HookModels.AmSession>() {
            @Override
            public void onSuccess(HookModels.AmSession result) {
                amBusy = false;
                amSession = result;
                scheduleAmCountdown();
                renderActiveTab();
                if (result.warning != null && !result.warning.isEmpty()) {
                    toast("Запущено с предупреждением: " + result.warning);
                } else {
                    toast("Фикс входа Apple Music запущен (15 мин)");
                }
            }

            @Override
            public void onError(FridaDaemonClient.IpcException error) {
                amBusy = false;
                renderActiveTab();
                toast("AM_START: " + error.getMessage());
            }
        });
    }

    private void stopAmFix() {
        amBusy = true;
        renderActiveTab();
        client.runAsync(client::amStop, new FridaDaemonClient.Callback<HookModels.AmSession>() {
            @Override
            public void onSuccess(HookModels.AmSession result) {
                amBusy = false;
                amSession = result;
                uiHandler.removeCallbacks(amCountdownTick);
                renderActiveTab();
                toast("Apple Music остановлен и возвращён в стоковый режим");
            }

            @Override
            public void onError(FridaDaemonClient.IpcException error) {
                amBusy = false;
                renderActiveTab();
                toast("AM_STOP: " + error.getMessage());
            }
        });
    }

    // =========================================================================
    // Tab 3: Логи и статус
    // =========================================================================

    private void renderLogsTab() {
        // System Status Grid Card
        LinearLayout statusCard = new LinearLayout(this);
        statusCard.setOrientation(LinearLayout.VERTICAL);
        statusCard.setBackground(UiHelper.oemCard(this));
        statusCard.setPadding(UiHelper.dp(this, 20), UiHelper.dp(this, 16), UiHelper.dp(this, 20), UiHelper.dp(this, 16));
        LinearLayout.LayoutParams scLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        scLp.bottomMargin = UiHelper.dp(this, 14);

        LinearLayout gridRow1 = new LinearLayout(this);
        gridRow1.setOrientation(LinearLayout.HORIZONTAL);
        gridRow1.addView(statusMetric("supervisor.sh",
                status.supervisorRunning ? "Running (PID " + status.supervisorPid + ")" : "Stopped",
                status.supervisorRunning ? getColor(R.color.fm_status_ok) : getColor(R.color.fm_status_danger)));
        gridRow1.addView(statusMetric("fridamgrd",
                daemonConnected ? "v" + status.daemonVersion + " (PID " + status.daemonPid + ", " + UiHelper.formatUptime(status.uptimeSec) + ")" : "Offline",
                daemonConnected ? getColor(R.color.fm_status_ok) : getColor(R.color.fm_status_danger)));
        gridRow1.addView(statusMetric("Core version", status.coreVersion, Color.WHITE));
        statusCard.addView(gridRow1);

        LinearLayout gridRow2 = new LinearLayout(this);
        gridRow2.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams g2Lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        g2Lp.topMargin = UiHelper.dp(this, 12);
        gridRow2.addView(statusMetric("SELinux", status.selinux,
                "Permissive".equalsIgnoreCase(status.selinux) ? getColor(R.color.fm_status_ok) : getColor(R.color.fm_status_warn)));
        gridRow2.addView(statusMetric("boot-hooks.d", status.bootHooksSupported ? "Поддерживается" : "Нет",
                status.bootHooksSupported ? getColor(R.color.fm_status_ok) : getColor(R.color.fm_status_warn)));
        gridRow2.addView(statusMetric("safe_mode (внешний)", status.safeMode ? "АКТИВЕН" : "Выключен",
                status.safeMode ? getColor(R.color.fm_status_warn) : Color.WHITE));
        statusCard.addView(gridRow2, g2Lp);

        contentContainer.addView(statusCard, scLp);

        // Global killswitch row (VoyahOledToggleRow + VoyahOemConfirmDialog)
        LinearLayout ksWrap = new LinearLayout(this);
        ksWrap.setOrientation(LinearLayout.VERTICAL);
        ksWrap.setBackground(UiHelper.roundRect(getColor(R.color.fm_bg_card_solid), UiHelper.dp(this, 18)));
        LinearLayout.LayoutParams kwLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        kwLp.bottomMargin = UiHelper.dp(this, 14);

        VoyahOledToggleRow ksRow = new VoyahOledToggleRow(this);
        ksRow.setTitle("Глобальный killswitch");
        ksRow.setSubtitle("Управляет /data/local/tmp/voyahmods.disable (чужой voyah_safe_mode не изменяется)");
        ksRow.setCheckedSilently(status.killswitch);
        ksRow.setOnCheckedChangeListener((row, isChecked) -> {
            row.setCheckedSilently(!isChecked); // wait for confirm
            new VoyahOemConfirmDialog(this)
                    .setTitle(isChecked ? "Включить killswitch?" : "Выключить killswitch?")
                    .setMessage(isChecked
                            ? "Все активные хуки Frida будут остановлены до отключения killswitch."
                            : "Supervisor возобновит работу включённых хуков.")
                    .setCancelButton(getString(R.string.action_cancel), null)
                    .setConfirmButton(getString(R.string.action_confirm), unused -> {
                        client.runAsync(() -> {
                            client.setKillswitch(isChecked);
                            return null;
                        }, simpleCallback(isChecked ? "Killswitch включён" : "Killswitch выключен"));
                    })
                    .show(rootHost);
        });
        ksWrap.addView(ksRow);
        contentContainer.addView(ksWrap, kwLp);

        // Log Viewer Card
        LinearLayout logCard = new LinearLayout(this);
        logCard.setOrientation(LinearLayout.VERTICAL);
        logCard.setBackground(UiHelper.oemCard(this));
        logCard.setPadding(UiHelper.dp(this, 20), UiHelper.dp(this, 16), UiHelper.dp(this, 20), UiHelper.dp(this, 16));

        // Source chips
        HorizontalScrollView srcScroll = new HorizontalScrollView(this);
        srcScroll.setHorizontalScrollBarEnabled(false);
        LinearLayout srcRow = new LinearLayout(this);
        srcRow.setOrientation(LinearLayout.HORIZONTAL);
        List<String> sources = new ArrayList<>();
        sources.add("supervisor");
        sources.add("fridamgrd");
        for (HookModels.HookStatus h : status.hooks) {
            if (!sources.contains(h.id)) {
                sources.add(h.id);
            }
        }
        for (String src : sources) {
            TextView chip = UiHelper.pillChip(this, src, src.equals(selectedLogSource), v -> {
                selectedLogSource = src;
                refreshLog();
            });
            LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            clp.setMarginEnd(UiHelper.dp(this, 8));
            srcRow.addView(chip, clp);
        }
        srcScroll.addView(srcRow);
        logCard.addView(srcScroll);

        // Level filter + actions row
        LinearLayout ctrlRow = new LinearLayout(this);
        ctrlRow.setOrientation(LinearLayout.HORIZONTAL);
        ctrlRow.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams crLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        crLp.topMargin = UiHelper.dp(this, 12);
        crLp.bottomMargin = UiHelper.dp(this, 12);

        String[] levels = {"all", "error", "info", "debug"};
        for (String lvl : levels) {
            TextView chip = UiHelper.pillChip(this, lvl.toUpperCase(), lvl.equals(selectedLogLevel), v -> {
                selectedLogLevel = lvl;
                refreshLog();
            });
            LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            clp.setMarginEnd(UiHelper.dp(this, 8));
            ctrlRow.addView(chip, clp);
        }

        ctrlRow.addView(new View(this), new LinearLayout.LayoutParams(0, 1, 1f));

        TextView tvSize = UiHelper.label(this, UiHelper.formatBytes(lastLog.sizeBytes),
                12f, getColor(R.color.fm_text_secondary));
        LinearLayout.LayoutParams szLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        szLp.setMarginEnd(UiHelper.dp(this, 12));
        ctrlRow.addView(tvSize, szLp);

        Button btnRefLog = UiHelper.secondaryButton(this, getString(R.string.action_refresh), v -> refreshLog());
        ctrlRow.addView(btnRefLog);

        Button btnClearLog = UiHelper.dangerButton(this, getString(R.string.action_clear), v -> {
            new VoyahOemConfirmDialog(this)
                    .setTitle("Очистить лог «" + selectedLogSource + "»?")
                    .setMessage("Файл будет усечён на месте (copytruncate-safe).")
                    .setCancelButton(getString(R.string.action_cancel), null)
                    .setConfirmButton(getString(R.string.action_clear), unused -> {
                        client.runAsync(() -> {
                            client.clearLog(selectedLogSource);
                            return null;
                        }, new FridaDaemonClient.Callback<Void>() {
                            @Override
                            public void onSuccess(Void result) {
                                toast("Лог очищен: " + selectedLogSource);
                                refreshLog();
                            }

                            @Override
                            public void onError(FridaDaemonClient.IpcException error) {
                                toast(error.getMessage());
                            }
                        });
                    })
                    .show(rootHost);
        });
        LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        clp.setMarginStart(UiHelper.dp(this, 10));
        ctrlRow.addView(btnClearLog, clp);

        logCard.addView(ctrlRow, crLp);

        // Log output box
        TextView tvLog = new TextView(this);
        tvLog.setTypeface(Typeface.MONOSPACE);
        tvLog.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f);
        tvLog.setTextIsSelectable(true);
        tvLog.setBackground(UiHelper.roundRect(getColor(R.color.fm_bg_log), UiHelper.dp(this, 14)));
        tvLog.setPadding(UiHelper.dp(this, 14), UiHelper.dp(this, 12), UiHelper.dp(this, 14), UiHelper.dp(this, 12));
        tvLog.setMinHeight(UiHelper.dp(this, 220));
        tvLog.setText(formatLogLines(lastLog.lines));
        logCard.addView(tvLog);

        contentContainer.addView(logCard);
    }

    private View statusMetric(String title, String value, int valueColor) {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setLayoutParams(new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        box.addView(UiHelper.label(this, title, 12f, getColor(R.color.fm_text_secondary)));
        TextView tv = UiHelper.label(this, value, 16f, valueColor);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = UiHelper.dp(this, 3);
        box.addView(tv, lp);
        return box;
    }

    private CharSequence formatLogLines(List<String> lines) {
        if (lines == null || lines.isEmpty()) {
            return "Лог пуст.";
        }
        SpannableStringBuilder sb = new SpannableStringBuilder();
        for (int i = 0; i < lines.size(); i++) {
            String line = lines.get(i);
            int start = sb.length();
            sb.append(line);
            int color = getColor(R.color.fm_text_body);
            String upper = line.toUpperCase();
            if (upper.contains("|ERROR|") || upper.contains("[ERR]") || upper.contains("TRIPPED")) {
                color = getColor(R.color.fm_status_danger);
            } else if (upper.contains("|WARN|") || upper.contains("WARNING")) {
                color = getColor(R.color.fm_status_warn);
            } else if (upper.contains("|DEBUG|")) {
                color = getColor(R.color.fm_text_muted);
            }
            sb.setSpan(new ForegroundColorSpan(color), start, sb.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            if (i + 1 < lines.size()) sb.append('\n');
        }
        return sb;
    }

    // =========================================================================
    // Tab 4: Обновления (3 layers: APK / Core / Хуки)
    // =========================================================================

    private void renderOtaTab() {
        // Top check card
        LinearLayout headCard = new LinearLayout(this);
        headCard.setOrientation(LinearLayout.HORIZONTAL);
        headCard.setGravity(Gravity.CENTER_VERTICAL);
        headCard.setBackground(UiHelper.oemCard(this));
        headCard.setPadding(UiHelper.dp(this, 20), UiHelper.dp(this, 16), UiHelper.dp(this, 20), UiHelper.dp(this, 16));
        LinearLayout.LayoutParams hLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        hLp.bottomMargin = UiHelper.dp(this, 14);

        LinearLayout ht = new LinearLayout(this);
        ht.setOrientation(LinearLayout.VERTICAL);
        ht.setLayoutParams(new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        ht.addView(UiHelper.label(this, "Источник обновлений", 18f, Color.WHITE));
        ht.addView(UiHelper.label(this, FridaDaemonClient.TRUSTED_OTA_ORIGIN, 12.5f, getColor(R.color.fm_text_secondary)));
        headCard.addView(ht);

        if (otaReport != null && otaReport.signaturePresent) {
            TextView sig = UiHelper.badge(this,
                    otaReport.signatureVerified ? "Ed25519 OK" : "Без подписи / неверна",
                    otaReport.signatureVerified ? getColor(R.color.fm_status_ok) : getColor(R.color.fm_status_warn),
                    otaReport.signatureVerified ? getColor(R.color.fm_status_ok_bg) : getColor(R.color.fm_status_warn_bg));
            LinearLayout.LayoutParams sLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            sLp.setMarginEnd(UiHelper.dp(this, 12));
            headCard.addView(sig, sLp);
        }

        Button btnCheck = UiHelper.primaryButton(this, otaBusy ? "Проверка…" : "Проверить обновления", v -> checkOta());
        btnCheck.setEnabled(!otaBusy && daemonConnected);
        headCard.addView(btnCheck);
        contentContainer.addView(headCard, hLp);

        if (otaReport == null) {
            LinearLayout empty = new LinearLayout(this);
            empty.setOrientation(LinearLayout.VERTICAL);
            empty.setGravity(Gravity.CENTER);
            empty.setBackground(UiHelper.oemCard(this));
            empty.setPadding(UiHelper.dp(this, 24), UiHelper.dp(this, 36), UiHelper.dp(this, 24), UiHelper.dp(this, 36));
            empty.addView(UiHelper.label(this, "Нажмите «Проверить обновления»", 18f, Color.WHITE));
            empty.addView(UiHelper.label(this,
                    "Обновления разделены на 3 независимых слоя: APK, Core (ядро демона) и Хуки.",
                    13f, getColor(R.color.fm_text_secondary)));
            contentContainer.addView(empty);
            return;
        }

        // Layer 1: APK
        if (otaReport.apk != null) {
            HookModels.OtaApk apk = otaReport.apk;
            String cur = getOwnVersionName() + " (#" + getOwnVersionCode() + ")";
            String next = apk.versionName + " (#" + apk.versionCode + ")";
            boolean hasUpd = apk.updateAvailable || apk.versionCode > getOwnVersionCode();
            contentContainer.addView(otaLayerCard(
                    "Слой 1 — Приложение (APK)",
                    "Установлено: " + cur + "  →  Доступно: " + next,
                    apk.changelog,
                    hasUpd,
                    "Обновить APK",
                    () -> new VoyahOemConfirmDialog(this)
                            .setTitle("Обновить APK до " + apk.versionName + "?")
                            .setMessage("Пакет будет скачан с проверенного источника, проверен по SHA-256 и установлен через pm install -r.")
                            .setCancelButton(getString(R.string.action_cancel), null)
                            .setConfirmButton(getString(R.string.action_update), unused -> {
                                client.runAsync(client::otaUpdateApk,
                                        simpleCallback("Обновление APK запущено"));
                            })
                            .show(rootHost)
            ));
        }

        // Layer 2: Core
        if (otaReport.core != null) {
            HookModels.OtaCore core = otaReport.core;
            String cur = !core.localVersion.isEmpty() ? core.localVersion : status.coreVersion;
            String info = "Установлено: " + cur + "  →  Доступно: " + core.version
                    + (core.changedFiles.isEmpty() ? "" : "  •  Изменено файлов: " + core.changedFiles.size());
            contentContainer.addView(otaLayerCard(
                    "Слой 2 — Ядро (Core)",
                    info,
                    core.changelog,
                    core.updateAvailable,
                    "Обновить ядро",
                    () -> new VoyahOemConfirmDialog(this)
                            .setTitle("Обновить Core до " + core.version + "?")
                            .setMessage("Будут скачаны только изменённые файлы (SHA-256 diff), выполнена атомарная подмена с откатом при сбое.")
                            .setCancelButton(getString(R.string.action_cancel), null)
                            .setConfirmButton(getString(R.string.action_update), unused -> {
                                client.runAsync(client::otaUpdateCore,
                                        simpleCallback("Обновление ядра запущено"));
                            })
                            .show(rootHost)
            ));
        }

        // Layer 3: Hooks
        TextView hooksTitle = UiHelper.label(this, "Слой 3 — Хуки (" + otaReport.hooks.size() + ")",
                15f, getColor(R.color.fm_text_secondary));
        LinearLayout.LayoutParams htLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        htLp.topMargin = UiHelper.dp(this, 6);
        htLp.bottomMargin = UiHelper.dp(this, 8);
        contentContainer.addView(hooksTitle, htLp);

        for (final HookModels.OtaHook hk : otaReport.hooks) {
            String verInfo = (hk.installed ? "Установлен v" + hk.localVersion + " → " : "Не установлен • ")
                    + "v" + hk.version
                    + (!hk.target.isEmpty() ? "  •  " + hk.target : "")
                    + (!hk.compatibleFirmware.isEmpty() ? "  •  FW " + hk.compatibleFirmware : "");
            boolean actionNeeded = !hk.installed || hk.updateAvailable;
            contentContainer.addView(otaLayerCard(
                    hk.displayName(),
                    verInfo,
                    hk.description,
                    actionNeeded,
                    hk.installed ? getString(R.string.action_update) : getString(R.string.action_install),
                    () -> new VoyahOemConfirmDialog(this)
                            .setTitle((hk.installed ? "Обновить " : "Установить ") + hk.displayName() + "?")
                            .setMessage("Хук " + hk.id + " v" + hk.version + " будет проверен по SHA-256 и применён через reload без счётчика сбоев.")
                            .setCancelButton(getString(R.string.action_cancel), null)
                            .setConfirmButton(hk.installed ? getString(R.string.action_update) : getString(R.string.action_install), unused -> {
                                client.runAsync(() -> client.otaInstallHook(hk.id),
                                        simpleCallback("Хук установлен/обновлён: " + hk.displayName()));
                            })
                            .show(rootHost)
            ));
        }
    }

    private View otaLayerCard(String title, String subtitle, String changelog, boolean hasAction, String btnLabel, Runnable onAction) {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.HORIZONTAL);
        card.setGravity(Gravity.CENTER_VERTICAL);
        card.setBackground(UiHelper.oemCard(this));
        card.setPadding(UiHelper.dp(this, 20), UiHelper.dp(this, 16), UiHelper.dp(this, 20), UiHelper.dp(this, 16));
        LinearLayout.LayoutParams cLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        cLp.bottomMargin = UiHelper.dp(this, 10);
        card.setLayoutParams(cLp);

        LinearLayout info = new LinearLayout(this);
        info.setOrientation(LinearLayout.VERTICAL);
        info.setLayoutParams(new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        info.addView(UiHelper.label(this, title, 18f, Color.WHITE));
        info.addView(UiHelper.label(this, subtitle, 13f, getColor(R.color.fm_text_secondary)));
        if (changelog != null && !changelog.isEmpty()) {
            TextView cl = UiHelper.label(this, changelog, 13f, getColor(R.color.fm_text_body));
            LinearLayout.LayoutParams clLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            clLp.topMargin = UiHelper.dp(this, 6);
            info.addView(cl, clLp);
        }
        card.addView(info);

        if (hasAction) {
            Button btn = UiHelper.primaryButton(this, btnLabel, v -> {
                if (onAction != null) onAction.run();
            });
            card.addView(btn);
        } else {
            card.addView(UiHelper.badge(this, "Актуально",
                    getColor(R.color.fm_status_ok), getColor(R.color.fm_status_ok_bg)));
        }
        return card;
    }

    // =========================================================================
    // Helpers
    // =========================================================================

    private <T> FridaDaemonClient.Callback<T> simpleCallback(String successMsg) {
        return new FridaDaemonClient.Callback<T>() {
            @Override
            public void onSuccess(T result) {
                toast(successMsg);
                refreshStatus(true);
            }

            @Override
            public void onError(FridaDaemonClient.IpcException error) {
                toast(error.getMessage());
                refreshStatus(true);
            }
        };
    }

    private String getInstalledPackageVersion(String pkg) {
        try {
            PackageInfo pi = getPackageManager().getPackageInfo(pkg, 0);
            return pi.versionName != null ? pi.versionName : "unknown";
        } catch (PackageManager.NameNotFoundException e) {
            return null;
        }
    }

    private String getOwnVersionName() {
        try {
            PackageInfo pi = getPackageManager().getPackageInfo(getPackageName(), 0);
            return pi.versionName != null ? pi.versionName : "1.0.0";
        } catch (Exception e) {
            return "1.0.0";
        }
    }

    private int getOwnVersionCode() {
        try {
            PackageInfo pi = getPackageManager().getPackageInfo(getPackageName(), 0);
            return (int) pi.getLongVersionCode();
        } catch (Exception e) {
            return 1;
        }
    }

    private void toast(String msg) {
        if (msg == null || msg.isEmpty()) return;
        Toast.makeText(this, msg, Toast.LENGTH_SHORT).show();
    }
}
