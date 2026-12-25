package dev.anomalyy.fridahookmanager.ui;

import android.content.Context;
import android.graphics.Color;
import android.text.InputFilter;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.SoundEffectConstants;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.util.LinkedHashMap;
import java.util.Map;

import dev.anomalyy.fridahookmanager.R;
import dev.anomalyy.fridahookmanager.model.HookModels;
import dev.anomalyy.voyahlibui.oem.VoyahOemTokens;
import dev.anomalyy.voyahlibui.oled.VoyahOledToggleRow;

/**
 * Modal overlay dialog for editing hook parameters (from <id>.meta.json) and logLevel,
 * styled with voyah-ui-lib OEM tokens (#D9090B0E scrim, #FF23272A 26dp card, zero stroke,
 * sans-serif Regular, vector close icon, Switch instead of CheckBox).
 */
public final class HookDetailDialog {

    public interface Actions {
        void onSaveAndReload(HookModels.HookStatus hook, HookModels.HookConfig config);
        void onReload(HookModels.HookStatus hook);
        void onResetTrip(HookModels.HookStatus hook);
        void onOpenLogs(HookModels.HookStatus hook);
    }

    private final Context context;
    private final HookModels.HookStatus hook;
    private final Actions actions;

    private View overlayView;
    private String selectedLogLevel;
    private final Map<String, Object> workingParams = new LinkedHashMap<>();

    public HookDetailDialog(Context context, HookModels.HookStatus hook, Actions actions) {
        this.context = context;
        this.hook = hook;
        this.actions = actions;
        this.selectedLogLevel = (hook.config != null && hook.config.logLevel != null)
                ? hook.config.logLevel.toLowerCase()
                : hook.defaultLogLevel;
        if (hook.config != null && hook.config.params != null) {
            this.workingParams.putAll(hook.config.params);
        }
        // Populate defaults for any missing meta params
        for (HookModels.HookParam p : hook.params) {
            if (!workingParams.containsKey(p.key) && p.defaultValue != null) {
                workingParams.put(p.key, p.defaultValue);
            }
        }
    }

