package dev.anomalyy.fridahookmanager.ui;

import android.content.Context;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.StateListDrawable;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.SoundEffectConstants;
import android.view.View;
import android.widget.Button;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import dev.anomalyy.fridahookmanager.R;
import dev.anomalyy.voyahlibui.oem.VoyahOemTokens;

/**
 * Compact app-local UI builders built strictly on voyah-ui-lib tokens:
 * zero-stroke surfaces, sans-serif Regular, pill buttons, vector icons.
 */
public final class UiHelper {

    /** Global scale factor for VOYAH H53 1920x720 @ 160dpi automotive display. */
    public static final float UI_SCALE = 1.35f;

    private UiHelper() {}

    public static int dp(Context ctx, float dp) {
        return VoyahOemTokens.dp2px(ctx, dp * UI_SCALE);
    }

    public static GradientDrawable roundRect(int fillColor, float radiusPx) {
        GradientDrawable d = new GradientDrawable();
        d.setShape(GradientDrawable.RECTANGLE);
        d.setColor(fillColor);
        d.setCornerRadius(radiusPx);
        return d;
    }

    public static GradientDrawable oledCard(Context ctx, int fillColor, float radiusDp) {
        GradientDrawable d = roundRect(fillColor, dp(ctx, radiusDp));
        d.setStroke(Math.max(1, dp(ctx, 1)), ctx.getColor(R.color.voyah_oled_border_hairline));
        return d;
    }

    public static GradientDrawable oemCard(Context ctx) {
        return oledCard(ctx, ctx.getColor(R.color.voyah_oled_bg_surface), VoyahOemTokens.RADIUS_TILE_DP);
    }

    public static GradientDrawable solidCard(Context ctx, int color) {
        return oledCard(ctx, color, VoyahOemTokens.RADIUS_TILE_DP);
    }

    public static GradientDrawable dialogCard(Context ctx) {
        return oledCard(ctx, ctx.getColor(R.color.voyah_oled_bg_elevated), VoyahOemTokens.RADIUS_DIALOG_DP);
    }

    public static StateListDrawable pillButtonBg(Context ctx, int normalColor, int pressedColor) {
        float r = dp(ctx, VoyahOemTokens.RADIUS_PILL_DP);
        StateListDrawable sld = new StateListDrawable();
        sld.addState(new int[]{android.R.attr.state_pressed}, roundRect(pressedColor, r));
        sld.addState(new int[]{-android.R.attr.state_enabled}, roundRect(0x44878D9D, r));
        sld.addState(new int[]{}, roundRect(normalColor, r));
        return sld;
    }

