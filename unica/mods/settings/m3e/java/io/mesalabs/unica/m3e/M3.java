/* Copyright (c) 2026 Rezoss
 * SPDX-License-Identifier: GPL-3.0-or-later */
package io.mesalabs.unica.m3e;

import android.app.Activity;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.PixelFormat;
import android.graphics.Typeface;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.LayerDrawable;
import android.graphics.drawable.RippleDrawable;
import android.graphics.drawable.StateListDrawable;
import android.provider.Settings;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowInsets;
import android.view.WindowManager;
import android.view.accessibility.AccessibilityNodeInfo;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Switch;
import android.widget.TextView;
import java.util.ArrayList;
import java.util.List;
import java.util.function.IntConsumer;

/**
 * Small Material 3 Expressive kit for UN1CA's own Settings screens (plain Views,
 * no Compose). Colours come from the system dynamic palette (wallpaper colours)
 * with fixed error/success roles. Honours the UN1CA Settings background
 * transparency option like the screens it replaces.
 */
public final class M3 {
    public static final int OK = 0, BAD = 1, OFF = 2, INFO = 3;
    public static final int FILLED = 0, TONAL = 1, OUTLINED = 2, TEXT = 3, DANGER = 4, TERTIARY = 5, ON_CARD = 6;
    public static final int TONE_SC = 0, TONE_OK = 1, TONE_BAD = 2, TONE_OFF = 3, TONE_TC = 4, TONE_ROW = 5;

    public final Activity a;
    public final boolean dark;
    public final int primary, onPrimary, pc, onPc, sc, onSc, tc, onTc, tertiary, onTertiary;
    public final int page, row, on, onVar, outline, outVar, sHigh, sTop;
    public final int error, onError, ec, onEc, ok, okc, onOkc;
    private final boolean transparent;
    private final int rowAlpha;
    private ScrollView scroll;

    public M3(Activity activity) {
        a = activity;
        dark = (a.getResources().getConfiguration().uiMode & 0x30) == 0x20;
        primary = sys(dark ? android.R.color.system_accent1_200 : android.R.color.system_accent1_600, dark ? 0xffaac7ff : 0xff415f91);
        onPrimary = sys(dark ? android.R.color.system_accent1_800 : android.R.color.system_accent1_0, dark ? 0xff0a305f : 0xffffffff);
        pc = sys(dark ? android.R.color.system_accent1_700 : android.R.color.system_accent1_100, dark ? 0xff284777 : 0xffd6e3ff);
        onPc = sys(dark ? android.R.color.system_accent1_100 : android.R.color.system_accent1_900, dark ? 0xffd6e3ff : 0xff001b3e);
        sc = sys(dark ? android.R.color.system_accent2_700 : android.R.color.system_accent2_100, dark ? 0xff3e4759 : 0xffdae2f9);
        onSc = sys(dark ? android.R.color.system_accent2_100 : android.R.color.system_accent2_900, dark ? 0xffdae2f9 : 0xff131c2b);
        tc = sys(dark ? android.R.color.system_accent3_700 : android.R.color.system_accent3_100, dark ? 0xff573e5c : 0xfffad8fd);
        onTc = sys(dark ? android.R.color.system_accent3_100 : android.R.color.system_accent3_900, dark ? 0xfffad8fd : 0xff28132e);
        tertiary = sys(dark ? android.R.color.system_accent3_200 : android.R.color.system_accent3_600, dark ? 0xffddbce0 : 0xff705575);
        onTertiary = sys(dark ? android.R.color.system_accent3_800 : android.R.color.system_accent3_0, dark ? 0xff3f2844 : 0xffffffff);
        page = sys(dark ? android.R.color.system_neutral1_900 : android.R.color.system_neutral1_50, dark ? 0xff111318 : 0xfff0f0f7);
        row = sys(dark ? android.R.color.system_neutral1_800 : android.R.color.system_neutral1_10, dark ? 0xff1f2227 : 0xffffffff);
        on = sys(dark ? android.R.color.system_neutral1_100 : android.R.color.system_neutral1_900, dark ? 0xffe2e2e9 : 0xff191c20);
        onVar = sys(dark ? android.R.color.system_neutral2_200 : android.R.color.system_neutral2_700, dark ? 0xffc4c6d0 : 0xff44474e);
        outline = sys(dark ? android.R.color.system_neutral2_400 : android.R.color.system_neutral2_500, dark ? 0xff8e9099 : 0xff74777f);
        outVar = sys(dark ? android.R.color.system_neutral2_700 : android.R.color.system_neutral2_200, dark ? 0xff44474e : 0xffc4c6d0);
        sHigh = sys(dark ? android.R.color.system_neutral1_700 : android.R.color.system_neutral1_100, dark ? 0xff282a2f : 0xffe7e8ee);
        sTop = sys(dark ? android.R.color.system_neutral2_700 : android.R.color.system_neutral2_100, dark ? 0xff33353a : 0xffe2e2e9);
        error = dark ? 0xffffb4ab : 0xffba1a1a;
        onError = dark ? 0xff690005 : 0xffffffff;
        ec = dark ? 0xff93000a : 0xffffdad6;
        onEc = dark ? 0xffffdad6 : 0xff410002;
        ok = dark ? 0xff96d68f : 0xff2e6b30;
        okc = dark ? 0xff155220 : 0xffb1f1a9;
        onOkc = dark ? 0xffb1f1a9 : 0xff002204;
        transparent = Settings.System.getInt(a.getContentResolver(), "unica_settings_bg_transparency_enabled", 0) != 0;
        int level = Math.max(70, Math.min(100, Settings.System.getInt(a.getContentResolver(), "unica_settings_bg_transparency_level", 70)));
        rowAlpha = transparent ? 255 - level * 255 / 100 : 255;
    }