    public void show(ViewGroup host) {
        if (host == null) return;
        dismiss();

        FrameLayout backdrop = new FrameLayout(context);
        backdrop.setBackgroundColor(VoyahOemTokens.COLOR_SCRIM);
        backdrop.setClickable(true);
        backdrop.setFocusable(true);
        backdrop.setOnClickListener(v -> {
            v.playSoundEffect(SoundEffectConstants.CLICK);
            dismiss();
        });

        LinearLayout card = new LinearLayout(context);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackground(UiHelper.dialogCard(context));
        int pad = UiHelper.dp(context, 28);
        card.setPadding(pad, UiHelper.dp(context, 24), pad, UiHelper.dp(context, 24));
        card.setClickable(true);
        card.setFocusable(true);

        FrameLayout.LayoutParams cardLp = new FrameLayout.LayoutParams(
                UiHelper.dp(context, 780),
                ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.CENTER);
        cardLp.topMargin = UiHelper.dp(context, 24);
        cardLp.bottomMargin = UiHelper.dp(context, 24);

        // Header row (no divider line beneath title per voyah-ui-lib DESIGN_GUIDELINES)
        LinearLayout header = new LinearLayout(context);
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setGravity(Gravity.CENTER_VERTICAL);

        LinearLayout titleBox = new LinearLayout(context);
        titleBox.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams tbLp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        titleBox.setLayoutParams(tbLp);

        LinearLayout titleLine = new LinearLayout(context);
        titleLine.setOrientation(LinearLayout.HORIZONTAL);
        titleLine.setGravity(Gravity.CENTER_VERTICAL);

        TextView tvTitle = UiHelper.label(context, hook.displayName(), 24f, Color.WHITE);
        titleLine.addView(tvTitle);

        TextView stateBadge = UiHelper.hookStateBadge(context, hook.state, hook.enabled, hook.tripped);
        LinearLayout.LayoutParams sbLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        sbLp.setMarginStart(UiHelper.dp(context, 12));
        titleLine.addView(stateBadge, sbLp);
        titleBox.addView(titleLine);

        String sub = hook.id
                + (!hook.version.isEmpty() ? "  •  v" + hook.version : "")
                + (!hook.target.isEmpty() ? "  •  " + hook.target : "")
                + (!hook.compatibleFirmware.isEmpty() ? "  •  FW " + hook.compatibleFirmware : "");
        TextView tvSub = UiHelper.label(context, sub, 13f, context.getColor(R.color.fm_text_secondary));
        LinearLayout.LayoutParams subLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        subLp.topMargin = UiHelper.dp(context, 4);
        titleBox.addView(tvSub, subLp);
        header.addView(titleBox);

        ImageView btnClose = UiHelper.icon(context, dev.anomalyy.voyahlibui.R.drawable.voyah_ic_close_oem, 28, Color.WHITE);
        int closePad = UiHelper.dp(context, 10);
        btnClose.setPadding(closePad, closePad, closePad, closePad);
        btnClose.setBackground(UiHelper.roundRect(0x28FFFFFF, UiHelper.dp(context, 22)));
        LinearLayout.LayoutParams closeLp = new LinearLayout.LayoutParams(UiHelper.dp(context, 44), UiHelper.dp(context, 44));
        btnClose.setLayoutParams(closeLp);
        btnClose.setClickable(true);
        btnClose.setFocusable(true);
        btnClose.setOnClickListener(v -> {
            v.playSoundEffect(SoundEffectConstants.CLICK);
            dismiss();
        });
        header.addView(btnClose);
        card.addView(header);

        // Scrollable body
        ScrollView scroll = new ScrollView(context);
        scroll.setVerticalScrollBarEnabled(true);
        LinearLayout.LayoutParams scrollLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f);
        scrollLp.topMargin = UiHelper.dp(context, 16);
        scroll.setLayoutParams(scrollLp);

        LinearLayout body = new LinearLayout(context);
        body.setOrientation(LinearLayout.VERTICAL);

        if (hook.description != null && !hook.description.isEmpty()) {
            TextView tvDesc = UiHelper.label(context, hook.description, 15f, context.getColor(R.color.fm_text_body));
            tvDesc.setLineSpacing(0f, 1.2f);
            LinearLayout.LayoutParams dLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            dLp.bottomMargin = UiHelper.dp(context, 14);
            body.addView(tvDesc, dLp);
        }

        // Runtime metrics row
        LinearLayout metrics = new LinearLayout(context);
        metrics.setOrientation(LinearLayout.HORIZONTAL);
        metrics.setBackground(UiHelper.oemCard(context));
        metrics.setPadding(UiHelper.dp(context, 16), UiHelper.dp(context, 12), UiHelper.dp(context, 16), UiHelper.dp(context, 12));
        metrics.addView(metricCell("Target PID", hook.targetPid > 0 ? String.valueOf(hook.targetPid) : "—"));
        metrics.addView(metricCell("Injector PID", hook.injectorPid > 0 ? String.valueOf(hook.injectorPid) : "—"));
        metrics.addView(metricCell("Crashes", String.valueOf(hook.crashes)));
        metrics.addView(metricCell("Метаданные", hook.hasMeta ? "Да" : "Legacy"));
        LinearLayout.LayoutParams mLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        mLp.bottomMargin = UiHelper.dp(context, 16);
        body.addView(metrics, mLp);

        // Log level selector
        if (hook.logSupported) {
            body.addView(sectionHeader("Уровень логирования"));
            body.addView(buildLogLevelSelector());
        }

