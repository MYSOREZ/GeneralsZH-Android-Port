package com.generalsx.zerohour;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.content.res.ColorStateList;
import android.database.Cursor;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Environment;
import android.os.Handler;
import android.os.Looper;
import android.content.Context;
import android.os.SystemClock;
import android.provider.OpenableColumns;
import android.text.TextUtils;
import android.text.format.Formatter;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.Switch;
import android.widget.TextView;
import android.widget.Toast;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.text.DateFormat;
import java.util.Date;
import java.util.LinkedHashSet;
import java.util.Set;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Shared screen for the pack libraries. A subclass only says which PackManager to use and which
 * strings to show; import, switching on/off, conflict handling and removal live here.
 */
public abstract class BasePacksActivity extends Activity {

    /** Absolute path of the game folder, passed by SetupActivity. */
    public static final String EXTRA_GAME_DIR = "game_dir";
    /** Optional: folder where control bar .big files are placed (defaults to the game folder). */
    public static final String EXTRA_CONTROLBAR_DIR = "controlbar_dir";

    private static final int REQ_FOLDER = 4101;
    private static final int REQ_ZIP = 4102;

    private int BG;
    private int CARD;
    private int CARD_HI;
    private int ACCENT;
    private int TEXT;
    private int MUTED;
    private int DANGER;

    /** String resources a subclass supplies. */
    protected static final class Labels {
        public final int title, addHint, liveTitle, liveNone, empty, noneFound, countPlural, slotsFormat;

        public Labels(int title, int addHint, int liveTitle, int liveNone, int empty, int noneFound, int countPlural, int slotsFormat) {
            this.title = title;
            this.addHint = addHint;
            this.liveTitle = liveTitle;
            this.liveNone = liveNone;
            this.empty = empty;
            this.noneFound = noneFound;
            this.countPlural = countPlural;
            this.slotsFormat = slotsFormat;
        }
    }

    protected abstract PackManager createManager(File gameDir, Intent intent);

    protected abstract Labels labels();

    private interface Work {
        String run(PackManager.Progress p) throws Exception;
    }

    private PackManager pm;
    private Labels L;
    private final ExecutorService io = Executors.newSingleThreadExecutor();
    private final Handler ui = new Handler(Looper.getMainLooper());
    private final AtomicBoolean cancelFlag = new AtomicBoolean();
    private boolean working;
    private boolean planning;
    private boolean selectionMode;
    private final Set<String> selectedPackIds = new LinkedHashSet<>();

    private LinearLayout liveBox;
    private LinearLayout listBox;
    private AlertDialog busyDialog;
    private TextView busyText;
    private ProgressBar busyBar;

    /* ------------------------------------------------------------- lifecycle */
    
    @Override
    protected void attachBaseContext(Context newBase) {
        super.attachBaseContext(LocaleHelper.wrap(newBase));
    }

    @Override
    protected void onCreate(Bundle b) {
        ThemeHelper.apply(this);
        super.onCreate(b);
        ThemeHelper.applyBars(this);

        BG = UiKit.color(this, R.color.gzh_background);
        CARD = UiKit.color(this, R.color.gzh_surface_container);
        CARD_HI = UiKit.color(this, R.color.gzh_surface_container_high);
        ACCENT = UiKit.color(this, R.color.gzh_primary);
        TEXT = UiKit.color(this, R.color.gzh_on_surface);
        MUTED = UiKit.color(this, R.color.gzh_on_surface_variant);
        DANGER = UiKit.color(this, R.color.gzh_tertiary);

        L = labels();
        try {
            getWindow().setStatusBarColor(BG);
            getWindow().setNavigationBarColor(BG);
        } catch (Throwable ignored) {
        }

        buildSkeleton();

        if (Build.VERSION.SDK_INT >= 30 && !Environment.isExternalStorageManager()) {
            fatal(getString(R.string.lib_need_storage));
            return;
        }
        String dir = getIntent().getStringExtra(EXTRA_GAME_DIR);
        File gameDir = dir != null && !dir.isEmpty() ? new File(dir) : null;
        if (gameDir == null || !gameDir.isDirectory()) {
            fatal(getString(R.string.lib_no_game_dir));
            return;
        }
        pm = createManager(gameDir, getIntent());
        refresh();
    }