    private int sys(int id, int fallback) {
        try {
            return a.getColor(id);
        } catch (RuntimeException missing) {
            return fallback;
        }
    }

    public int dp(float value) {
        return Math.round(value * a.getResources().getDisplayMetrics().density);
    }

    private int surface(int color) {
        return rowAlpha == 255 ? color : (color & 0xffffff) | (rowAlpha << 24);
    }

    // ------------------------------------------------------------------ page

    /** Window background, wallpaper transparency and a scrolling content column. */
    public LinearLayout scaffold(String title, String subtitle) {
        int keep = scroll == null ? 0 : scroll.getScrollY();
        applyWindow();
        scroll = new ScrollView(a);
        scroll.setFillViewport(true);
        LinearLayout content = new LinearLayout(a);
        content.setOrientation(LinearLayout.VERTICAL);
        content.setPadding(dp(12), 0, dp(12), dp(28));
        scroll.addView(content);
        a.setContentView(scroll);
        scroll.setOnApplyWindowInsetsListener((v, insets) -> {
            android.graphics.Insets bars = insets.getInsets(WindowInsets.Type.systemBars());
            v.setPadding(bars.left, bars.top, bars.right, bars.bottom);
            return insets;
        });
        if (title != null) {
            TextView heading = text(title, 32, on, true);
            heading.setAccessibilityHeading(true);
            heading.setPadding(dp(12), dp(20), dp(12), subtitle == null ? dp(20) : dp(4));
            content.addView(heading);
        }
        if (subtitle != null) {
            TextView sub = text(subtitle, 16, onVar, false);
            sub.setPadding(dp(12), 0, dp(12), dp(20));
            content.addView(sub);
        }
        if (keep > 0) scroll.post(() -> scroll.scrollTo(0, keep));
        return content;
    }

    public void applyWindow() {
        if (transparent) a.getWindow().addFlags(WindowManager.LayoutParams.FLAG_SHOW_WALLPAPER);
        else a.getWindow().clearFlags(WindowManager.LayoutParams.FLAG_SHOW_WALLPAPER);
        a.getWindow().setFormat(transparent ? PixelFormat.TRANSLUCENT : PixelFormat.OPAQUE);
        a.getWindow().setBackgroundDrawable(new ColorDrawable(transparent ? Color.TRANSPARENT : page));
    }

    // ------------------------------------------------------------------ text

    public TextView text(CharSequence value, float sp, int color, boolean bold) {
        TextView v = new TextView(a);
        v.setText(value);
        v.setTextSize(TypedValue.COMPLEX_UNIT_SP, sp);
        v.setTextColor(color);
        if (bold) v.setTypeface(Typeface.create(Typeface.DEFAULT, 600, false));
        v.setBreakStrategy(android.text.Layout.BREAK_STRATEGY_HIGH_QUALITY);
        return v;
    }

    /** Section header in the primary colour. */
    public TextView header(ViewGroup parent, String value) {
        TextView v = text(value, 14, primary, true);
        v.setAccessibilityHeading(true);
        v.setPadding(dp(8), dp(18), dp(8), dp(8));
        parent.addView(v);
        return v;
    }