        // Dynamic parameters from meta.json
        body.addView(sectionHeader("Параметры хука"));
        if (hook.params.isEmpty()) {
            TextView empty = UiHelper.label(context,
                    hook.hasMeta ? "У этого хука нет настраиваемых параметров." : "Хук в режиме legacy (без .meta.json).",
                    14f, context.getColor(R.color.fm_text_secondary));
            empty.setPadding(UiHelper.dp(context, 4), UiHelper.dp(context, 6), 0, UiHelper.dp(context, 10));
            body.addView(empty);
        } else {
            for (HookModels.HookParam param : hook.params) {
                body.addView(buildParamControl(param));
            }
        }

        if (hook.rebootRequired) {
            TextView warn = UiHelper.label(context,
                    "Изменения этого хука могут потребовать перезагрузку ГУ.",
                    13f, context.getColor(R.color.fm_status_warn));
            warn.setPadding(0, UiHelper.dp(context, 8), 0, 0);
            body.addView(warn);
        }

        scroll.addView(body);
        card.addView(scroll);

        // Action footer
        LinearLayout footer = new LinearLayout(context);
        footer.setOrientation(LinearLayout.HORIZONTAL);
        footer.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams fLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        fLp.topMargin = UiHelper.dp(context, 18);

        Button btnLogs = UiHelper.secondaryButton(context, "Логи", v -> {
            dismiss();
            if (actions != null) actions.onOpenLogs(hook);
        });
        footer.addView(btnLogs);

        Button btnReload = UiHelper.secondaryButton(context, "Перезагрузить", v -> {
            dismiss();
            if (actions != null) actions.onReload(hook);
        });
        LinearLayout.LayoutParams rLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        rLp.setMarginStart(UiHelper.dp(context, 10));
        footer.addView(btnReload, rLp);

        if (hook.tripped) {
            Button btnReset = UiHelper.dangerButton(context, "Сбросить trip", v -> {
                dismiss();
                if (actions != null) actions.onResetTrip(hook);
            });
            LinearLayout.LayoutParams trLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            trLp.setMarginStart(UiHelper.dp(context, 10));
            footer.addView(btnReset, trLp);
        }

        View spacer = new View(context);
        footer.addView(spacer, new LinearLayout.LayoutParams(0, 1, 1f));

        Button btnSave = UiHelper.primaryButton(context, "Сохранить и применить", v -> {
            HookModels.HookConfig cfg = new HookModels.HookConfig();
            cfg.logLevel = selectedLogLevel;
            cfg.params.putAll(workingParams);
            dismiss();
            if (actions != null) actions.onSaveAndReload(hook, cfg);
        });
        footer.addView(btnSave);

        card.addView(footer, fLp);

        backdrop.addView(card, cardLp);
        overlayView = backdrop;
        host.addView(overlayView, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
    }

    public void dismiss() {
        if (overlayView != null) {
            if (overlayView.getParent() instanceof ViewGroup) {
                ((ViewGroup) overlayView.getParent()).removeView(overlayView);
            }
            overlayView = null;
        }
    }

    public boolean isShowing() {
        return overlayView != null && overlayView.getParent() != null;
    }

