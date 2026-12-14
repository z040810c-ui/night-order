package cn.deepseek.rumian;

import android.app.Activity;
import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.os.Build;
import android.os.Bundle;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowInsets;
import android.widget.BaseAdapter;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

import cn.deepseek.rumian.ui.AuroraView;
import cn.deepseek.rumian.ui.LightRoot;
import cn.deepseek.rumian.ui.NavIcons;
import cn.deepseek.rumian.ui.ThemeTokens;
import cn.deepseek.rumian.ui.UiKit;

/** 白名单选择器：全双主题自适应应用列表与 Edge-to-Edge 安全区适配。 */
public class AppPickerActivity extends Activity {

    private final List<Packages.App> all = new ArrayList<>();
    private final List<Packages.App> shown = new ArrayList<>();
    private final Set<String> checked = new HashSet<>();

    private String query = "";
    private Adapter adapter;
    private TextView countView;
    private boolean initialWhitelistEmpty;

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        UiKit.enableEdgeToEdge(this);
        ThemeTokens t = ThemeTokens.of(this);
        checked.addAll(Prefs.whitelist(this));
        initialWhitelistEmpty = checked.isEmpty();

        LightRoot root = new LightRoot(this);
        root.addView(new AuroraView(this, AuroraView.STYLE_MAIN), new FrameLayout.LayoutParams(-1, -1));

        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);

        LinearLayout top = new LinearLayout(this);
        top.setOrientation(LinearLayout.HORIZONTAL);
        top.setGravity(Gravity.CENTER_VERTICAL);
        top.setPadding(UiKit.dpi(this, 16), UiKit.dpi(this, 10),
                UiKit.dpi(this, 16), UiKit.dpi(this, 6));

        FrameLayout backBtn = new FrameLayout(this);
        backBtn.setContentDescription("返回");
        backBtn.setBackground(UiKit.glassPill(this, t.surfaceElevated, t.border, 20));
        backBtn.addView(NavIcons.view(this, NavIcons.BACK, 20, t.text),
                new FrameLayout.LayoutParams(-2, -2, Gravity.CENTER));
        backBtn.setOnClickListener(v -> finish());
        LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(
                UiKit.dpi(this, 40), UiKit.dpi(this, 40));
        blp.rightMargin = UiKit.dpi(this, 12);
        top.addView(backBtn, blp);

        TextView title = UiKit.sectionTitle(this, "选择白名单");
        title.setTextSize(19);
        top.addView(title, new LinearLayout.LayoutParams(0, -2, 1f));

        TextView done = UiKit.text(this, "保存", 14, t.onAccent);
        done.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        done.setGravity(Gravity.CENTER);
        done.setPadding(UiKit.dpi(this, 18), UiKit.dpi(this, 9),
                UiKit.dpi(this, 18), UiKit.dpi(this, 9));
        GradientDrawable doneBg = new GradientDrawable();
        doneBg.setColor(t.accent);
        doneBg.setCornerRadius(UiKit.dp(this, 20));
        done.setBackground(doneBg);
        done.setOnClickListener(v -> {
            Set<String> clean = new HashSet<>();
            String self = getPackageName();
            for (String p : checked) {
                if (p != null && !p.isEmpty() && !p.equals(self) && !Packages.isLauncher(this, p)) {
                    clean.add(p);
                }
            }
            Prefs.setWhitelist(this, clean);
            if (Prefs.strict(this)) new Thread(() -> Strict.disable(this)).start();
            if (initialWhitelistEmpty != clean.isEmpty()) {
                cn.deepseek.rumian.ui.SeamlessTransition.setForceLeashAlphaOut(this, true);
            }
            finish();
        });
        top.addView(done);
        col.addView(top);

        TextView sub = UiKit.text(this, "锁定期间仅允许已选应用打开（系统核心组件不显示）", 12, t.sub);
        sub.setPadding(UiKit.dpi(this, 18), UiKit.dpi(this, 4), UiKit.dpi(this, 18), 0);
        col.addView(sub);

        EditText search = new EditText(this);
        search.setHint("搜索应用名或包名");
        search.setSingleLine();
        search.setTextColor(t.text);
        search.setHintTextColor(t.muted);
        search.setTextSize(14);
        GradientDrawable searchBg = new GradientDrawable();
        searchBg.setColor(t.surface);
        searchBg.setCornerRadius(UiKit.dp(this, 20));
        searchBg.setStroke(Math.max(1, UiKit.dpi(this, 0.85f)), t.border);
        search.setBackground(searchBg);
        search.setPadding(UiKit.dpi(this, 18), UiKit.dpi(this, 11),
                UiKit.dpi(this, 18), UiKit.dpi(this, 11));
        LinearLayout.LayoutParams sp = new LinearLayout.LayoutParams(-1, -2);
        sp.setMargins(UiKit.dpi(this, 16), UiKit.dpi(this, 12), UiKit.dpi(this, 16), 0);
        col.addView(search, sp);
        search.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int a, int b2, int c) {}
            @Override public void onTextChanged(CharSequence s, int a, int b2, int c) {}
            @Override public void afterTextChanged(Editable s) {
                query = s.toString().trim().toLowerCase(Locale.US);
                refilter();
            }
        });

        countView = UiKit.text(this, "", 12, t.sub);
        countView.setPadding(UiKit.dpi(this, 18), UiKit.dpi(this, 12), 0, UiKit.dpi(this, 4));
        col.addView(countView);

        ListView list = new ListView(this);
        list.setDivider(null);
        list.setDividerHeight(0);
        list.setPadding(UiKit.dpi(this, 10), UiKit.dpi(this, 4),
                UiKit.dpi(this, 10), UiKit.dpi(this, 28));
        list.setClipToPadding(false);
        list.setCacheColorHint(Color.TRANSPARENT);
        list.setSelector(new ColorDrawable(0x00000000));
        adapter = new Adapter();
        list.setAdapter(adapter);
        col.addView(list, new LinearLayout.LayoutParams(-1, 0, 1f));

        root.addView(col, new FrameLayout.LayoutParams(-1, -1));
        setContentView(root);
        UiKit.applySystemBarAppearance(this);
        cn.deepseek.rumian.ui.AppTransitions.applyPageEnter(this);

        root.setOnApplyWindowInsetsListener((v, insets) -> {
            int topIn, botIn;
            if (Build.VERSION.SDK_INT >= 30) {
                topIn = insets.getInsetsIgnoringVisibility(
                        WindowInsets.Type.statusBars() | WindowInsets.Type.displayCutout()).top;
                botIn = insets.getInsetsIgnoringVisibility(
                        WindowInsets.Type.navigationBars()).bottom;
            } else {
                topIn = insets.getSystemWindowInsetTop();
                botIn = insets.getSystemWindowInsetBottom();
            }
            col.setPadding(0, topIn, 0, 0);
            list.setPadding(UiKit.dpi(this, 10), UiKit.dpi(this, 4),
                    UiKit.dpi(this, 10), botIn + UiKit.dpi(this, 24));
            return insets;
        });
        root.requestApplyInsets();

        new Thread(() -> {
            List<Packages.App> list2 = Packages.listWhitelistCandidates(this);
            runOnUiThread(() -> {
                all.clear();
                all.addAll(list2);
                refilter();
            });
        }).start();
    }

    private void refilter() {
        shown.clear();
        for (Packages.App a : all) {
            if (!query.isEmpty()) {
                String hay = (a.label + " " + a.pkg).toLowerCase(Locale.US);
                if (!hay.contains(query)) continue;
            }
            shown.add(a);
        }
        if (countView != null) {
            countView.setText("已选 " + checked.size() + " 个 · 共 " + shown.size() + " 个可用应用");
        }
        if (adapter != null) adapter.notifyDataSetChanged();
    }

    @Override public void finish() {
        super.finish();
        cn.deepseek.rumian.ui.AppTransitions.applyPageExit(this);
    }

    private class Adapter extends BaseAdapter {
        @Override public int getCount() { return shown.size(); }
        @Override public Object getItem(int i) { return shown.get(i); }
        @Override public long getItemId(int i) { return i; }

        @Override public View getView(int pos, View convert, ViewGroup parent) {
            Row row = (convert instanceof Row) ? (Row) convert : new Row(AppPickerActivity.this);
            Packages.App a = shown.get(pos);
            row.bind(a, checked.contains(a.pkg));
            row.setOnClickListener(v -> {
                if (checked.contains(a.pkg)) checked.remove(a.pkg);
                else checked.add(a.pkg);
                row.setCheckedState(checked.contains(a.pkg));
                refilter();
            });
            return row;
        }
    }

    private static class Row extends LinearLayout {
        private final ImageView icon;
        private final TextView label;
        private final TextView pkg;
        private final CheckBox box;
        private final GradientDrawable cardBg;

        Row(Context c) {
            super(c);
            ThemeTokens t = ThemeTokens.of(c);
            setOrientation(HORIZONTAL);
            setGravity(Gravity.CENTER_VERTICAL);
            int p = UiKit.dpi(c, 13);
            setPadding(p, p, p, p);

            cardBg = new GradientDrawable();
            cardBg.setColor(t.surface);
            cardBg.setCornerRadius(UiKit.dp(c, 18));
            cardBg.setStroke(Math.max(1, UiKit.dpi(c, 0.85f)), t.border);
            GradientDrawable mask = new GradientDrawable();
            mask.setColor(0xFFFFFFFF);
            mask.setCornerRadius(UiKit.dp(c, 18));
            setBackground(new RippleDrawable(ColorStateList.valueOf(t.ripple), cardBg, mask));

            icon = new ImageView(c);
            icon.setLayoutParams(new LinearLayout.LayoutParams(UiKit.dpi(c, 38), UiKit.dpi(c, 38)));

            LinearLayout col = new LinearLayout(c);
            col.setOrientation(VERTICAL);
            col.setPadding(UiKit.dpi(c, 12), 0, UiKit.dpi(c, 8), 0);
            label = UiKit.text(c, "", 15, t.text);
            label.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
            pkg = UiKit.text(c, "", 11, t.sub);
            col.addView(label);
            col.addView(pkg);

            box = new CheckBox(c);
            box.setClickable(false);
            box.setFocusable(false);
            int[][] states = new int[][]{
                    new int[]{android.R.attr.state_checked},
                    new int[]{}
            };
            box.setButtonTintList(new ColorStateList(states, new int[]{t.accentTint, t.muted}));

            addView(icon);
            addView(col, new LinearLayout.LayoutParams(0, -2, 1f));
            addView(box);

            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
            lp.setMargins(UiKit.dpi(c, 6), UiKit.dpi(c, 4), UiKit.dpi(c, 6), UiKit.dpi(c, 4));
            setLayoutParams(lp);
        }

        void bind(Packages.App a, boolean on) {
            icon.setImageDrawable(a.icon != null ? a.icon
                    : getContext().getDrawable(android.R.drawable.sym_def_app_icon));
            label.setText(a.label);
            pkg.setText(a.pkg);
            setCheckedState(on);
        }

        void setCheckedState(boolean on) {
            ThemeTokens t = ThemeTokens.of(getContext());
            box.setChecked(on);
            cardBg.setStroke(Math.max(1, UiKit.dpi(getContext(), on ? 1.2f : 0.85f)),
                    on ? t.accentBorder : t.border);
        }
    }
}