    /** Supporting note with an info icon. */
    public TextView note(ViewGroup parent, String value) {
        TextView v = text(value, 13, onVar, false);
        Drawable info = icon("info", onVar, 18);
        if (info != null) {
            v.setCompoundDrawablesRelativeWithIntrinsicBounds(info, null, null, null);
            v.setCompoundDrawablePadding(dp(10));
        }
        v.setPadding(dp(20), dp(8), dp(20), dp(4));
        parent.addView(v);
        return v;
    }

    // ------------------------------------------------------------------ shapes

    public GradientDrawable shape(int color, float radiusDp) {
        GradientDrawable d = new GradientDrawable();
        d.setColor(color);
        d.setCornerRadius(dp(radiusDp));
        return d;
    }

    private GradientDrawable shape(int color, float tl, float tr, float br, float bl) {
        GradientDrawable d = new GradientDrawable();
        d.setColor(color);
        float a1 = dp(tl), a2 = dp(tr), a3 = dp(br), a4 = dp(bl);
        d.setCornerRadii(new float[] {a1, a1, a2, a2, a3, a3, a4, a4});
        return d;
    }

    /** Pressable surface; dashed draws an empty-slot outline instead of a fill. */
    public Drawable pressable(int color, float radiusDp, boolean dashed) {
        GradientDrawable content = shape(dashed ? Color.TRANSPARENT : surface(color), radiusDp);
        if (dashed) content.setStroke(dp(2), outVar, dp(6), dp(4));
        return ripple(content, shape(Color.WHITE, radiusDp), color);
    }

    private Drawable ripple(Drawable content, Drawable mask, int base) {
        int tint = (on & 0xffffff) | 0x1f000000;
        return new RippleDrawable(ColorStateList.valueOf(tint), content, mask);
    }

    public Drawable icon(String name, int color, float sizeDp) {
        int id = a.getResources().getIdentifier("ic_unica_m3_" + name, "drawable", a.getPackageName());
        if (id == 0) id = a.getResources().getIdentifier("ic_unica_dash_" + name, "drawable", a.getPackageName());
        if (id == 0) return null;
        Drawable d = a.getDrawable(id).mutate();
        d.setTint(color);
        d.setBounds(0, 0, dp(sizeDp), dp(sizeDp));
        return d;
    }

    public ImageView iconView(String name, int color, float sizeDp) {
        ImageView v = new ImageView(a);
        Drawable d = icon(name, color, sizeDp);
        if (d != null) v.setImageDrawable(d);
        v.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        v.setLayoutParams(new LinearLayout.LayoutParams(dp(sizeDp), dp(sizeDp)));
        return v;
    }

    // ------------------------------------------------------------------ connected groups

    /** Rows in one group are 2 dp apart; outer corners 24 dp, inner corners 6 dp. */
    public final class Group {
        public final LinearLayout box;
        private final List<View> items = new ArrayList<>();

        Group(ViewGroup parent) {
            box = new LinearLayout(a);
            box.setOrientation(LinearLayout.VERTICAL);
            parent.addView(box, new LinearLayout.LayoutParams(-1, -2));
        }

        public <T extends View> T add(T item) {
            LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(-1, -2);
            if (!items.isEmpty()) p.topMargin = dp(2);
            box.addView(item, p);
            items.add(item);
            shapeItems();
            return item;
        }

        public Row add(Row item) {
            add(item.view);
            return item;
        }

        private void shapeItems() {
            List<View> visible = new ArrayList<>();
            for (View v : items) if (v.getVisibility() != View.GONE) visible.add(v);
            for (int i = 0; i < visible.size(); i++) {
                float top = i == 0 ? 24 : 6, bottom = i == visible.size() - 1 ? 24 : 6;
                GradientDrawable content = shape(surface(row), top, top, bottom, bottom);
                GradientDrawable mask = shape(Color.WHITE, top, top, bottom, bottom);
                visible.get(i).setBackground(ripple(content, mask, row));
                visible.get(i).setClipToOutline(true);
            }
        }

        /** Call after changing a row's visibility so the corners follow. */
        public void refresh() {
            shapeItems();
        }
    }

    public Group group(ViewGroup parent) {
        return new Group(parent);
    }

    // ------------------------------------------------------------------ rows

    public final class Row {
        public final LinearLayout view;
        public final TextView title, summary;
        public final LinearLayout copy;

