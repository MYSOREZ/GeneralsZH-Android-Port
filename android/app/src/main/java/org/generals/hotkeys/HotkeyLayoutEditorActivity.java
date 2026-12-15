package org.generals.hotkeys;

import android.app.Activity;
import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.SeekBar;
import android.widget.TextView;
import android.widget.Toast;

import com.generalsx.zerohour.R;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;

/**
 * Launcher-side editor for the exact profile JSON consumed by HotkeyOverlay.
 * It deliberately edits the existing "hotkeys" preferences instead of keeping
 * a second layout store, so the next game launch sees the same layout.
 */
public final class HotkeyLayoutEditorActivity extends Activity {
    private static final String PREFS = "hotkeys";
    private static final String DEFAULT_PROFILE = "الافتراضي";
    private final List<JSONObject> keys = new ArrayList<>();
    private SharedPreferences prefs;
    private FrameLayout stage;
    private LinearLayout controls;
    private TextView selectedTitle;
    private int selected = -1;
    private float density;
    private int stageWidth, stageHeight;

    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        density = getResources().getDisplayMetrics().density;
        prefs = getSharedPreferences(PREFS, MODE_PRIVATE);
        if (!loadActiveProfile()) {
            Toast.makeText(this, getString(R.string.hotkey_editor_load_failed), Toast.LENGTH_LONG).show();
            finish();
            return;
        }
        buildScreen();
    }

    private int dp(float value) { return Math.round(value * density); }

    private boolean loadActiveProfile() {
        try {
            JSONObject profiles = new JSONObject(prefs.getString("profiles", "{}"));
            String active = prefs.getString("active", DEFAULT_PROFILE);
            String json = profiles.optString(active, "");
            if (json.isEmpty()) json = prefs.getString("layout", "");
            keys.clear();
            if (json.isEmpty()) {
                // Match HotkeyOverlay.reset() so the launcher can edit a fresh install
                // before the game has ever been opened.
                String[] defaults = {"E", "Q", "W", "R", "A", "S", "D", "F", "SPACE", "ESC"};
                for (int i = 0; i < defaults.length; i++) {
                    keys.add(new JSONObject().put("key", defaults[i])
                            .put("x", 0.12 + i * 0.084).put("y", 0.68));
                }
                return true;
            }
            JSONArray array = new JSONObject(json).getJSONArray("keys");
            for (int i = 0; i < array.length(); i++) keys.add(new JSONObject(array.getJSONObject(i).toString()));
            return !keys.isEmpty();
        } catch (Exception e) { return false; }
    }

    private void buildScreen() {
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(16), dp(12), dp(16), dp(12));
        root.setBackgroundColor(Color.rgb(18, 22, 29));

        TextView heading = text(getString(R.string.hotkey_editor_title), 20, true);
        root.addView(heading);
        TextView hint = text(getString(R.string.hotkey_editor_hint), 13, false);
        hint.setPadding(0, dp(5), 0, dp(10));
        root.addView(hint);

        stage = new FrameLayout(this);
        stage.setBackground(background(Color.rgb(27, 33, 43), dp(16), Color.rgb(65, 78, 94)));
        root.addView(stage, new LinearLayout.LayoutParams(-1, 0, 1));
        stage.addOnLayoutChangeListener((v,l,t,r,b,ol,ot,or,ob) -> {
            stageWidth = r-l; stageHeight = b-t;
            placeKeys();
        });

        controls = new LinearLayout(this);
        controls.setOrientation(LinearLayout.VERTICAL);
        controls.setPadding(dp(10), dp(8), dp(10), dp(6));
        controls.setBackground(background(Color.rgb(30, 37, 48), dp(14), Color.rgb(65, 78, 94)));
        LinearLayout.LayoutParams cp = new LinearLayout.LayoutParams(-1, -2);
        cp.topMargin = dp(10);
        root.addView(controls, cp);

        selectedTitle = text(getString(R.string.hotkey_editor_select), 14, true);
        controls.addView(selectedTitle);
        addSlider(getString(R.string.hotkey_editor_width), "widthScale", 45, 280, 100);
        addSlider(getString(R.string.hotkey_editor_height), "heightScale", 45, 280, 100);
        addSlider(getString(R.string.hotkey_editor_opacity), "alpha", 20, 100, 78);

        LinearLayout actions = new LinearLayout(this);
        actions.setGravity(Gravity.END);
        TextView cancel = action(getString(R.string.hotkey_editor_cancel), false);
        TextView save = action(getString(R.string.hotkey_editor_save), true);
        actions.addView(cancel);
        actions.addView(save);
        LinearLayout.LayoutParams ap = new LinearLayout.LayoutParams(-1, dp(48));
        ap.topMargin = dp(8);
        root.addView(actions, ap);
        cancel.setOnClickListener(v -> finish());
        save.setOnClickListener(v -> saveProfile());
        setContentView(root);
        placeKeys();
    }

    private TextView text(String value, int size, boolean bold) {
        TextView v = new TextView(this);
        v.setText(value); v.setTextSize(size); v.setTextColor(Color.rgb(235,239,245));
        if (bold) v.setTypeface(null, Typeface.BOLD);
        return v;
    }

    private GradientDrawable background(int color, int radius, int stroke) {
        GradientDrawable d = new GradientDrawable();
        d.setColor(color); d.setCornerRadius(radius); d.setStroke(dp(1), stroke);
        return d;
    }

    private TextView action(String label, boolean primary) {
        TextView v = text(label, 14, true);
        v.setGravity(Gravity.CENTER);
        v.setPadding(dp(18), 0, dp(18), 0);
        v.setBackground(background(primary ? Color.rgb(29,126,112) : Color.rgb(48,57,70),
                dp(12), primary ? Color.rgb(52,177,153) : Color.rgb(75,88,105)));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-2, -1);
        lp.leftMargin = dp(8);
        v.setLayoutParams(lp);
        return v;
    }

    private void placeKeys() {
        if (stage == null || stageWidth <= 0 || stageHeight <= 0) return;
        stage.removeAllViews();
        for (int i = 0; i < keys.size(); i++) {
            final int index = i;
            JSONObject k = keys.get(i);
            float size = (float) k.optDouble("size", 1);
            float ws = (float) k.optDouble("widthScale", 1);
            float hs = (float) k.optDouble("heightScale", 1);
            int w = Math.max(dp(28), Math.round(dp(48) * size * ws));
            int h = Math.max(dp(28), Math.round(dp(48) * size * hs));
            TextView button = text(k.optString("label", "").isEmpty()
                    ? k.optString("key", "?") : k.optString("label"), 12, true);
            button.setGravity(Gravity.CENTER);
            button.setSingleLine(true);
            button.setBackground(background(i == selected ? Color.rgb(35,112,103)
                    : Color.rgb(49,61,76), dp(10), i == selected
                    ? Color.rgb(95,222,193) : Color.rgb(103,119,139)));
            button.setAlpha((float) k.optDouble("alpha", .78));
            FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(w, h);
            lp.gravity = Gravity.TOP | Gravity.LEFT;
            stage.addView(button, lp);
            float x = (float) k.optDouble("x", .5);
            float y = (float) k.optDouble("y", .5);
            button.setX(x * stageWidth - w / 2f);
            button.setY(y * stageHeight - h / 2f);
            button.setOnTouchListener(new View.OnTouchListener() {
                float downX, downY, startX, startY;
                boolean moved;
                public boolean onTouch(View view, MotionEvent event) {
                    switch (event.getActionMasked()) {
                        case MotionEvent.ACTION_DOWN:
                            selected = index;
                            downX = event.getRawX(); downY = event.getRawY();
                            startX = view.getX(); startY = view.getY();
                            refreshSelection();
                            return true;
                        case MotionEvent.ACTION_MOVE:
                            float nx = startX + event.getRawX() - downX;
                            float ny = startY + event.getRawY() - downY;
                            moved |= Math.abs(nx-startX) + Math.abs(ny-startY) > dp(3);
                            view.setX(clamp(nx, 0, Math.max(0, stageWidth-view.getWidth())));
                            view.setY(clamp(ny, 0, Math.max(0, stageHeight-view.getHeight())));
                            try {
                                k.put("x", (view.getX()+view.getWidth()/2f)/stageWidth);
                                k.put("y", (view.getY()+view.getHeight()/2f)/stageHeight);
                            } catch (JSONException ignored) {}
                            return true;
                        case MotionEvent.ACTION_UP:
                        case MotionEvent.ACTION_CANCEL:
                            if (moved) view.performHapticFeedback(android.view.HapticFeedbackConstants.TEXT_HANDLE_MOVE);
                            return true;
                    }
                    return true;
                }
            });
        }
    }

    private float clamp(float v, float min, float max) { return Math.max(min, Math.min(max, v)); }

    private void addSlider(String label, String field, int min, int max, int fallback) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.VERTICAL);
        row.setPadding(0, dp(5), 0, dp(2));
        TextView value = text(label + ": --", 12, true);
        row.addView(value);
        SeekBar seek = new SeekBar(this);
        seek.setMax(max-min);
        seek.setProgress(fallback-min);
        seek.setMinimumHeight(dp(42));
        row.addView(seek);
        controls.addView(row);
        seek.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            public void onProgressChanged(SeekBar bar, int progress, boolean fromUser) {
                if (selected < 0 || selected >= keys.size()) return;
                int actual = progress + min;
                value.setText(label + ": " + actual + (field.equals("alpha") ? "%" : "%"));
                if (fromUser) {
                    try {
                        keys.get(selected).put(field, actual / 100.0);
                        placeKeys();
                    } catch (JSONException ignored) {}
                }
            }
            public void onStartTrackingTouch(SeekBar bar) {}
            public void onStopTrackingTouch(SeekBar bar) {}
        });
        seek.setTag(field);
    }

    private void refreshSelection() {
        if (selected < 0 || selected >= keys.size()) return;
        JSONObject k = keys.get(selected);
        selectedTitle.setText("الزر المحدد: " + k.optString("key", ""));
        for (int i = 1; i < controls.getChildCount(); i++) {
            View child = controls.getChildAt(i);
            if (!(child instanceof LinearLayout)) continue;
            LinearLayout row = (LinearLayout) child;
            if (row.getChildCount() < 2 || !(row.getChildAt(1) instanceof SeekBar)) continue;
            SeekBar bar = (SeekBar) row.getChildAt(1);
            String field = (String) bar.getTag();
            int val = (int) Math.round(k.optDouble(field,
                    field.equals("alpha") ? .78 : 1) * 100);
            bar.setProgress(Math.max(0, Math.min(bar.getMax(), val - (field.equals("alpha") ? 20 : 45))));
        }
        for (int i = 0; i < stage.getChildCount(); i++) {
            View child = stage.getChildAt(i);
            if (child instanceof TextView) {
                boolean active = i == selected;
                child.setBackground(background(active ? Color.rgb(35,112,103) : Color.rgb(49,61,76),
                        dp(10), active ? Color.rgb(95,222,193) : Color.rgb(103,119,139)));
            }
        }
    }

    private void saveProfile() {
        try {
            JSONArray array = new JSONArray();
            for (JSONObject key : keys) array.put(key);
            String layout = new JSONObject().put("keys", array).toString();
            JSONObject profiles = new JSONObject(prefs.getString("profiles", "{}"));
            String active = prefs.getString("active", DEFAULT_PROFILE);
            profiles.put(active, layout);
            prefs.edit().putString("profiles", profiles.toString())
                    .putString("active", active).apply();
            Toast.makeText(this, getString(R.string.hotkey_editor_saved), Toast.LENGTH_LONG).show();
            finish();
        } catch (Exception e) {
            Toast.makeText(this, getString(R.string.hotkey_editor_save_failed), Toast.LENGTH_LONG).show();
        }
    }
}