    public static TextView label(Context ctx, String text, float sizeSp, int color) {
        TextView tv = new TextView(ctx);
        tv.setText(text != null ? text : "");
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, sizeSp * UI_SCALE);
        tv.setTextColor(color);
        tv.setTypeface(VoyahOemTokens.regularTypeface());
        return tv;
    }

    public static TextView badge(Context ctx, String text, int textColor, int bgColor) {
        TextView tv = label(ctx, text, 14f, textColor);
        tv.setSingleLine(true);
        tv.setGravity(Gravity.CENTER);
        tv.setPadding(dp(ctx, 12), dp(ctx, 4), dp(ctx, 12), dp(ctx, 4));
        tv.setBackground(roundRect(bgColor, dp(ctx, 12)));
        return tv;
    }

    public static TextView hookStateBadge(Context ctx, String state, boolean enabled, boolean tripped) {
        if (tripped || "tripped".equalsIgnoreCase(state)) {
            return badge(ctx, "TRIPPED", ctx.getColor(R.color.fm_status_danger), ctx.getColor(R.color.fm_status_danger_bg));
        }
        if ("active".equalsIgnoreCase(state)) {
            return badge(ctx, "Активен", ctx.getColor(R.color.fm_status_ok), ctx.getColor(R.color.fm_status_ok_bg));
        }
        if ("waiting_target".equalsIgnoreCase(state)) {
            return badge(ctx, "Ожидание", ctx.getColor(R.color.fm_status_warn), ctx.getColor(R.color.fm_status_warn_bg));
        }
        if ("legacy".equalsIgnoreCase(state)) {
            return badge(ctx, "Без описания", ctx.getColor(R.color.fm_status_info), ctx.getColor(R.color.fm_status_info_bg));
        }
        if ("error".equalsIgnoreCase(state)) {
            return badge(ctx, "Ошибка", ctx.getColor(R.color.fm_status_danger), ctx.getColor(R.color.fm_status_danger_bg));
        }
        if (!enabled || "disabled".equalsIgnoreCase(state)) {
            return badge(ctx, "Отключён", ctx.getColor(R.color.fm_status_neutral), ctx.getColor(R.color.fm_status_neutral_bg));
        }
        return badge(ctx, state != null ? state : "—", ctx.getColor(R.color.fm_status_neutral), ctx.getColor(R.color.fm_status_neutral_bg));
    }

    public static Button primaryButton(Context ctx, String text, View.OnClickListener onClick) {
        Button btn = makePillButton(ctx, text,
                VoyahOemTokens.COLOR_BTN_PRIMARY,
                0xFF006ECC,
                Color.WHITE,
                onClick);
        return btn;
    }

    public static Button secondaryButton(Context ctx, String text, View.OnClickListener onClick) {
        return makePillButton(ctx, text,
                ctx.getColor(R.color.voyah_oled_bg_track),
                ctx.getColor(R.color.voyah_oled_bg_hover),
                Color.WHITE,
                onClick);
    }

    public static Button dangerButton(Context ctx, String text, View.OnClickListener onClick) {
        return makePillButton(ctx, text,
                0xCCFF453A,
                0xFFFF453A,
                Color.WHITE,
                onClick);
    }

    private static Button makePillButton(Context ctx, String text, int normal, int pressed, int textColor, View.OnClickListener onClick) {
        Button btn = new Button(ctx);
        btn.setText(text);
        btn.setAllCaps(false);
        btn.setTypeface(VoyahOemTokens.regularTypeface());
        btn.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f * UI_SCALE);
        btn.setTextColor(textColor);
        btn.setStateListAnimator(null);
        btn.setBackground(pillButtonBg(ctx, normal, pressed));
        btn.setPadding(dp(ctx, 22), dp(ctx, 10), dp(ctx, 22), dp(ctx, 10));
        btn.setMinHeight(dp(ctx, 46));
        btn.setOnClickListener(v -> {
            v.playSoundEffect(SoundEffectConstants.CLICK);
            if (onClick != null) {
                onClick.onClick(v);
            }
        });
        return btn;
    }

    public static TextView pillChip(Context ctx, String text, boolean selected, View.OnClickListener onClick) {
        TextView tv = label(ctx, text, 14f, selected ? Color.WHITE : VoyahOemTokens.COLOR_TEXT_SEGMENT);
        tv.setGravity(Gravity.CENTER);
        tv.setSingleLine(true);
        tv.setPadding(dp(ctx, 16), dp(ctx, 8), dp(ctx, 16), dp(ctx, 8));
        tv.setBackground(roundRect(selected ? ctx.getColor(R.color.voyah_oled_accent_blue) : ctx.getColor(R.color.voyah_oled_bg_track), dp(ctx, 22)));
        tv.setClickable(true);
        tv.setFocusable(true);
        tv.setOnClickListener(v -> {
            v.playSoundEffect(SoundEffectConstants.CLICK);
            if (onClick != null) {
                onClick.onClick(v);
            }
        });
        return tv;
    }

    public static ImageView icon(Context ctx, int resId, int sizeDp, int tintColor) {
        ImageView iv = new ImageView(ctx);
        iv.setImageResource(resId);
        iv.setColorFilter(tintColor);
        iv.setScaleType(ImageView.ScaleType.FIT_CENTER);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(dp(ctx, sizeDp), dp(ctx, sizeDp));
        iv.setLayoutParams(lp);
        return iv;
    }

    public static View divider(Context ctx) {
        View v = new View(ctx);
        v.setBackgroundColor(ctx.getColor(R.color.fm_divider));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, Math.max(1, dp(ctx, 1)));
        v.setLayoutParams(lp);
        return v;
    }

    public static String formatDuration(int totalSec) {
        if (totalSec < 0) totalSec = 0;
        int m = totalSec / 60;
        int s = totalSec % 60;
        return String.format("%02d:%02d", m, s);
    }

    public static String formatBytes(long bytes) {
        if (bytes < 1024) return bytes + " B";
        if (bytes < 1024 * 1024) return String.format("%.1f KB", bytes / 1024.0);
        return String.format("%.2f MB", bytes / (1024.0 * 1024.0));
    }

    public static String formatUptime(long sec) {
        if (sec < 60) return sec + " с";
        long min = sec / 60;
        if (min < 60) return min + " мин";
        long h = min / 60;
        return h + " ч " + (min % 60) + " мин";
    }
}