        Row(CharSequence titleText, CharSequence summaryText) {
            view = new LinearLayout(a);
            view.setGravity(Gravity.CENTER_VERTICAL);
            view.setPadding(dp(20), dp(14), dp(20), dp(14));
            view.setMinimumHeight(dp(72));
            copy = new LinearLayout(a);
            copy.setOrientation(LinearLayout.VERTICAL);
            title = text(titleText, 17, on, false);
            copy.addView(title);
            summary = text(summaryText == null ? "" : summaryText, 14, onVar, false);
            LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(-1, -2);
            p.topMargin = dp(2);
            copy.addView(summary, p);
            summary.setVisibility(TextUtils.isEmpty(summaryText) ? View.GONE : View.VISIBLE);
            view.addView(copy, new LinearLayout.LayoutParams(0, -2, 1));
        }

        public Row summary(CharSequence value) {
            summary.setText(value);
            summary.setVisibility(TextUtils.isEmpty(value) ? View.GONE : View.VISIBLE);
            return this;
        }

        public Row warning(CharSequence value) {
            summary(value);
            summary.setTextColor(error);
            Drawable warn = icon("alert", error, 16);
            if (warn != null) {
                summary.setCompoundDrawablesRelativeWithIntrinsicBounds(warn, null, null, null);
                summary.setCompoundDrawablePadding(dp(6));
            }
            return this;
        }

        public Row trailing(View v) {
            LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(-2, -2);
            p.setMarginStart(dp(16));
            view.addView(v, p);
            return this;
        }

        public Row chevron() {
            return trailing(iconView("chevron", onVar, 22));
        }

        public Row value(CharSequence value) {
            return trailing(text(value, 15, primary, true));
        }

        public Row onClick(Runnable action) {
            clickable(view, action, true);
            return this;
        }

        public Row enabled(boolean enabled) {
            view.setEnabled(enabled);
            view.setAlpha(enabled ? 1f : 0.45f);
            return this;
        }
    }

    public Row row(CharSequence title, CharSequence summary) {
        return new Row(title, summary);
    }

    /** A row that opens something: title, summary, chevron. */
    public Row action(Group g, CharSequence title, CharSequence summary, Runnable action) {
        return g.add(row(title, summary).chevron().onClick(action));
    }

    /** A row with an M3 switch; tapping the row flips it. */
    public Switch toggle(Group g, CharSequence title, CharSequence summary, boolean checked, boolean enabled,
            Switch.OnCheckedChangeListener listener) {
        Row r = row(title, summary);
        Switch s = m3Switch(checked);
        s.setContentDescription(title);
        s.setEnabled(enabled);
        r.trailing(s);
        if (listener != null) s.setOnCheckedChangeListener(listener);
        clickable(r.view, () -> s.setChecked(!s.isChecked()), enabled);
        g.add(r);
        return s;
    }

    public void clickable(View v, Runnable action, boolean enabled) {
        v.setFocusable(true);
        v.setClickable(true);
        v.setEnabled(enabled);
        if (!enabled) v.setAlpha(0.45f);
        v.setOnClickListener(x -> action.run());
    }

    // ------------------------------------------------------------------ switch

    /** Framework Switch drawn as an M3 switch: 52x32 track, check mark on the thumb when on. */
    public Switch m3Switch(boolean checked) {
        Switch s = new Switch(a);
        s.setShowText(false);
        s.setChecked(checked);
        int[] onState = {android.R.attr.state_checked}, offState = {};
        StateListDrawable track = new StateListDrawable();
        GradientDrawable trackOn = shape(primary, 16);
        trackOn.setSize(dp(52), dp(32));
        GradientDrawable trackOff = shape(sTop, 16);
        trackOff.setStroke(dp(2), outline);
        trackOff.setSize(dp(52), dp(32));
        track.addState(onState, trackOn);
        track.addState(offState, trackOff);
        StateListDrawable thumb = new StateListDrawable();
        GradientDrawable dotOn = new GradientDrawable();
        dotOn.setShape(GradientDrawable.OVAL);
        dotOn.setColor(onPrimary);
        Drawable check = icon("check", primary, 16);
        LayerDrawable thumbOn = check == null ? new LayerDrawable(new Drawable[] {dotOn})
                : new LayerDrawable(new Drawable[] {dotOn, check});
        thumbOn.setLayerInset(0, dp(1), dp(4), dp(1), dp(4));
        if (check != null) thumbOn.setLayerInset(1, dp(5), dp(8), dp(5), dp(8));
        GradientDrawable dotOff = new GradientDrawable();
        dotOff.setShape(GradientDrawable.OVAL);
        dotOff.setColor(outline);
        LayerDrawable thumbOff = new LayerDrawable(new Drawable[] {dotOff});
        thumbOff.setLayerInset(0, dp(5), dp(8), dp(5), dp(8));
        GradientDrawable size = new GradientDrawable();
        size.setSize(dp(26), dp(32));
        size.setColor(Color.TRANSPARENT);
        thumb.addState(onState, new LayerDrawable(new Drawable[] {size, thumbOn}));
        thumb.addState(offState, new LayerDrawable(new Drawable[] {size, thumbOff}));
        s.setTrackDrawable(track);
        s.setThumbDrawable(thumb);
        s.setThumbTintList(null);
        s.setTrackTintList(null);
        s.setSwitchMinWidth(dp(52));
        s.setBackground(null);
        return s;
    }