    private View metricCell(String label, String value) {
        LinearLayout cell = new LinearLayout(context);
        cell.setOrientation(LinearLayout.VERTICAL);
        cell.setLayoutParams(new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        cell.addView(UiHelper.label(context, label, 12f, context.getColor(R.color.fm_text_secondary)));
        TextView tv = UiHelper.label(context, value, 18f, Color.WHITE);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = UiHelper.dp(context, 2);
        cell.addView(tv, lp);
        return cell;
    }

    private View sectionHeader(String text) {
        TextView tv = UiHelper.label(context, text, 14f, context.getColor(R.color.fm_text_secondary));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = UiHelper.dp(context, 6);
        lp.bottomMargin = UiHelper.dp(context, 8);
        tv.setLayoutParams(lp);
        return tv;
    }

    private View buildLogLevelSelector() {
        String[] levels = {"off", "error", "info", "debug"};
        LinearLayout row = new LinearLayout(context);
        row.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams rLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        rLp.bottomMargin = UiHelper.dp(context, 16);
        row.setLayoutParams(rLp);

        TextView[] chips = new TextView[levels.length];
        for (int i = 0; i < levels.length; i++) {
            final String lvl = levels[i];
            boolean sel = lvl.equalsIgnoreCase(selectedLogLevel);
            TextView chip = UiHelper.pillChip(context, lvl.toUpperCase(), sel, v -> {
                selectedLogLevel = lvl;
                for (int j = 0; j < levels.length; j++) {
                    boolean active = levels[j].equalsIgnoreCase(selectedLogLevel);
                    chips[j].setBackground(UiHelper.roundRect(
                            active ? context.getColor(R.color.voyah_oled_accent_blue) : context.getColor(R.color.voyah_oled_bg_track),
                            UiHelper.dp(context, 22)));
                    chips[j].setTextColor(active ? Color.WHITE : VoyahOemTokens.COLOR_TEXT_SEGMENT);
                }
            });
            chips[i] = chip;
            LinearLayout.LayoutParams cLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            cLp.setMarginEnd(UiHelper.dp(context, 8));
            row.addView(chip, cLp);
        }
        return row;
    }

    private View buildParamControl(HookModels.HookParam param) {
        LinearLayout box = new LinearLayout(context);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setBackground(UiHelper.oemCard(context));
        int p = UiHelper.dp(context, 14);
        box.setPadding(p, UiHelper.dp(context, 12), p, UiHelper.dp(context, 12));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.bottomMargin = UiHelper.dp(context, 10);
        box.setLayoutParams(lp);

        if ("boolean".equals(param.type)) {
            VoyahOledToggleRow toggle = new VoyahOledToggleRow(context);
            toggle.setTitle(param.displayLabel());
            if (!param.description.isEmpty()) {
                toggle.setSubtitle(param.description);
            }
            boolean current = toBoolean(workingParams.get(param.key), toBoolean(param.defaultValue, false));
            toggle.setCheckedSilently(current);
            toggle.setOnCheckedChangeListener((row, isChecked) -> workingParams.put(param.key, isChecked));
            box.setPadding(0, 0, 0, 0);
            box.setBackground(UiHelper.roundRect(context.getColor(R.color.fm_bg_card_solid), UiHelper.dp(context, 16)));
            box.addView(toggle);
            return box;
        }

        box.addView(UiHelper.label(context, param.displayLabel(), 16f, Color.WHITE));
        if (!param.description.isEmpty()) {
            TextView desc = UiHelper.label(context, param.description, 13f, context.getColor(R.color.fm_text_secondary));
            LinearLayout.LayoutParams dlp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            dlp.topMargin = UiHelper.dp(context, 2);
            box.addView(desc, dlp);
        }

        if ("int".equals(param.type) || "integer".equals(param.type)) {
            final int[] val = {toInt(workingParams.get(param.key), toInt(param.defaultValue, param.min))};
            LinearLayout stepper = new LinearLayout(context);
            stepper.setOrientation(LinearLayout.HORIZONTAL);
            stepper.setGravity(Gravity.CENTER_VERTICAL);
            LinearLayout.LayoutParams sLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            sLp.topMargin = UiHelper.dp(context, 10);

            TextView tvVal = UiHelper.label(context, String.valueOf(val[0]), 20f, Color.WHITE);
            tvVal.setGravity(Gravity.CENTER);
            tvVal.setMinWidth(UiHelper.dp(context, 80));

            Button btnMinus = UiHelper.secondaryButton(context, "−", v -> {
                val[0] = Math.max(param.min, val[0] - param.step);
                workingParams.put(param.key, val[0]);
                tvVal.setText(String.valueOf(val[0]));
            });
            Button btnPlus = UiHelper.secondaryButton(context, "+", v -> {
                val[0] = Math.min(param.max, val[0] + param.step);
                workingParams.put(param.key, val[0]);
                tvVal.setText(String.valueOf(val[0]));
            });
            TextView range = UiHelper.label(context,
                    "Диапазон: " + param.min + " … " + param.max + " (шаг " + param.step + ")",
                    13f, context.getColor(R.color.fm_text_secondary));
            LinearLayout.LayoutParams rgLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            rgLp.setMarginStart(UiHelper.dp(context, 16));

            stepper.addView(btnMinus);
            stepper.addView(tvVal);
            stepper.addView(btnPlus);
            stepper.addView(range, rgLp);
            box.addView(stepper, sLp);
        } else if ("enum".equals(param.type) && !param.options.isEmpty()) {
            String cur = workingParams.get(param.key) != null ? String.valueOf(workingParams.get(param.key)) : param.options.get(0);
            LinearLayout optRow = new LinearLayout(context);
            optRow.setOrientation(LinearLayout.HORIZONTAL);
            LinearLayout.LayoutParams oLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            oLp.topMargin = UiHelper.dp(context, 10);

            TextView[] chips = new TextView[param.options.size()];
            for (int i = 0; i < param.options.size(); i++) {
                final String optVal = param.options.get(i);
                String optLabel = param.optionLabels.get(i);
                boolean sel = optVal.equals(cur);
                TextView chip = UiHelper.pillChip(context, optLabel, sel, v -> {
                    workingParams.put(param.key, optVal);
                    for (int j = 0; j < param.options.size(); j++) {
                        boolean active = param.options.get(j).equals(optVal);
                        chips[j].setBackground(UiHelper.roundRect(
                                active ? context.getColor(R.color.voyah_oled_accent_blue) : context.getColor(R.color.voyah_oled_bg_track),
                                UiHelper.dp(context, 22)));
                        chips[j].setTextColor(active ? Color.WHITE : VoyahOemTokens.COLOR_TEXT_SEGMENT);
                    }
                });
                chips[i] = chip;
                LinearLayout.LayoutParams cLp = new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                cLp.setMarginEnd(UiHelper.dp(context, 8));
                optRow.addView(chip, cLp);
            }
            box.addView(optRow, oLp);
        } else {
            EditText input = new EditText(context);
            input.setText(workingParams.get(param.key) != null ? String.valueOf(workingParams.get(param.key)) : "");
            input.setTextColor(Color.WHITE);
            input.setHintTextColor(context.getColor(R.color.fm_text_muted));
            input.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f);
            input.setTypeface(VoyahOemTokens.regularTypeface());
            input.setSingleLine(true);
            input.setBackground(UiHelper.roundRect(context.getColor(R.color.fm_bg_input), UiHelper.dp(context, 12)));
            input.setPadding(UiHelper.dp(context, 14), UiHelper.dp(context, 10), UiHelper.dp(context, 14), UiHelper.dp(context, 10));
            input.setFilters(new InputFilter[]{new InputFilter.LengthFilter(param.maxLength)});
            input.addTextChangedListener(new android.text.TextWatcher() {
                @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
                @Override public void onTextChanged(CharSequence s, int start, int before, int count) {}
                @Override public void afterTextChanged(android.text.Editable s) {
                    workingParams.put(param.key, s != null ? s.toString() : "");
                }
            });
            LinearLayout.LayoutParams iLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            iLp.topMargin = UiHelper.dp(context, 10);
            box.addView(input, iLp);
        }
        return box;
    }

    private static boolean toBoolean(Object val, boolean fallback) {
        if (val instanceof Boolean) return (Boolean) val;
        if (val instanceof String) return Boolean.parseBoolean((String) val);
        return fallback;
    }

    private static int toInt(Object val, int fallback) {
        if (val instanceof Number) return ((Number) val).intValue();
        if (val instanceof String) {
            try {
                return Integer.parseInt((String) val);
            } catch (NumberFormatException ignored) {
            }
        }
        return fallback;
    }
}