    @Override
    protected void onDestroy() {
        cancelFlag.set(true);
        hideBusy();
        io.shutdown();
        super.onDestroy();
    }

    private boolean isUiActive() {
        return !isFinishing() && !isDestroyed();
    }

    private void fatal(String msg) {
        dialog()
                .setMessage(msg)
                .setCancelable(false)
                .setPositiveButton(R.string.lib_close, (d, w) -> finish())
                .show();
    }

    /* -------------------------------------------------------------------- UI */

    private int dp(float v) {
        return (int) (v * getResources().getDisplayMetrics().density + 0.5f);
    }

    private GradientDrawable round(int color, float radiusDp) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(color);
        g.setCornerRadius(dp(radiusDp));
        return g;
    }

    private LinearLayout.LayoutParams lp(int w, int h, int topDp) {
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(w, h);
        p.topMargin = dp(topDp);
        return p;
    }

    private TextView text(CharSequence s, float sp, int color, boolean bold) {
        TextView t = new TextView(this);
        t.setText(s);
        t.setTextDirection(View.TEXT_DIRECTION_FIRST_STRONG);
        t.setLayoutDirection(View.LAYOUT_DIRECTION_LOCALE);
        t.setTextSize(sp);
        t.setTextColor(color);
        if (bold) t.setTypeface(Typeface.DEFAULT_BOLD);
        t.setLineSpacing(0, 1.15f);
        return t;
    }

    private LinearLayout card() {
        LinearLayout c = new LinearLayout(this);
        c.setOrientation(LinearLayout.VERTICAL);
        c.setBackground(round(CARD, 22));
        int inset = getResources().getConfiguration().screenWidthDp <= 360 ? 14 : 18;
        c.setPadding(dp(inset), dp(16), dp(inset), dp(18));
        return c;
    }

    private TextView pill(CharSequence label, boolean primary, View.OnClickListener l) {
        float labelSize = getResources().getConfiguration().screenWidthDp <= 360 ? 14 : 15;
        TextView t = text(label, labelSize,
                primary ? UiKit.color(this, R.color.gzh_on_primary) : TEXT, true);
        t.setGravity(Gravity.CENTER);
        t.setPadding(dp(8), dp(12), dp(8), dp(12));
        t.setMinHeight(dp(48));
        t.setMaxLines(3);
        t.setLineSpacing(0, 1.05f);
        GradientDrawable bg = round(primary ? ACCENT : CARD_HI, 26);
        t.setBackground(new RippleDrawable(ColorStateList.valueOf(0x33FFFFFF), bg, null));
        t.setClickable(true);
        t.setOnClickListener(l);
        return t;
    }

    private TextView link(CharSequence label, int color, View.OnClickListener l) {
        TextView t = text(label, 13, color, true);
        t.setGravity(Gravity.CENTER);
        t.setPadding(dp(12), dp(8), dp(12), dp(8));
        t.setMinHeight(dp(44));
        t.setMinWidth(dp(getResources().getConfiguration().screenWidthDp <= 360 ? 68 : 76));
        t.setMaxLines(2);
        t.setEllipsize(TextUtils.TruncateAt.END);
        t.setBackground(new RippleDrawable(
                ColorStateList.valueOf(0x22FFFFFF), round(CARD_HI, 18), null));
        t.setClickable(true);
        t.setFocusable(true);
        t.setOnClickListener(l);
        return t;
    }

    private void buildSkeleton() {
        ScrollView scroll = new ScrollView(this);
        scroll.setLayoutDirection(View.LAYOUT_DIRECTION_LOCALE);
        scroll.setBackgroundColor(BG);
        scroll.setFillViewport(true);
        scroll.setFitsSystemWindows(true);

        LinearLayout root = new LinearLayout(this);
        root.setLayoutDirection(View.LAYOUT_DIRECTION_LOCALE);
        root.setOrientation(LinearLayout.VERTICAL);
        int pageInset = getResources().getConfiguration().screenWidthDp <= 360 ? 14 : 18;
        root.setPadding(dp(pageInset), dp(16), dp(pageInset), dp(32));
        scroll.addView(root, new ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        TextView over = text(getString(R.string.app_name).toUpperCase(), 12, MUTED, false);
        over.setLetterSpacing(0.12f);
        root.addView(over);
        float titleSize = getResources().getConfiguration().screenWidthDp <= 360 ? 27 : 30;
        TextView title = text(getString(L.title), titleSize, TEXT, true);
        title.setMaxLines(2);
        title.setEllipsize(TextUtils.TruncateAt.END);
        root.addView(title, lp(-1, -2, 4));

        // add card
        LinearLayout add = card();
        add.addView(text(getString(R.string.lib_add_title), 18, TEXT, true));
        LinearLayout buttons = new LinearLayout(this);
        buttons.setOrientation(LinearLayout.HORIZONTAL);
        TextView f = pill(getString(R.string.lib_from_folder), true, v -> pickFolder());
        TextView z = pill(getString(R.string.lib_from_zip), false, v -> pickZip());
        LinearLayout.LayoutParams half = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        half.setMarginEnd(dp(5));
        LinearLayout.LayoutParams half2 = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        half2.setMarginStart(dp(5));
        buttons.addView(f, half);
        buttons.addView(z, half2);
        add.addView(buttons, lp(-1, -2, 14));
        add.addView(text(getString(L.addHint), 13, MUTED, false), lp(-1, -2, 12));
        root.addView(add, lp(-1, -2, 20));

        // live card
        liveBox = card();
        root.addView(liveBox, lp(-1, -2, 14));

        // library
        root.addView(text(getString(R.string.lib_library_title), 18, TEXT, true), lp(-1, -2, 24));
        listBox = new LinearLayout(this);
        listBox.setOrientation(LinearLayout.VERTICAL);
        root.addView(listBox, lp(-1, -2, 8));

        setContentView(scroll);
    }

    private void render(List<PackManager.Pack> packs) {
        // live card
        liveBox.removeAllViews();
        liveBox.addView(text(getString(L.liveTitle), 18, TEXT, true));
        if (pm.slotLimit() > 0) {
            int used = pm.slotsUsed(packs);
            int limit = pm.slotLimit();
            liveBox.addView(text(getString(L.slotsFormat, used, limit), 14, MUTED, false), lp(-1, -2, 10));
            ProgressBar bar = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
            bar.setMax(limit);
            bar.setProgress(Math.min(used, limit));
            bar.setProgressTintList(ColorStateList.valueOf(used * 10 >= limit * 9 ? DANGER : ACCENT));
            bar.setProgressBackgroundTintList(ColorStateList.valueOf(CARD_HI));
            liveBox.addView(bar, lp(-1, dp(8), 10));
        } else {
            String active = null;
            for (PackManager.Pack p : packs) if (p.isActive()) active = p.name;
            liveBox.addView(text(active != null ? active : getString(L.liveNone), 15, active != null ? ACCENT : MUTED, active != null), lp(-1, -2, 10));
        }

        // list
        listBox.removeAllViews();
        if (selectionMode) {
            LinearLayout selectionBar = new LinearLayout(this);
            selectionBar.setOrientation(LinearLayout.HORIZONTAL);
            selectionBar.setGravity(Gravity.CENTER_VERTICAL);
            TextView count = text(String.valueOf(selectedPackIds.size()), 14, ACCENT, true);
            selectionBar.addView(count, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            selectionBar.addView(link(getString(R.string.lib_remove), DANGER, v -> confirmRemoveSelected()));
            selectionBar.addView(link(getString(R.string.lib_cancel), MUTED, v -> {
                selectionMode = false;
                selectedPackIds.clear();
                refresh();
            }));
            listBox.addView(selectionBar, lp(-1, -2, 4));
        }
        if (packs.isEmpty()) {
            listBox.addView(text(getString(L.empty), 14, MUTED, false), lp(-1, -2, 4));
            return;
        }
        for (PackManager.Pack p : packs) listBox.addView(packRow(p), lp(-1, -2, 10));
    }

    private View packRow(final PackManager.Pack p) {
        LinearLayout row = card();

        LinearLayout top = new LinearLayout(this);
        top.setOrientation(LinearLayout.HORIZONTAL);
        top.setGravity(Gravity.CENTER_VERTICAL);
        TextView name = text(p.name, 17, TEXT, true);
        name.setMaxLines(2);
        name.setEllipsize(TextUtils.TruncateAt.END);
        name.setOnLongClickListener(v -> {
            if (working || planning) return true;
            selectionMode = true;
            selectedPackIds.add(p.id);
            refresh();
            return true;
        });
        top.addView(name, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        if (selectionMode) {
            CheckBox selected = new CheckBox(this);
            selected.setButtonTintList(new ColorStateList(
                    new int[][]{{android.R.attr.state_checked}, {}}, new int[]{ACCENT, MUTED}));
            selected.setChecked(selectedPackIds.contains(p.id));
            selected.setContentDescription(p.name);
            selected.setOnCheckedChangeListener((button, checked) -> {
                if (checked) selectedPackIds.add(p.id); else selectedPackIds.remove(p.id);
                refresh();
            });
            top.addView(selected);
        }

        final Switch sw = new Switch(this);
        sw.setChecked(p.isActive());
        sw.setContentDescription(p.name);
        sw.setThumbTintList(new ColorStateList(
                new int[][]{{android.R.attr.state_checked}, {}},
                new int[]{ACCENT, MUTED}));
        int accentTrack = Color.argb(102, Color.red(ACCENT), Color.green(ACCENT), Color.blue(ACCENT));
        sw.setTrackTintList(new ColorStateList(
                new int[][]{{android.R.attr.state_checked}, {}},
                new int[]{accentTrack, CARD_HI}));
        sw.setOnClickListener(v -> {
            boolean want = sw.isChecked();
            sw.setChecked(!want);          // the list is redrawn from real state when the work finishes
            if (working || planning) return;
            if (want) onSwitchOn(p); else onSwitchOff(p);
        });
        top.addView(sw);
        row.addView(top);

        String count = getResources().getQuantityString(L.countPlural, p.itemCount(), p.itemCount());
        String date = DateFormat.getDateInstance(DateFormat.MEDIUM).format(new Date(p.importedAt));
        row.addView(text(getString(R.string.lib_meta, count, Formatter.formatShortFileSize(this, p.bytes), date), 13, MUTED, false), lp(-1, -2, 4));

        if (p.isActive()) {
            TextView badge = text(getString(R.string.lib_live_badge), 11, ACCENT, true);
            badge.setLetterSpacing(0.1f);
            row.addView(badge, lp(-2, -2, 6));
        }

        LinearLayout actions = new LinearLayout(this);
        actions.setOrientation(LinearLayout.HORIZONTAL);
        actions.addView(link(getString(R.string.lib_details), ACCENT, v -> showDetails(p)));
        actions.addView(link(getString(R.string.lib_remove), DANGER, v -> confirmRemove(p)));
        if (!selectionMode) row.addView(actions, lp(-1, -2, 6));
        return row;
    }

    private AlertDialog.Builder dialog() {
        // Resolve the dialog theme from the active launcher theme so Navy,
        // Day and user-selected accent palettes stay consistent.
        return new AlertDialog.Builder(this);
    }

    /* --------------------------------------------------------------- refresh */

    private void refresh() {
        if (pm == null) return;
        io.execute(() -> {
            List<PackManager.Pack> packs = null;
            Throwable error = null;
            try {
                packs = pm.list();
            } catch (Throwable t) {
                error = t;
            }
            final List<PackManager.Pack> result = packs;
            final Throwable failure = error;
            ui.post(() -> {
                if (!isUiActive()) return;
                if (failure != null) {
                    reportError(failure);
                    return;
                }
                render(result);
            });
        });
    }

    /* ---------------------------------------------------------------- import */

    private void pickFolder() {
        if (working || planning || pm == null) return;
        startActivityForResult(new Intent(Intent.ACTION_OPEN_DOCUMENT_TREE), REQ_FOLDER);
    }

    private void pickZip() {
        if (working || planning || pm == null) return;
        Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        i.addCategory(Intent.CATEGORY_OPENABLE);
        i.setType("*/*");
        i.putExtra(Intent.EXTRA_MIME_TYPES, new String[]{"application/zip", "application/x-zip-compressed", "application/octet-stream"});
        startActivityForResult(i, REQ_ZIP);
    }

    @Override
    protected void onActivityResult(int req, int res, Intent data) {
        super.onActivityResult(req, res, data);
        if (res != RESULT_OK || data == null || data.getData() == null || pm == null) return;
        final Uri uri = data.getData();
        if (req == REQ_FOLDER) {
            final String name = SafTree.displayName(uri);
            runBusy(getString(R.string.lib_importing, name), prog -> {
                PackManager.ImportSession s = pm.beginImport(name);
                try {
                    SafTree.importTree(getContentResolver(), uri, s, prog);
                    PackManager.Pack p = s.commit();
                    return getString(R.string.lib_added, p.name);
                } catch (Exception e) {
                    s.abort();
                    throw e;
                }
            });
        } else if (req == REQ_ZIP) {
            final String name = zipName(uri);
            runBusy(getString(R.string.lib_importing, name), prog -> {
                PackManager.ImportSession s = pm.beginImport(name);
                try (InputStream in = getContentResolver().openInputStream(uri)) {
                    if (in == null) throw new IOException("cannot open file");
                    PackImporter.importZip(in, s, prog);
                    PackManager.Pack p = s.commit();
                    return getString(R.string.lib_added, p.name);
                } catch (Exception e) {
                    s.abort();
                    throw e;
                }
            });
        }
    }

    private String zipName(Uri uri) {
        String n = null;
        try (Cursor c = getContentResolver().query(uri, new String[]{OpenableColumns.DISPLAY_NAME}, null, null, null)) {
            if (c != null && c.moveToFirst()) n = c.getString(0);
        } catch (Exception ignored) {
        }
        if (n == null || n.isEmpty()) n = uri.getLastPathSegment();
        if (n == null || n.isEmpty()) return "Imported pack";
        return n.toLowerCase().endsWith(".zip") ? n.substring(0, n.length() - 4) : n;
    }

    /* ------------------------------------------------------- switch on / off */

    private void onSwitchOn(final PackManager.Pack p) {
        if (working || planning) return;
        planning = true;
        io.execute(() -> {
            PackManager.Plan plan = null;
            Throwable error = null;
            try {
                PackManager.Pack fresh = pm.find(p.id);
                plan = fresh == null ? null : pm.plan(fresh);
            } catch (Throwable t) {
                error = t;
            }
            final PackManager.Plan result = plan;
            final Throwable failure = error;
            ui.post(() -> {
                planning = false;
                if (!isUiActive()) return;
                if (failure != null) {
                    reportError(failure);
                    refresh();
                } else if (result == null) {
                    refresh();
                } else {
                    showPlan(p, result);
                }
            });
        });
    }

    private void showPlan(final PackManager.Pack p, final PackManager.Plan plan) {
        if (plan.clean.isEmpty() && plan.replaceable.isEmpty()) {
            Toast.makeText(this, R.string.lib_nothing_installable, Toast.LENGTH_LONG).show();
            refresh();
            return;
        }
        if (!plan.hasConflicts()) {
            startActivate(p, plan, PackManager.Resolution.SKIP_CONFLICTS);
            return;
        }

        StringBuilder sb = new StringBuilder();
        int shown = 0;
        for (PackManager.Conflict c : plan.conflicts) {
            if (shown == 6) {
                sb.append(getString(R.string.lib_conflict_more, plan.conflicts.size() - shown)).append('\n');
                break;
            }
            if ("pack".equals(c.type)) sb.append(getString(R.string.lib_conflict_pack, c.item, c.owner));
            else sb.append(getString(R.string.lib_conflict_existing, c.item));
            sb.append('\n');
            shown++;
        }
        if (!plan.willSwitchOff.isEmpty()) {
            sb.append('\n').append(getString(R.string.lib_switch_off_note, TextUtils.join(", ", plan.willSwitchOff))).append('\n');
        }
        if (!plan.replaceable.isEmpty()) sb.append('\n').append(getString(R.string.lib_conflict_hint_replace));

        AlertDialog.Builder b = dialog()
                .setTitle(R.string.lib_conflict_title)
                .setMessage(sb.toString().trim())
                .setNegativeButton(R.string.lib_cancel, (d, w) -> refresh())
                .setOnCancelListener(d -> refresh());
        if (!plan.replaceable.isEmpty()) {
            b.setPositiveButton(getString(R.string.lib_btn_replace, plan.installCount(PackManager.Resolution.REPLACE_EXISTING)),
                    (d, w) -> startActivate(p, plan, PackManager.Resolution.REPLACE_EXISTING));
            if (!plan.clean.isEmpty()) {
                b.setNeutralButton(getString(R.string.lib_btn_rest, plan.clean.size()),
                        (d, w) -> startActivate(p, plan, PackManager.Resolution.SKIP_CONFLICTS));
            }
        } else if (!plan.clean.isEmpty()) {
            b.setPositiveButton(getString(R.string.lib_btn_rest, plan.clean.size()),
                    (d, w) -> startActivate(p, plan, PackManager.Resolution.SKIP_CONFLICTS));
        }
        b.show();
    }

    private void startActivate(final PackManager.Pack p, PackManager.Plan plan, final PackManager.Resolution res) {
        if (!plan.fits(res)) {
            showLimit(plan.slotsAfter(res), plan.limit);
            refresh();
            return;
        }
        runBusy(getString(R.string.lib_busy_on, p.name), prog -> {
            pm.activate(p.id, res, prog);
            return null;
        });
    }

    private void onSwitchOff(final PackManager.Pack p) {
        if (working || planning) return;
        runBusy(getString(R.string.lib_busy_off, p.name), prog -> {
            pm.deactivate(p.id);
            return null;
        });
    }

    private void confirmRemove(final PackManager.Pack p) {
        if (working || planning) return;
        dialog()
                .setTitle(getString(R.string.lib_remove_title, p.name))
                .setMessage(R.string.lib_remove_msg)
                .setNegativeButton(R.string.lib_cancel, null)
                .setPositiveButton(R.string.lib_remove, (d, w) ->
                        runBusy(getString(R.string.lib_busy_remove, p.name), prog -> {
                            pm.delete(p.id);
                            return null;
                        }))
                .show();
    }

    private void confirmRemoveSelected() {
        if (working || planning || selectedPackIds.isEmpty()) return;
        final Set<String> ids = new LinkedHashSet<>(selectedPackIds);
        dialog()
                .setTitle(getString(R.string.lib_remove_title, ids.size()))
                .setMessage(R.string.lib_remove_msg)
                .setNegativeButton(R.string.lib_cancel, null)
                .setPositiveButton(R.string.lib_remove, (d, w) -> runBusy(
                        getString(R.string.lib_remove), prog -> {
                            IOException failures = null;
                            for (String id : ids) {
                                try {
                                    pm.delete(id);
                                } catch (IOException e) {
                                    if (failures == null) failures = new IOException("Some selected packs could not be removed");
                                    failures.addSuppressed(e);
                                }
                            }
                            if (failures != null) throw failures;
                            selectedPackIds.clear();
                            selectionMode = false;
                            return null;
                        }))
                .show();
    }

    private void showLimit(int needed, int limit) {
        dialog().setTitle(R.string.lib_limit_title)
                .setMessage(getString(R.string.lib_limit_msg, needed, limit))
                .setPositiveButton(R.string.lib_close, null)
                .show();
    }

    private void showDetails(PackManager.Pack p) {
        StringBuilder sb = new StringBuilder();
        int n = 0;
        for (PackManager.Item it : p.items) {
            if (n++ >= 300) { sb.append("…\n"); break; }
            sb.append("• ").append(it.name).append("  (").append(Formatter.formatShortFileSize(this, it.bytes)).append(")\n");
        }
        for (String w : p.warnings) {
            if (w.startsWith("duplicate:")) sb.append('\n').append(getString(R.string.lib_warn_duplicate, w.substring(10)));
        }
        TextView body = text(sb.length() == 0 ? getString(R.string.lib_details_empty) : sb.toString().trim(), 14, TEXT, false);
        int detailsInset = getResources().getConfiguration().screenWidthDp <= 360 ? 14 : 22;
        body.setPadding(dp(detailsInset), dp(12), dp(detailsInset), dp(12));
        body.setTextIsSelectable(true);
        ScrollView sv = new ScrollView(this);
        sv.setFillViewport(true);
        sv.setVerticalScrollBarEnabled(true);
        sv.setOverScrollMode(View.OVER_SCROLL_IF_CONTENT_SCROLLS);
        sv.addView(body, new ScrollView.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        AlertDialog details = dialog().setTitle(p.name).setView(sv)
                .setPositiveButton(R.string.lib_close, null).create();
        details.show();
        int screenHeight = getResources().getDisplayMetrics().heightPixels;
        int maxHeight = Math.max(dp(180), (int) (screenHeight * 0.62f));
        sv.post(() -> {
            if (details.isShowing() && body.getHeight() > maxHeight) {
                ViewGroup.LayoutParams params = sv.getLayoutParams();
                params.height = maxHeight;
                sv.setLayoutParams(params);
            }
        });
    }

    /* ----------------------------------------------------------- busy + work */

    private final PackManager.Progress progress = new PackManager.Progress() {
        private long last;

        @Override public boolean cancelled() { return cancelFlag.get(); }

        @Override public void onProgress(final String label, final int done, final int total) {
            long now = SystemClock.uptimeMillis();
            if (now - last < 120 && done != total) return;
            last = now;
            ui.post(() -> {
                if (isUiActive()) updateBusy(label, done, total);
            });
        }
    };

    private void runBusy(String title, final Work work) {
        if (working || planning) return;
        working = true;
        cancelFlag.set(false);
        showBusy(title);
        io.execute(() -> {
            String message = null;
            Throwable error = null;
            try {
                message = work.run(progress);
            } catch (Throwable t) {
                error = t;
            }
            final String msg = message;
            final Throwable err = error;
            ui.post(() -> {
                if (!isUiActive()) return;
                hideBusy();
                working = false;
                if (err != null) reportError(err);
                else if (msg != null) Toast.makeText(this, msg, Toast.LENGTH_SHORT).show();
                refresh();
            });
        });
    }

    private void reportError(Throwable t) {
        if (t instanceof PackManager.CancelledException) {
            Toast.makeText(this, R.string.lib_cancelled, Toast.LENGTH_SHORT).show();
        } else if (t instanceof PackManager.EmptyPackException) {
            Toast.makeText(this, getString(L.noneFound), Toast.LENGTH_LONG).show();
        } else if (t instanceof PackManager.LimitException) {
            PackManager.LimitException le = (PackManager.LimitException) t;
            showLimit(le.needed, le.limit);
        } else {
            String m = t.getMessage() == null ? t.getClass().getSimpleName() : t.getMessage();
            Toast.makeText(this, getString(R.string.lib_error, m), Toast.LENGTH_LONG).show();
        }
    }

    private void showBusy(String title) {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        int dialogInset = getResources().getConfiguration().screenWidthDp <= 360 ? 16 : 24;
        box.setPadding(dp(dialogInset), dp(8), dp(dialogInset), dp(4));

        TextView heading = text(title, 17, TEXT, true);
        heading.setMaxLines(2);
        heading.setEllipsize(TextUtils.TruncateAt.END);
        box.addView(heading);

        busyText = text(getString(R.string.lib_working), 13, MUTED, false);
        busyText.setSingleLine(true);
        busyText.setEllipsize(TextUtils.TruncateAt.MIDDLE);
        busyBar = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        busyBar.setIndeterminate(true);
        busyBar.setProgressTintList(ColorStateList.valueOf(ACCENT));
        busyBar.setIndeterminateTintList(ColorStateList.valueOf(ACCENT));
        box.addView(busyText, lp(-1, -2, 8));
        box.addView(busyBar, lp(-1, -2, 12));

        busyDialog = dialog().setView(box).setCancelable(false)
                .setNegativeButton(R.string.lib_cancel, null).create();
        busyDialog.show();
        final Button cancel = busyDialog.getButton(AlertDialog.BUTTON_NEGATIVE);
        cancel.setOnClickListener(v -> {
            cancelFlag.set(true);
            cancel.setEnabled(false);
        });
    }

    private void updateBusy(String label, int done, int total) {
        if (busyDialog == null) return;
        if (label != null) busyText.setText(label);
        if (total > 0) {
            busyBar.setIndeterminate(false);
            busyBar.setMax(total);
            busyBar.setProgress(done);
        }
    }

    private void hideBusy() {
        if (busyDialog != null) {
            try { busyDialog.dismiss(); } catch (Exception ignored) { }
            busyDialog = null;
        }
    }
}