    // ------------------------------------------------------------------ buttons

    public TextView button(String label, int kind, boolean large, Runnable action) {
        TextView b = text(label, large ? 16 : 15, on, true);
        b.setGravity(Gravity.CENTER);
        b.setMinHeight(dp(large ? 56 : 48));
        b.setPadding(dp(20), 0, dp(20), 0);
        b.setTag(kind);
        styleButton(b, kind, large ? 28 : 24, large ? 28 : 24, large ? 28 : 24, large ? 28 : 24);
        b.setAccessibilityDelegate(new View.AccessibilityDelegate() {
            @Override public void onInitializeAccessibilityNodeInfo(View host, AccessibilityNodeInfo info) {
                super.onInitializeAccessibilityNodeInfo(host, info);
                info.setClassName(Button.class.getName());
            }
        });
        if (action != null) clickable(b, action, true);
        return b;
    }

    public TextView button(String label, int kind, boolean large, String iconName, Runnable action) {
        TextView b = button(label, kind, large, action);
        Drawable d = icon(iconName, b.getCurrentTextColor(), 20);
        if (d != null) {
            b.setCompoundDrawablesRelativeWithIntrinsicBounds(d, null, null, null);
            b.setCompoundDrawablePadding(dp(8));
        }
        return b;
    }

    private void styleButton(TextView b, int kind, float tl, float tr, float br, float bl) {
        int bg, fg;
        boolean stroke = false;
        switch (kind) {
            case FILLED: bg = primary; fg = onPrimary; break;
            case TONAL: bg = sc; fg = onSc; break;
            case OUTLINED: bg = Color.TRANSPARENT; fg = primary; stroke = true; break;
            case DANGER: bg = Color.TRANSPARENT; fg = error; stroke = true; break;
            case TERTIARY: bg = tertiary; fg = onTertiary; break;
            case ON_CARD: bg = surface(row); fg = on; break;
            default: bg = Color.TRANSPARENT; fg = primary; break;
        }
        GradientDrawable content = shape(bg, tl, tr, br, bl);
        if (stroke) content.setStroke(dp(1), outVar);
        b.setBackground(ripple(content, shape(Color.WHITE, tl, tr, br, bl), bg));
        b.setTextColor(fg);
    }

    /** Connected button group: 2 dp gaps, outer 24 dp corners, inner 8 dp. */
    public LinearLayout buttonGroup(float[] weights, TextView... buttons) {
        LinearLayout box = new LinearLayout(a);
        box.setOrientation(LinearLayout.HORIZONTAL);
        for (int i = 0; i < buttons.length; i++) {
            TextView b = buttons[i];
            float left = i == 0 ? 24 : 8, right = i == buttons.length - 1 ? 24 : 8;
            styleButton(b, (Integer) b.getTag(), left, right, right, left);
            b.setPadding(dp(8), 0, dp(8), 0);
            LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(0, dp(48), weights == null ? 1 : weights[i]);
            if (i > 0) p.setMarginStart(dp(2));
            box.addView(b, p);
        }
        return box;
    }

    /** Single-select segmented control; the selected segment rounds fully and shows a check. */
    public LinearLayout segmented(String[] labels, int selected, IntConsumer pick) {
        LinearLayout box = new LinearLayout(a);
        box.setOrientation(LinearLayout.HORIZONTAL);
        for (int i = 0; i < labels.length; i++) {
            final int index = i;
            boolean chosen = i == selected;
            TextView b = text(labels[i], 14, chosen ? onPrimary : onSc, true);
            b.setGravity(Gravity.CENTER);
            float left = chosen || i == 0 ? 24 : 6, right = chosen || i == labels.length - 1 ? 24 : 6;
            b.setBackground(ripple(shape(chosen ? primary : sc, left, right, right, left), shape(Color.WHITE, left, right, right, left), sc));
            if (chosen) {
                Drawable d = icon("check", onPrimary, 16);
                if (d != null) {
                    b.setCompoundDrawablesRelativeWithIntrinsicBounds(d, null, null, null);
                    b.setCompoundDrawablePadding(dp(4));
                }
            }
            b.setSelected(chosen);
            b.setContentDescription(labels[i] + (chosen ? ", selected" : ""));
            clickable(b, () -> pick.accept(index), true);
            LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(0, dp(48), 1);
            if (i > 0) p.setMarginStart(dp(2));
            box.addView(b, p);
        }
        return box;
    }

    // ------------------------------------------------------------------ cards, chips, badges

    /** Hero/status container with its own colours. */
    public LinearLayout card(int bg, float radiusDp) {
        LinearLayout c = new LinearLayout(a);
        c.setOrientation(LinearLayout.VERTICAL);
        c.setPadding(dp(20), dp(20), dp(20), dp(20));
        c.setBackground(shape(surface(bg), radiusDp));
        return c;
    }

    public TextView chip(String value, int tone) {
        int bg, fg;
        switch (tone) {
            case TONE_OK: bg = okc; fg = onOkc; break;
            case TONE_BAD: bg = ec; fg = onEc; break;
            case TONE_OFF: bg = sTop; fg = onVar; break;
            case TONE_TC: bg = tc; fg = onTc; break;
            case TONE_ROW: bg = surface(row); fg = on; break;
            default: bg = sc; fg = onSc; break;
        }
        TextView c = text(value, 12.5f, fg, true);
        c.setGravity(Gravity.CENTER_VERTICAL);
        c.setSingleLine(true);
        c.setEllipsize(TextUtils.TruncateAt.END);
        c.setPadding(dp(10), 0, dp(10), 0);
        c.setMinHeight(dp(28));
        c.setBackground(shape(bg, 8));
        return c;
    }

    public int stateColor(int state) {
        return state == OK ? ok : state == BAD ? error : state == INFO ? primary : onVar;
    }

    /** Scalloped status badge with a state icon, so the verdict is never colour-only. */
    public FrameLayout badge(int state, float sizeDp) {
        int bg = state == OK ? okc : state == BAD ? ec : state == INFO ? pc : sTop;
        int fg = state == OK ? onOkc : state == BAD ? onEc : state == INFO ? onPc : onVar;
        String name = state == OK ? "check" : state == BAD ? "alert" : state == INFO ? "download" : "dash";
        FrameLayout f = new FrameLayout(a);
        ImageView shapeView = new ImageView(a);
        int id = a.getResources().getIdentifier("unica_m3_cookie", "drawable", a.getPackageName());
        if (id != 0) {
            Drawable d = a.getDrawable(id).mutate();
            d.setTint(bg);
            shapeView.setImageDrawable(d);
        } else {
            GradientDrawable d = new GradientDrawable();
            d.setShape(GradientDrawable.OVAL);
            d.setColor(bg);
            shapeView.setImageDrawable(d);
        }
        f.addView(shapeView, new FrameLayout.LayoutParams(dp(sizeDp), dp(sizeDp)));
        ImageView mark = iconView(name, fg, sizeDp * 0.46f);
        f.addView(mark, new FrameLayout.LayoutParams(dp(sizeDp * 0.46f), dp(sizeDp * 0.46f), Gravity.CENTER));
        f.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        return f;
    }

    /** Wraps views with the given gap in a horizontal row. */
    public LinearLayout line(int gapDp, View... views) {
        LinearLayout box = new LinearLayout(a);
        box.setOrientation(LinearLayout.HORIZONTAL);
        box.setGravity(Gravity.CENTER_VERTICAL);
        for (int i = 0; i < views.length; i++) {
            LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(-2, -2);
            if (i > 0) p.setMarginStart(dp(gapDp));
            box.addView(views[i], p);
        }
        return box;
    }

    /** Adds a view to a vertical column with a top gap. */
    public <T extends View> T stack(ViewGroup parent, T child, int topGapDp) {
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(-1, -2);
        p.topMargin = dp(topGapDp);
        parent.addView(child, p);
        return child;
    }
}
