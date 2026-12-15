package org.generals.hotkeys;

import android.app.Activity;
import android.app.AlertDialog;
import android.text.InputType;
import android.content.SharedPreferences;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Intent;
import android.graphics.Color;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.ShapeDrawable;
import android.graphics.drawable.shapes.PathShape;
import android.os.Bundle;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.widget.FrameLayout;
import android.widget.EditText;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.SeekBar;
import android.widget.TextView;
import android.widget.Toast;

import com.generalsx.zerohour.R;
import com.generalsx.zerohour.ThemeHelper;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;
import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;

import java.util.ArrayList;
import java.util.ArrayDeque;
import java.util.Arrays;
import java.util.List;

/** Launcher editor for the exact profile JSON consumed by HotkeyOverlay. */
public final class HotkeyLayoutEditorActivity extends Activity {
    private static final String PREFS = "hotkeys";
    private static final String DEFAULT_PROFILE = "الافتراضي";
    private final List<JSONObject> keys = new ArrayList<>();
    private final ArrayDeque<String> undo = new ArrayDeque<>();
    private SharedPreferences prefs;
    private FrameLayout stage;
    private View referenceBackdrop;
    private LinearLayout controls;
    private TextView selectedTitle;
    private int selected = -1;
    private String activeProfile = DEFAULT_PROFILE;
    private float density;
    private int stageWidth, stageHeight;
    private int rootWidth, rootHeight, stageLeft, stageTop;
    private int accent, surface, surfaceHigh, outline, foreground, muted;
    private int touchSlop;

    @Override
    protected void attachBaseContext(android.content.Context newBase) {
        super.attachBaseContext(com.generalsx.zerohour.LocaleHelper.wrap(newBase));
    }

    @Override public void onCreate(Bundle state) {
        ThemeHelper.apply(this);
        super.onCreate(state);
        setRequestedOrientation(android.content.pm.ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE);
        ThemeHelper.applyBars(this);
        applyGameViewportUi();
        setTitle(R.string.hotkey_editor_title);
        density = getResources().getDisplayMetrics().density;
        touchSlop = ViewConfiguration.get(this).getScaledTouchSlop();
        accent = themeColor(com.google.android.material.R.attr.colorPrimary, Color.rgb(105, 95, 210));
        surface = themeColor(android.R.attr.colorBackground, Color.rgb(25, 30, 39));
        surfaceHigh = blend(surface, accent, .10f);
        outline = blend(surface, foregroundFallback(), .24f);
        foreground = themeColor(android.R.attr.textColorPrimary, Color.rgb(235, 239, 245));
        muted = themeColor(android.R.attr.textColorSecondary, Color.rgb(165, 175, 188));
        prefs = getSharedPreferences(PREFS, MODE_PRIVATE);
        if (!loadActiveProfile()) {
            Toast.makeText(this, getString(R.string.hotkey_editor_load_failed), Toast.LENGTH_LONG).show();
            finish();
            return;
        }
        buildScreen();
    }

    private void applyGameViewportUi() {
        int flags = View.SYSTEM_UI_FLAG_LAYOUT_STABLE
                | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
                | View.SYSTEM_UI_FLAG_FULLSCREEN
                | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                | View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY;
        getWindow().getDecorView().setSystemUiVisibility(flags);
    }

    @Override public void onWindowFocusChanged(boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);
        if (hasFocus) applyGameViewportUi();
    }

    private int dp(float value) { return Math.round(value * density); }

    private int foregroundFallback() { return Color.rgb(235, 239, 245); }

    private int themeColor(int attr, int fallback) {
        android.util.TypedValue value = new android.util.TypedValue();
        return getTheme().resolveAttribute(attr, value, true) && value.data != 0
                ? value.data : fallback;
    }

    private int blend(int a, int b, float amount) {
        return Color.rgb(
                Math.round(Color.red(a) * (1 - amount) + Color.red(b) * amount),
                Math.round(Color.green(a) * (1 - amount) + Color.green(b) * amount),
                Math.round(Color.blue(a) * (1 - amount) + Color.blue(b) * amount));
    }

    private boolean loadActiveProfile() {
        try {
            JSONObject profiles = new JSONObject(prefs.getString("profiles", "{}"));
            String active = prefs.getString("active", DEFAULT_PROFILE);
            String json;
            if (profiles.length() == 0) {
                json = prefs.getString("layout", "");
                active = DEFAULT_PROFILE;
            } else {
                if (!profiles.has(active)) {
                    java.util.Iterator<String> names = profiles.keys();
                    active = names.hasNext() ? names.next() : DEFAULT_PROFILE;
                }
                json = profiles.optString(active, "");
            }
            activeProfile = active;
            keys.clear();
            if (json.isEmpty()) {
                String[] defaults = {"E", "Q", "W", "R", "A", "S", "D", "F", "SPACE", "ESC"};
                for (int i = 0; i < defaults.length; i++) {
                    keys.add(new JSONObject().put("key", defaults[i])
                            .put("x", 0.12 + i * 0.084).put("y", 0.68));
                }
                return true;
            }
            keys.addAll(readLayoutKeys(json));
            return !keys.isEmpty();
        } catch (Exception e) {
            return false;
        }
    }

    /** Parse and normalize a complete profile before mutating the editor state. */
    private List<JSONObject> readLayoutKeys(String json) throws Exception {
        JSONArray array = new JSONObject(json).getJSONArray("keys");
        if (array.length() == 0 || array.length() > 100) throw new IllegalArgumentException("Invalid key count");
        List<JSONObject> loaded = new ArrayList<>();
        for (int i = 0; i < array.length(); i++) {
            JSONObject key = new JSONObject(array.getJSONObject(i).toString());
            if (!normalizeImportedKey(key)) throw new IllegalArgumentException("Invalid key");
            loaded.add(key);
        }
        return loaded;
    }

    private void buildScreen() {
        FrameLayout root = new FrameLayout(this);
        root.setBackgroundColor(Color.rgb(8, 12, 18));

        // The editing canvas now occupies the complete game viewport. The HUD
        // reference is drawn underneath the draggable keys, using the supplied
        // 2460x1080 screenshot's proportions and anchor regions.
        stage = new FrameLayout(this);
        stage.setClipChildren(false);
        referenceBackdrop = new GameReferenceBackdrop(this);
        stage.addView(referenceBackdrop, new FrameLayout.LayoutParams(-1, -1));
        root.addView(stage, new FrameLayout.LayoutParams(-1, -1));

        root.addOnLayoutChangeListener((v, l, t, r, b, ol, ot, or, ob) -> {
            rootWidth = r - l;
            rootHeight = b - t;
            stageWidth = rootWidth;
            stageHeight = rootHeight;
            stageLeft = 0;
            stageTop = 0;
            placeKeys();
        });

        LinearLayout header = new LinearLayout(this);
        header.setOrientation(LinearLayout.VERTICAL);
        header.setPadding(dp(12), dp(7), dp(12), dp(7));
        header.setBackground(background(0xE817202A, dp(13), 0x884A5968));
        TextView heading = text(getString(R.string.hotkey_editor_title), 17, true);
        header.addView(heading);
        TextView hint = text("حرّك الأزرار فوق معاينة واجهة اللعبة — مساحة المعاينة تمثل الشاشة كاملة", 11, false);
        hint.setTextColor(muted);
        header.addView(hint);

        HorizontalScrollView toolsScroll = new HorizontalScrollView(this);
        toolsScroll.setHorizontalScrollBarEnabled(false);
        LinearLayout tools = new LinearLayout(this);
        tools.setGravity(Gravity.CENTER_VERTICAL);
        tools.setOrientation(LinearLayout.HORIZONTAL);
        String[] labels = {"＋ إضافة", "حذف", "الشكل", "اللون", "الأيقونة", "النوع",
                "المفتاح", "الاسم", "إعدادات", "تكرار", "تراجع", "الملفات",
                "خيارات", "نسخ", "لصق", "تصدير", "استيراد", "افتراضي"};
        for (int i = 0; i < labels.length; i++)
            tools.addView(action(labels[i], i == 0), i == 0
                    ? new LinearLayout.LayoutParams(-2, dp(36)) : spacedTool());
        toolsScroll.addView(tools);
        header.addView(toolsScroll);
        root.addView(header, new FrameLayout.LayoutParams(-1, -2, Gravity.TOP));

        ((TextView) tools.getChildAt(0)).setOnClickListener(v -> addKey());
        ((TextView) tools.getChildAt(1)).setOnClickListener(v -> deleteSelected());
        ((TextView) tools.getChildAt(2)).setOnClickListener(v -> chooseShape());
        ((TextView) tools.getChildAt(3)).setOnClickListener(v -> chooseColor());
        ((TextView) tools.getChildAt(4)).setOnClickListener(v -> editIcon());
        ((TextView) tools.getChildAt(5)).setOnClickListener(v -> chooseType());
        ((TextView) tools.getChildAt(6)).setOnClickListener(v -> editKeyName());
        ((TextView) tools.getChildAt(7)).setOnClickListener(v -> editLabel());
        ((TextView) tools.getChildAt(8)).setOnClickListener(v -> editAdvanced());
        ((TextView) tools.getChildAt(9)).setOnClickListener(v -> duplicateSelected());
        ((TextView) tools.getChildAt(10)).setOnClickListener(v -> undoEdit());
        ((TextView) tools.getChildAt(11)).setOnClickListener(v -> profilesDialog());
        ((TextView) tools.getChildAt(12)).setOnClickListener(v -> settingsDialog());
        ((TextView) tools.getChildAt(13)).setOnClickListener(v -> exportClipboard());
        ((TextView) tools.getChildAt(14)).setOnClickListener(v -> importClipboard());
        ((TextView) tools.getChildAt(15)).setOnClickListener(v -> exportShare());
        ((TextView) tools.getChildAt(16)).setOnClickListener(v -> importFile());
        ((TextView) tools.getChildAt(17)).setOnClickListener(v -> resetLayout());

        controls = new LinearLayout(this);
        controls.setOrientation(LinearLayout.VERTICAL);
        controls.setPadding(dp(10), dp(6), dp(10), dp(7));
        controls.setBackground(background(0xE817202A, dp(14), 0x884A5968));
        selectedTitle = text(getString(R.string.hotkey_editor_select), 12, true);
        controls.addView(selectedTitle);

        LinearLayout sliderHeader = new LinearLayout(this);
        sliderHeader.setGravity(Gravity.CENTER_VERTICAL);
        TextView sliderToggle = action("الحجم والشفافية  ⌃", false);
        sliderHeader.addView(sliderToggle);
        controls.addView(sliderHeader);
        HorizontalScrollView sliderScroll = new HorizontalScrollView(this);
        sliderScroll.setHorizontalScrollBarEnabled(false);
        LinearLayout sliders = new LinearLayout(this);
        sliders.setOrientation(LinearLayout.HORIZONTAL);
        sliderScroll.addView(sliders);
        controls.addView(sliderScroll);
        sliderScroll.setVisibility(View.GONE);
        sliderToggle.setOnClickListener(v -> {
            boolean show = sliderScroll.getVisibility() != View.VISIBLE;
            sliderScroll.setVisibility(show ? View.VISIBLE : View.GONE);
            sliderToggle.setText(show ? "الحجم والشفافية  ⌄" : "الحجم والشفافية  ⌃");
        });

        LinearLayout previousControls = controls;
        controls = sliders;
        addSlider(getString(R.string.hotkey_editor_width), "widthScale", 45, 280, 100);
        addSlider(getString(R.string.hotkey_editor_height), "heightScale", 45, 280, 100);
        addSlider(getString(R.string.hotkey_editor_opacity), "alpha", 20, 100, 78);
        controls = previousControls;

        LinearLayout actions = new LinearLayout(this);
        actions.setGravity(Gravity.END | Gravity.CENTER_VERTICAL);
        TextView cancel = action(getString(R.string.hotkey_editor_cancel), false);
        TextView save = action(getString(R.string.hotkey_editor_save), true);
        actions.addView(cancel);
        actions.addView(save);
        controls.addView(actions);
        cancel.setOnClickListener(v -> finish());
        save.setOnClickListener(v -> saveProfile());
        FrameLayout.LayoutParams controlsParams =
                new FrameLayout.LayoutParams(-1, -2, Gravity.TOP);
        controlsParams.topMargin = dp(118);
        root.addView(controls, controlsParams);

        setContentView(root);
        header.post(() -> {
            FrameLayout.LayoutParams params = (FrameLayout.LayoutParams) controls.getLayoutParams();
            params.topMargin = header.getBottom() + dp(6);
            controls.setLayoutParams(params);
        });
        stage.post(this::placeKeys);
    }

    /** Lightweight HUD guide based on the supplied in-game screenshot (2460x1080).
     *  It is intentionally a guide, not a second interactive game surface. */
    private final class GameReferenceBackdrop extends View {
        private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        GameReferenceBackdrop(android.content.Context context) { super(context); }

        private void panel(Canvas canvas, float l, float t, float r, float b, int color) {
            p.setColor(color);
            p.setStyle(Paint.Style.FILL);
            canvas.drawRoundRect(l, t, r, b, dp(5), dp(5), p);
            p.setColor(0xAA4B6D91);
            p.setStyle(Paint.Style.STROKE);
            p.setStrokeWidth(dp(1.2f));
            canvas.drawRoundRect(l, t, r, b, dp(5), dp(5), p);
            p.setStyle(Paint.Style.FILL);
        }

        @Override protected void onDraw(Canvas canvas) {
            super.onDraw(canvas);
            // Reference image is 1820x800; scale it proportionally to 2460x1080
            // so HUD anchors remain at the same relative screen positions.
            canvas.save();
            canvas.scale(getWidth() / 2460f, getHeight() / 1080f);
            p.setShader(new android.graphics.LinearGradient(0, 0, 0, 1080,
                    0xFF111827, 0xFF080B11, android.graphics.Shader.TileMode.CLAMP));
            canvas.drawRect(0, 0, 2460, 1080, p);
            p.setShader(null);

            // A subdued battlefield silhouette: the reference screenshot is
            // intentionally darkened to keep movable hotkeys legible.
            p.setColor(0xFF171D25);
            canvas.drawRect(0, 0, 2460, 820, p);
            p.setColor(0xFF202833);
            p.setStrokeWidth(5);
            canvas.drawLine(0, 260, 1100, 260, p);
            canvas.drawLine(500, 0, 820, 560, p);
            canvas.drawLine(1480, 0, 1700, 620, p);
            canvas.drawLine(900, 0, 1230, 620, p);
            p.setColor(0xFF2A303B);
            p.setStrokeWidth(26);
            canvas.drawLine(500, 610, 1180, 400, p);
            canvas.drawLine(1180, 400, 1800, 650, p);
            for (int i = 0; i < 8; i++) {
                float x = 930 + (i % 4) * 92;
                float y = 260 + (i / 4) * 150;
                panel(canvas, x, y, x + 72, y + 58, 0xCC303946);
            }

            // Exact HUD proportions traced from the supplied 1820x800 image.
            // Minimap: x=0..315, y=548..800.
            panel(canvas, 0, 740, 426, 1080, 0xF0060A10);
            p.setColor(0xFF465365);
            p.setStrokeWidth(3);
            canvas.drawRect(48, 754, 414, 1068, p);
            p.setColor(0xFF3B4639);
            canvas.drawRect(52, 760, 408, 1064, p);
            p.setColor(0xFF6B704C);
            p.setStrokeWidth(2);
            canvas.drawLine(65, 1035, 170, 820, p);
            canvas.drawLine(170, 820, 370, 785, p);
            p.setColor(0xFFB5A53F);
            p.setStyle(Paint.Style.STROKE);
            Path viewCone = new Path();
            viewCone.moveTo(258, 760); viewCone.lineTo(392, 760);
            viewCone.lineTo(366, 890); viewCone.lineTo(286, 890); viewCone.close();
            canvas.drawPath(viewCone, p);
            p.setStyle(Paint.Style.FILL);

            // Small plus control above the minimap.
            panel(canvas, 8, 682, 98, 735, 0xDD26323F);
            p.setColor(0xFFE0E7EF);
            p.setTextSize(42);
            canvas.drawText("+", 43, 723, p);

            // Main command strip at the bottom centre.
            panel(canvas, 762, 870, 1698, 1080, 0xF0060A10);
            p.setColor(0xFF26313E);
            canvas.drawRect(780, 892, 1680, 1080, p);
            p.setColor(0xFF5C91D4);
            p.setStrokeWidth(5);
            canvas.drawLine(775, 875, 1688, 875, p);
            p.setColor(0xFF59D64D);
            canvas.drawRect(778, 884, 1028, 892, p);
            panel(canvas, 1138, 850, 1328, 888, 0xFF05090E);
            p.setColor(0xFFE5EAF0);
            p.setTextSize(28);
            canvas.drawText("$ 5500", 1182, 878, p);
            // The small command buttons at the upper-left of this strip.
            panel(canvas, 778, 918, 846, 963, 0xFF657381);
            panel(canvas, 778, 966, 846, 1010, 0xFF657381);
            panel(canvas, 778, 1040, 846, 1076, 0xFF657381);

            // Right command panel and the vertical selection/command meter.
            panel(canvas, 2088, 873, 2460, 1080, 0xF0060A10);
            p.setColor(0xFF315D9C);
            p.setStrokeWidth(5);
            canvas.drawLine(2095, 878, 2448, 878, p);
            panel(canvas, 2340, 694, 2460, 774, 0xDD0A111A);
            p.setColor(0xFF83B6E9);
            p.setStyle(Paint.Style.STROKE);
            p.setStrokeWidth(5);
            canvas.drawRect(2395, 886, 2438, 1068, p);
            p.setStyle(Paint.Style.FILL);
            p.setColor(0xFF4F83C1);
            canvas.drawRect(2404, 906, 2429, 1048, p);
            // Status stars over the right panel.
            p.setColor(0xFF6D9BD1);
            p.setTextSize(38);
            canvas.drawText("★★★", 2342, 884, p);

            // Top status and timer anchors.
            p.setColor(0xFFBBC5D1);
            p.setTextSize(22);
            canvas.drawText("73  |  GAME STATUS", 105, 46, p);
            canvas.drawText("00:00:43", 2310, 46, p);
            p.setColor(0xFF9EAABD);
            p.setTextSize(20);
            canvas.drawText("0% BUILD", 1190, 194, p);
            canvas.restore();
        }
    }
    private LinearLayout.LayoutParams spacedTool() {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-2, dp(40));
        lp.setMarginStart(dp(7));
        return lp;
    }

    private TextView text(String value, int size, boolean bold) {
        TextView v = new TextView(this);
        v.setText(value);
        v.setTextSize(size);
        v.setTextColor(foreground);
        if (bold) v.setTypeface(null, Typeface.BOLD);
        return v;
    }

    private GradientDrawable background(int color, int radius, int stroke) {
        GradientDrawable d = new GradientDrawable();
        d.setColor(color);
        d.setCornerRadius(radius);
        d.setStroke(dp(1), stroke);
        return d;
    }

    private TextView action(String label, boolean primary) {
        TextView v = text(label, 14, true);
        v.setGravity(Gravity.CENTER);
        v.setPadding(dp(18), 0, dp(18), 0);
        v.setBackground(background(primary ? accent : blend(surfaceHigh, foreground, .05f),
                dp(12), primary ? blend(accent, foreground, .25f) : outline));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-2, -1);
        lp.setMarginStart(dp(8));
        v.setLayoutParams(lp);
        return v;
    }

    private int[] keySize(JSONObject key) {
        float base = 48f * (float) key.optDouble("size", 1);
        String shape = key.optString("shape", "SQUARE");
        float shapeWidth = "RECT".equals(shape) ? 1.6f : "PILL".equals(shape) ? 2f : 1f;
        int w = Math.max(dp(24), dp(base * shapeWidth * (float) key.optDouble("widthScale", 1)));
        int h = Math.max(dp(24), dp(base * (float) key.optDouble("heightScale", 1)));
        return new int[]{w, h};
    }

    private android.graphics.drawable.Drawable keyBackground(JSONObject key, boolean active) {
        int custom = key.optInt("color", 0);
        int fill = custom == 0 ? surfaceHigh : blend(custom, surface, .42f);
        if (active) fill = blend(fill, accent, .34f);
        String shape = key.optString("shape", "SQUARE");
        Path path = new Path();
        switch (shape) {
            case "CIRCLE": path.addCircle(50, 50, 49, Path.Direction.CW); break;
            case "HEX": path.moveTo(25, 2); path.lineTo(75, 2); path.lineTo(98, 50); path.lineTo(75, 98); path.lineTo(25, 98); path.lineTo(2, 50); path.close(); break;
            case "RECT": path.addRoundRect(2, 2, 98, 98, 7, 7, Path.Direction.CW); break;
            case "SQUIRCLE": path.addRoundRect(2, 2, 98, 98, 34, 34, Path.Direction.CW); break;
            case "DIAMOND": path.moveTo(50, 2); path.lineTo(98, 50); path.lineTo(50, 98); path.lineTo(2, 50); path.close(); break;
            case "OCTAGON": path.moveTo(29, 2); path.lineTo(71, 2); path.lineTo(98, 29); path.lineTo(98, 71); path.lineTo(71, 98); path.lineTo(29, 98); path.lineTo(2, 71); path.lineTo(2, 29); path.close(); break;
            case "PILL": path.addRoundRect(2, 2, 98, 98, 49, 49, Path.Direction.CW); break;
            case "SHIELD": path.moveTo(2, 15); path.lineTo(50, 2); path.lineTo(98, 15); path.lineTo(98, 55); path.quadTo(98, 84, 50, 98); path.quadTo(2, 84, 2, 55); path.close(); break;
            case "CUT": path.moveTo(25, 2); path.lineTo(98, 2); path.lineTo(98, 75); path.lineTo(75, 98); path.lineTo(2, 98); path.lineTo(2, 25); path.close(); break;
            default: path.addRoundRect(2, 2, 98, 98, 10, 10, Path.Direction.CW);
        }
        ShapeDrawable drawable = new ShapeDrawable(new PathShape(path, 100, 100));
        drawable.getPaint().setColor(fill);
        drawable.getPaint().setStyle(android.graphics.Paint.Style.FILL_AND_STROKE);
        drawable.getPaint().setStrokeWidth(dp(active ? 2 : 1));
        drawable.getPaint().setStrokeJoin(android.graphics.Paint.Join.ROUND);
        drawable.getPaint().setStrokeCap(android.graphics.Paint.Cap.ROUND);
        drawable.getPaint().setColorFilter(null);
        drawable.setIntrinsicWidth(dp(48)); drawable.setIntrinsicHeight(dp(48));
        return drawable;
    }
    private void placeKeys() {
        if (stage == null || stageWidth <= 0 || stageHeight <= 0) return;
        for (int child = stage.getChildCount() - 1; child >= 0; child--) {
            if (stage.getChildAt(child) != referenceBackdrop) stage.removeViewAt(child);
        }
        for (int i = 0; i < keys.size(); i++) {
            final int index = i;
            JSONObject key = keys.get(i);
            int[] size = keySize(key);
            FrameLayout item = new FrameLayout(this);
            FrameLayout.LayoutParams itemLp = new FrameLayout.LayoutParams(size[0], size[1]);
            stage.addView(item, itemLp);

            String label = key.optString("label", "").isEmpty()
                    ? key.optString("key", "?") : key.optString("label");
            String icon = key.optString("icon", "");
            TextView button = text(icon.isEmpty() ? label : icon + "\n" + label, 12, true);
            button.setGravity(Gravity.CENTER);
            button.setMaxLines(2);
            button.setIncludeFontPadding(false);
            button.setBackground(keyBackground(key, i == selected));
            button.setAlpha((float) key.optDouble("alpha", .78));
            item.addView(button, new FrameLayout.LayoutParams(-1, -1));

            if (i == selected) addResizeHandle(item, key);

            float x = (float) key.optDouble("x", .5);
            float y = (float) key.optDouble("y", .5);
            item.setX(clamp(x * Math.max(1, rootWidth) - stageLeft - size[0] / 2f, 0, Math.max(0, stageWidth - size[0])));
            item.setY(clamp(y * Math.max(1, rootHeight) - stageTop - size[1] / 2f, 0, Math.max(0, stageHeight - size[1])));
            item.setOnTouchListener((view, event) -> moveTouch(view, key, index, event));
        }
    }

    private void addResizeHandle(FrameLayout item, JSONObject key) {
        // Large invisible hit area, with a small visible circular grip in the corner.
        FrameLayout hitTarget = new FrameLayout(this);
        FrameLayout.LayoutParams hitLp = new FrameLayout.LayoutParams(dp(44), dp(44),
                Gravity.BOTTOM | Gravity.RIGHT);
        View dot = new View(this);
        GradientDrawable shape = new GradientDrawable();
        shape.setShape(GradientDrawable.OVAL);
        shape.setColor(accent);
        shape.setStroke(dp(2), Color.WHITE);
        dot.setBackground(shape);
        dot.setElevation(dp(3));
        FrameLayout.LayoutParams dotLp = new FrameLayout.LayoutParams(dp(16), dp(16),
                Gravity.BOTTOM | Gravity.RIGHT);
        hitTarget.addView(dot, dotLp);
        item.addView(hitTarget, hitLp);
        hitTarget.setContentDescription(getString(R.string.hotkey_editor_hint));
        hitTarget.setOnTouchListener((view, event) -> resizeTouch(view, item, key, event));
    }

    private boolean moveTouch(View item, JSONObject key, int index, MotionEvent event) {
        switch (event.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                selected = index;
                refreshSelection();
                item.setTag(new float[]{event.getRawX(), event.getRawY(), item.getX(), item.getY(), 0f});
                return true;
            case MotionEvent.ACTION_MOVE: {
                float[] start = (float[]) item.getTag();
                if (start == null) return true;
                float dx = event.getRawX() - start[0];
                float dy = event.getRawY() - start[1];
                if (Math.abs(dx) + Math.abs(dy) > touchSlop) {
                    if (start.length > 4 && start[4] == 0f) {
                        pushUndo();
                        start[4] = 1f;
                    }
                    float x = clamp(start[2] + dx, 0, Math.max(0, stageWidth - item.getWidth()));
                    float y = clamp(start[3] + dy, 0, Math.max(0, stageHeight - item.getHeight()));
                    if (prefs.getBoolean("snap", false)) {
                        float grid = dp(24);
                        x = clamp(Math.round((stageLeft + x + item.getWidth() / 2f) / grid) * grid - stageLeft - item.getWidth() / 2f, 0, Math.max(0, stageWidth - item.getWidth()));
                        y = clamp(Math.round((stageTop + y + item.getHeight() / 2f) / grid) * grid - stageTop - item.getHeight() / 2f, 0, Math.max(0, stageHeight - item.getHeight()));
                    }
                    item.setX(x);
                    item.setY(y);
                    try {
                        key.put("x", (stageLeft + x + item.getWidth() / 2f) / Math.max(1, rootWidth));
                        key.put("y", (stageTop + y + item.getHeight() / 2f) / Math.max(1, rootHeight));
                    } catch (JSONException ignored) {}
                }
                return true;
            }
            case MotionEvent.ACTION_UP:
                if (prefs.getBoolean("haptic", true)) item.performHapticFeedback(android.view.HapticFeedbackConstants.TEXT_HANDLE_MOVE);
                return true;
            case MotionEvent.ACTION_CANCEL:
                return true;
            default:
                return true;
        }
    }

    private boolean resizeTouch(View handle, FrameLayout item, JSONObject key, MotionEvent event) {
        switch (event.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                float[] start = new float[]{
                        event.getRawX(), event.getRawY(),
                        (float) key.optDouble("widthScale", 1),
                        (float) key.optDouble("heightScale", 1),
                        item.getX() + item.getWidth() / 2f,
                        item.getY() + item.getHeight() / 2f,
                        0f
                };
                handle.setTag(start);
                return true;
            case MotionEvent.ACTION_MOVE: {
                float[] s = (float[]) handle.getTag();
                if (s == null) return true;
                float base = dp(48 * (float) key.optDouble("size", 1));
                String shape = key.optString("shape", "SQUARE");
                float shapeWidth = base * ("RECT".equals(shape) ? 1.6f : "PILL".equals(shape) ? 2f : 1f);
                float dx = event.getRawX() - s[0];
                float dy = event.getRawY() - s[1];
                if (Math.abs(dx) + Math.abs(dy) > touchSlop && s[6] == 0f) {
                    pushUndo();
                    s[6] = 1f;
                }
                float width = clamp(s[2] + dx / Math.max(dp(24), shapeWidth), .45f, 2.8f);
                float height = clamp(s[3] + dy / Math.max(dp(24), base), .45f, 2.8f);
                try {
                    key.put("widthScale", width);
                    key.put("heightScale", height);
                } catch (JSONException ignored) {}
                int[] size = keySize(key);
                FrameLayout.LayoutParams lp = (FrameLayout.LayoutParams) item.getLayoutParams();
                lp.width = size[0];
                lp.height = size[1];
                item.setLayoutParams(lp);
                item.setX(clamp(s[4] - size[0] / 2f, 0, Math.max(0, stageWidth - size[0])));
                item.setY(clamp(s[5] - size[1] / 2f, 0, Math.max(0, stageHeight - size[1])));
                try {
                    key.put("x", (stageLeft + item.getX() + size[0] / 2f) / Math.max(1, rootWidth));
                    key.put("y", (stageTop + item.getY() + size[1] / 2f) / Math.max(1, rootHeight));
                } catch (JSONException ignored) {}
                return true;
            }
            case MotionEvent.ACTION_UP:
                item.performHapticFeedback(android.view.HapticFeedbackConstants.TEXT_HANDLE_MOVE);
                refreshSelection();
                return true;
            case MotionEvent.ACTION_CANCEL:
                return true;
            default:
                return true;
        }
    }

    private float clamp(float v, float min, float max) { return Math.max(min, Math.min(max, v)); }

    private void addSlider(String label, String field, int min, int max, int fallback) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.VERTICAL);
        row.setPadding(0, dp(6), 0, dp(3));

        LinearLayout heading = new LinearLayout(this);
        heading.setGravity(Gravity.CENTER_VERTICAL);
        TextView title = text(label, 13, true);
        heading.addView(title, new LinearLayout.LayoutParams(0, dp(30), 1f));

        TextView value = text(fallback + "%", 12, true);
        value.setGravity(Gravity.CENTER);
        value.setMinWidth(dp(54));
        value.setPadding(dp(9), 0, dp(9), 0);
        value.setBackground(background(blend(accent, surface, .78f), dp(9),
                blend(accent, surface, .30f)));
        value.setTextColor(accent);
        heading.addView(value, new LinearLayout.LayoutParams(-2, dp(28)));
        row.addView(heading);

        SeekBar seek = new SeekBar(this);
        seek.setMax(max - min);
        seek.setProgress(fallback - min);
        seek.setMinimumHeight(dp(48));
        seek.setPadding(dp(8), dp(8), dp(8), dp(8));
        seek.setProgressTintList(android.content.res.ColorStateList.valueOf(accent));
        seek.setThumbTintList(android.content.res.ColorStateList.valueOf(blend(accent, Color.WHITE, .28f)));
        seek.setProgressBackgroundTintList(android.content.res.ColorStateList.valueOf(outline));
        seek.setContentDescription(label);
        row.addView(seek);
        controls.addView(row, new LinearLayout.LayoutParams(dp(190), -2));

        seek.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            public void onProgressChanged(SeekBar bar, int progress, boolean fromUser) {
                int actual = progress + min;
                value.setText(actual + "%");
                if (fromUser && selected >= 0 && selected < keys.size()) {
                    try {
                        keys.get(selected).put(field, actual / 100.0);
                        placeKeys();
                    } catch (JSONException ignored) {}
                }
            }
            public void onStartTrackingTouch(SeekBar bar) { pushUndo(); }
            public void onStopTrackingTouch(SeekBar bar) {}
        });

        // Keep the slider responsive to a continuous finger drag, including
        // touches that begin anywhere along the track. The native SeekBar still
        // handles its normal thumb, keyboard and accessibility interactions.
        seek.setOnTouchListener((view, event) -> {
            int action = event.getActionMasked();
            if (action == MotionEvent.ACTION_DOWN || action == MotionEvent.ACTION_MOVE
                    || action == MotionEvent.ACTION_UP) {
                view.getParent().requestDisallowInterceptTouchEvent(true);
                float usableWidth = view.getWidth() - view.getPaddingLeft() - view.getPaddingRight();
                if (usableWidth > 0) {
                    float fraction = (event.getX() - view.getPaddingLeft()) / usableWidth;
                    fraction = Math.max(0f, Math.min(1f, fraction));
                    int progress = Math.round(fraction * seek.getMax());
                    seek.setProgress(progress);
                }
            } else if (action == MotionEvent.ACTION_CANCEL && view.getParent() != null) {
                view.getParent().requestDisallowInterceptTouchEvent(false);
            }
            return false;
        });
        seek.setTag(field);
    }

    private void refreshSelection() {
        if (selected < 0 || selected >= keys.size()) {
            selectedTitle.setText(getString(R.string.hotkey_editor_select));
            return;
        }
        JSONObject key = keys.get(selected);
        selectedTitle.setText(getString(R.string.hotkey_editor_select) + ": "
                + key.optString("label", key.optString("key", "")));
        HorizontalScrollView sliderScroll = (HorizontalScrollView) controls.getChildAt(2);
        LinearLayout sliderRows = (LinearLayout) sliderScroll.getChildAt(0);
        for (int i = 0; i < sliderRows.getChildCount(); i++) {
            View child = sliderRows.getChildAt(i);
            if (!(child instanceof LinearLayout)) continue;
            LinearLayout row = (LinearLayout) child;
            if (row.getChildCount() < 2 || !(row.getChildAt(1) instanceof SeekBar)) continue;
            SeekBar bar = (SeekBar) row.getChildAt(1);
            String field = (String) bar.getTag();
            int min = field.equals("alpha") ? 20 : 45;
            int val = (int) Math.round(key.optDouble(field, field.equals("alpha") ? .78 : 1) * 100);
            bar.setProgress(Math.max(0, Math.min(bar.getMax(), val - min)));
        }
        int keyIndex = 0;
        for (int childIndex = 0; childIndex < stage.getChildCount(); childIndex++) {
            View child = stage.getChildAt(childIndex);
            if (child == referenceBackdrop || !(child instanceof FrameLayout)) continue;
            if (keyIndex >= keys.size()) break;
            FrameLayout item = (FrameLayout) child;
            if (item.getChildCount() == 0) { keyIndex++; continue; }
            boolean active = keyIndex == selected;
            View button = item.getChildAt(0);
            button.setBackground(keyBackground(keys.get(keyIndex), active));
            if (active && item.getChildCount() == 1) addResizeHandle(item, keys.get(keyIndex));
            else if (!active && item.getChildCount() > 1) item.removeViewAt(1);
            keyIndex++;
        }
    }

    private void pushUndo() {
        try {
            JSONArray snapshot = new JSONArray();
            for (JSONObject key : keys) snapshot.put(new JSONObject(key.toString()));
            undo.push(snapshot.toString());
            while (undo.size() > 30) undo.removeLast();
        } catch (Exception ignored) {}
    }

    private void undoEdit() {
        if (undo.isEmpty()) { Toast.makeText(this, "لا توجد تعديلات للتراجع", Toast.LENGTH_SHORT).show(); return; }
        try {
            JSONArray snapshot = new JSONArray(undo.pop());
            keys.clear();
            for (int i = 0; i < snapshot.length(); i++) keys.add(snapshot.getJSONObject(i));
            selected = -1; placeKeys(); selectedTitle.setText(getString(R.string.hotkey_editor_select));
        } catch (Exception ignored) {}
    }

    private void duplicateSelected() {
        if (!hasSelection()) return;
        if (keys.size() >= 100) {
            Toast.makeText(this, "الحد الأقصى 100 زر في التخطيط", Toast.LENGTH_SHORT).show();
            return;
        }
        pushUndo();
        try {
            JSONObject copy = new JSONObject(keys.get(selected).toString());
            copy.put("x", clamp((float) copy.optDouble("x", .5) + .06f, 0, 1));
            copy.put("y", clamp((float) copy.optDouble("y", .5) + .06f, 0, 1));
            keys.add(copy); selected = keys.size() - 1; placeKeys(); refreshSelection();
        } catch (Exception ignored) {}
    }

    private void chooseType() {
        if (!hasSelection()) return;
        String[] types = {"CLICK", "TOGGLE", "GROUP", "MACRO", "PANEL"};
        new AlertDialog.Builder(this).setTitle("نوع الزر").setItems(types, (d, which) -> {
            pushUndo();
            try {
                JSONObject key = keys.get(selected); key.put("type", types[which]);
                if (which == 3) { key.put("key", "M"); if (key.optString("macro").isEmpty()) key.put("macro", "Q, W, E"); }
                else if (which == 4) { key.put("target", Math.max(1, key.optInt("target", 1))); key.put("key", "P" + key.optInt("target", 1)); }
                else if ("M".equals(key.optString("key")) || key.optString("key").matches("P[1-3]")) key.put("key", "A");
                placeKeys(); refreshSelection();
            } catch (Exception ignored) {}
        }).show();
    }

    private void editKeyName() {
        if (!hasSelection()) return;
        JSONObject key = keys.get(selected);
        String type = key.optString("type", "CLICK");
        if ("MACRO".equals(type) || "PANEL".equals(type)) { Toast.makeText(this, "هذا النوع يستخدم اسماً تلقائياً", Toast.LENGTH_SHORT).show(); return; }
        EditText input = new EditText(this); input.setSingleLine(true);
        input.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS);
        input.setHint("CTRL+SHIFT+Q"); input.setText(key.optString("key", ""));
        new AlertDialog.Builder(this).setTitle("اختصار الزر").setView(input).setNegativeButton("إلغاء", null)
                .setPositiveButton("حفظ", (d, w) -> {
                    String value = input.getText().toString().trim().toUpperCase(java.util.Locale.ROOT);
                    if (!validKeyName(value)) { Toast.makeText(this, "اختصار غير صالح", Toast.LENGTH_SHORT).show(); return; }
                    pushUndo(); try { key.put("key", value); placeKeys(); refreshSelection(); } catch (Exception ignored) {}
                }).show();
    }

    private boolean validMacroSequence(String sequence) {
        if (sequence == null || sequence.trim().isEmpty()) return false;
        boolean any = false;
        for (String step : sequence.toUpperCase(java.util.Locale.ROOT).trim().split("[,\\s]+")) {
            if (step.isEmpty()) continue;
            if (step.matches("WAIT[0-9]{1,5}")) continue;
            if (!validKeyName(step)) return false;
            any = true;
        }
        return any;
    }

    /** Same key-combo grammar used by the in-game overlay: optional unique
     * modifiers followed by exactly one supported main key. */
    private boolean validKeyName(String name) {
        if (name == null || name.isEmpty()) return false;
        String[] parts = name.split("[+]", -1);
        if (parts.length == 0 || parts.length > 4) return false;
        java.util.HashSet<String> modifiers = new java.util.HashSet<>();
        for (int i = 0; i < parts.length - 1; i++) {
            String part = parts[i];
            if (!("CTRL".equals(part) || "SHIFT".equals(part) || "ALT".equals(part))
                    || !modifiers.add(part)) return false;
        }
        String main = parts[parts.length - 1];
        boolean valid = main.matches("[A-Z]") || main.matches("[0-9]") || main.matches("F([1-9]|1[0-2])");
        valid |= Arrays.asList("SPACE","ESC","TAB","ENTER","BACKSPACE","DELETE","INSERT","HOME","END",
                "PAGEUP","PAGEDOWN","UP","DOWN","LEFT","RIGHT","CTRL","SHIFT","ALT",
                "COMMA","PERIOD","MINUS","EQUALS","GRAVE").contains(main);
        return valid;
    }

    /** Normalizes imported JSON to the exact ranges consumed by HotkeyOverlay. */
    private boolean normalizeImportedKey(JSONObject key) throws JSONException {
        String name = key.optString("key", "").trim().toUpperCase(java.util.Locale.ROOT);
        double x = key.optDouble("x", Double.NaN), y = key.optDouble("y", Double.NaN);
        if (!Double.isFinite(x) || !Double.isFinite(y) || x < 0 || x > 1 || y < 0 || y > 1) return false;

        String type = key.optString("type", key.optBoolean("toggle", false) ? "TOGGLE" : "CLICK")
                .trim().toUpperCase(java.util.Locale.ROOT);
        if (!Arrays.asList("CLICK", "TOGGLE", "GROUP", "MACRO", "PANEL").contains(type)) return false;

        if ("CLICK".equals(type) || "TOGGLE".equals(type) || "GROUP".equals(type)) {
            if (!validKeyName(name)) return false;
        } else if ("MACRO".equals(type)) {
            String macro = key.optString("macro", "");
            if (!validMacroSequence(macro)) return false;
            name = "M";
        } else {
            int target = Math.max(1, Math.min(3, key.optInt("target", 1)));
            key.put("target", target);
            name = "P" + target;
        }

        String shape = key.optString("shape", "SQUARE").toUpperCase(java.util.Locale.ROOT);
        if (!Arrays.asList("SQUARE","CIRCLE","RECT","HEX","SQUIRCLE","DIAMOND","OCTAGON","PILL","SHIELD","CUT").contains(shape))
            shape = "SQUARE";
        key.put("key", name).put("type", type).put("shape", shape)
                .put("x", x).put("y", y)
                .put("size", clamp((float) key.optDouble("size", 1), .5f, 2f))
                .put("widthScale", clamp((float) key.optDouble("widthScale", 1), .45f, 2.8f))
                .put("heightScale", clamp((float) key.optDouble("heightScale", 1), .45f, 2.8f))
                .put("alpha", clamp((float) key.optDouble("alpha", .78), .2f, 1f))
                .put("panel", Math.max(0, Math.min(3, key.optInt("panel", 0))))
                .put("delay", Math.max(10, Math.min(2000, key.optInt("delay", 60))));
        return true;
    }
    private void editLabel() {
        if (!hasSelection()) return;
        EditText input = new EditText(this); input.setSingleLine(true); input.setText(keys.get(selected).optString("label", ""));
        new AlertDialog.Builder(this).setTitle("اسم الزر").setView(input).setNegativeButton("إلغاء", null)
                .setPositiveButton("حفظ", (d, w) -> { pushUndo(); try { keys.get(selected).put("label", input.getText().toString().trim()); placeKeys(); } catch (Exception ignored) {} }).show();
    }

    private void editAdvanced() {
        if (!hasSelection()) return;
        JSONObject key = keys.get(selected);
        if ("MACRO".equals(key.optString("type", "CLICK"))) {
            EditText input = new EditText(this); input.setText(key.optString("macro", "")); input.setHint("Q, W, CTRL+1, WAIT200, E");
            new AlertDialog.Builder(this).setTitle("تسلسل الماكرو").setView(input).setNegativeButton("إلغاء", null)
                    .setPositiveButton("حفظ", (d, w) -> {
                        String sequence = input.getText().toString().trim();
                        if (!validMacroSequence(sequence)) { Toast.makeText(this, "تسلسل الماكرو غير صالح", Toast.LENGTH_SHORT).show(); return; }
                        pushUndo();
                        try { key.put("macro", sequence); } catch (Exception ignored) {}
                        final String[] delays = {"30 ms", "60 ms", "100 ms", "200 ms", "400 ms"};
                        final int[] values = {30, 60, 100, 200, 400};
                        int current = key.optInt("delay", 60), selectedDelay = 1;
                        for (int i = 0; i < values.length; i++) if (values[i] == current) selectedDelay = i;
                        new AlertDialog.Builder(this).setTitle("الفاصل بين ضغطات الماكرو").setSingleChoiceItems(delays, selectedDelay, (dialog, which) -> {
                            try { key.put("delay", values[which]); } catch (Exception ignored) {}
                            dialog.dismiss();
                        }).setNegativeButton("إغلاق", null).show();
                    }).show();
        } else if ("PANEL".equals(key.optString("type", "CLICK"))) {
            String[] targets = {"لوحة 1", "لوحة 2", "لوحة 3"};
            new AlertDialog.Builder(this).setTitle("اللوحة التي يتحكم بها الزر").setSingleChoiceItems(targets, Math.max(0, key.optInt("target", 1) - 1), (d, which) -> {
                pushUndo(); try { key.put("target", which + 1); key.put("key", "P" + (which + 1)); } catch (Exception ignored) {}
                d.dismiss(); placeKeys(); refreshSelection();
            }).show();
        } else {
            String[] options = {"ظاهر دائماً", "المجموعة 1", "المجموعة 2", "المجموعة 3"};
            new AlertDialog.Builder(this).setTitle("مجموعة ظهور الزر").setItems(options, (d, which) -> { pushUndo(); try { key.put("panel", which); } catch (Exception ignored) {} }).show();
        }
    }

    private void settingsDialog() {
        String[] labels = {"المحاذاة للشبكة", "الاهتزاز", "تفعيل مجموعات التحكم", "تفعيل الماكرو", "تفعيل اللوحات", "الإخفاء التلقائي"};
        String[] fields = {"snap", "haptic", "f_groups", "f_macro", "f_panels", "autohide"};
        boolean[] checked = new boolean[fields.length];
        for (int i = 0; i < fields.length; i++) checked[i] = prefs.getBoolean(fields[i], i == 1 || i == 2 || i == 3 || i == 4);
        new AlertDialog.Builder(this).setTitle("خيارات محرر الأزرار")
                .setMultiChoiceItems(labels, checked, (dialog, which, value) -> checked[which] = value)
                .setPositiveButton("حفظ", (dialog, which) -> {
                    SharedPreferences.Editor edit = prefs.edit();
                    for (int i = 0; i < fields.length; i++) edit.putBoolean(fields[i], checked[i]);
                    edit.apply();
                }).setNegativeButton("إلغاء", null).show();
    }
    private void profilesDialog() {
        JSONObject profiles;
        try { profiles = new JSONObject(prefs.getString("profiles", "{}")); }
        catch (Exception e) { profiles = new JSONObject(); }
        String[] names = new String[profiles.length() + 1];
        names[0] = "＋ ملف شخصي جديد";
        java.util.Iterator<String> iterator = profiles.keys();
        int index = 1;
        while (iterator.hasNext()) names[index++] = iterator.next();
        new AlertDialog.Builder(this).setTitle("ملفات تخطيط الأزرار")
                .setItems(names, (dialog, which) -> {
                    if (which == 0) createProfile();
                    else profileActions(names[which]);
                }).setNegativeButton("إغلاق", null).show();
    }

    private void createProfile() {
        EditText input = new EditText(this);
        input.setSingleLine(true);
        input.setHint("اسم الملف");
        new AlertDialog.Builder(this).setTitle("إنشاء ملف تخطيط")
                .setView(input).setNegativeButton("إلغاء", null)
                .setPositiveButton("إنشاء", (d, w) -> {
                    String name = input.getText().toString().trim();
                    if (name.isEmpty()) return;
                    try {
                        JSONObject all = new JSONObject(prefs.getString("profiles", "{}"));
                        String base = name;
                        int suffix = 2;
                        while (all.has(name)) name = base + " " + suffix++;
                        String current = serializeKeys();
                        all.put(activeProfile, current);
                        all.put(name, current);
                        activeProfile = name;
                        prefs.edit().putString("profiles", all.toString())
                                .putString("active", name).putString("layout", current).apply();
                        // Undo history belongs to one profile and must never leak into another.
                        undo.clear();
                        selected = -1;
                        placeKeys();
                        selectedTitle.setText("الملف: " + name);
                        refreshSelection();
                        Toast.makeText(this, "تم إنشاء الملف", Toast.LENGTH_SHORT).show();
                    } catch (Exception ignored) {}
                }).show();
    }

    private void profileActions(String name) {
        String[] actions = {"تفعيل الملف", "إعادة تسمية", "نسخ الملف", "حذف الملف"};
        new AlertDialog.Builder(this).setTitle(name).setItems(actions, (d, which) -> {
            if (which == 0) switchProfile(name);
            else if (which == 1) renameProfile(name);
            else if (which == 2) duplicateProfile(name);
            else deleteProfile(name);
        }).show();
    }

    private void persistCurrentProfile(JSONObject all) throws Exception {
        String current = serializeKeys();
        all.put(activeProfile, current);
        prefs.edit().putString("profiles", all.toString())
                .putString("active", activeProfile).putString("layout", current).apply();
    }

    private void switchProfile(String name) {
        try {
            JSONObject all = new JSONObject(prefs.getString("profiles", "{}"));
            persistCurrentProfile(all);
            String target = all.optString(name, "");
            List<JSONObject> loaded = readLayoutKeys(target);
            keys.clear();
            keys.addAll(loaded);
            activeProfile = name;
            prefs.edit().putString("profiles", all.toString()).putString("active", name)
                    .putString("layout", target).apply();
            selected = -1;
            undo.clear();
            placeKeys();
            selectedTitle.setText("الملف: " + name);
        } catch (Exception e) {
            Toast.makeText(this, "تعذر فتح الملف", Toast.LENGTH_SHORT).show();
        }
    }

    private void renameProfile(String oldName) {
        EditText input = new EditText(this);
        input.setSingleLine(true);
        input.setText(oldName);
        new AlertDialog.Builder(this).setTitle("إعادة تسمية الملف").setView(input)
                .setNegativeButton("إلغاء", null)
                .setPositiveButton("حفظ", (d, w) -> {
                    String newName = input.getText().toString().trim();
                    if (newName.isEmpty() || newName.equals(oldName)) return;
                    try {
                        JSONObject all = new JSONObject(prefs.getString("profiles", "{}"));
                        if (all.has(newName)) {
                            Toast.makeText(this, "يوجد ملف بهذا الاسم", Toast.LENGTH_SHORT).show();
                            return;
                        }
                        if (oldName.equals(activeProfile)) all.put(oldName, serializeKeys());
                        Object data = all.get(oldName);
                        all.remove(oldName);
                        all.put(newName, data);
                        if (oldName.equals(activeProfile)) activeProfile = newName;
                        prefs.edit().putString("profiles", all.toString())
                                .putString("active", activeProfile).apply();
                        selectedTitle.setText("الملف: " + activeProfile);
                    } catch (Exception ignored) {}
                }).show();
    }

    private void duplicateProfile(String sourceName) {
        try {
            JSONObject all = new JSONObject(prefs.getString("profiles", "{}"));
            if (sourceName.equals(activeProfile)) all.put(sourceName, serializeKeys());
            String newName = sourceName + " - نسخة";
            int suffix = 2;
            while (all.has(newName)) newName = sourceName + " - نسخة " + suffix++;
            all.put(newName, all.get(sourceName));
            prefs.edit().putString("profiles", all.toString()).apply();
            Toast.makeText(this, "تم نسخ الملف: " + newName, Toast.LENGTH_SHORT).show();
        } catch (Exception ignored) {}
    }

    private void deleteProfile(String name) {
        new AlertDialog.Builder(this).setTitle("حذف الملف")
                .setMessage("هل تريد حذف ملف " + name + "؟")
                .setNegativeButton("إلغاء", null)
                .setPositiveButton("حذف", (d, w) -> {
                    try {
                        JSONObject all = new JSONObject(prefs.getString("profiles", "{}"));
                        if (all.length() <= 1) {
                            Toast.makeText(this, "لا يمكن حذف آخر ملف", Toast.LENGTH_SHORT).show();
                            return;
                        }
                        all.remove(name);
                        if (name.equals(activeProfile)) {
                            String next = all.keys().next();
                            activeProfile = next;
                            List<JSONObject> loaded = readLayoutKeys(all.getString(next));
                            keys.clear();
                            keys.addAll(loaded);
                            prefs.edit().putString("layout", all.getString(next))
                                    .putString("active", next).apply();
                            selected = -1;
                            undo.clear();
                            placeKeys();
                            selectedTitle.setText("الملف: " + next);
                            refreshSelection();
                        }
                        prefs.edit().putString("profiles", all.toString())
                                .putString("active", activeProfile).apply();
                    } catch (Exception ignored) {}
                }).show();
    }

    private String serializeKeys() throws JSONException {
        JSONArray array = new JSONArray(); for (JSONObject key : keys) array.put(key);
        return new JSONObject().put("keys", array).toString();
    }
    private void addKey() {
        EditText input = new EditText(this);
        input.setSingleLine(true);
        input.setHint("مثال: CTRL+S");
        input.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS);
        new AlertDialog.Builder(this).setTitle("إضافة زر").setView(input)
                .setNegativeButton("إلغاء", null)
                .setPositiveButton("إضافة", (d, w) -> {
                    if (keys.size() >= 100) {
                        Toast.makeText(this, "الحد الأقصى 100 زر في التخطيط", Toast.LENGTH_SHORT).show();
                        return;
                    }
                    String name = input.getText().toString().trim().toUpperCase(java.util.Locale.ROOT);
                    if (!validKeyName(name)) {
                        Toast.makeText(this, "اختصار غير صالح", Toast.LENGTH_SHORT).show();
                        return;
                    }
                    pushUndo();
                    try {
                        keys.add(new JSONObject().put("key", name).put("x", .5).put("y", .5)
                                .put("size", 1).put("alpha", .78).put("shape", "SQUARE"));
                        selected = keys.size() - 1;
                        placeKeys();
                        refreshSelection();
                    } catch (JSONException ignored) {}
                }).show();
    }

    private void deleteSelected() {
        if (!hasSelection()) return;
        pushUndo();
        keys.remove(selected);
        selected = keys.isEmpty() ? -1 : Math.min(selected, keys.size() - 1);
        placeKeys();
        if (selected >= 0) refreshSelection();
        else selectedTitle.setText("لم يتم تحديد زر");
    }

    private void chooseShape() {
        if (!hasSelection()) return;
        String[] shapes = {"SQUARE", "CIRCLE", "RECT", "HEX", "SQUIRCLE", "DIAMOND", "OCTAGON", "PILL", "SHIELD", "CUT"};
        new AlertDialog.Builder(this).setTitle("شكل الزر").setItems(shapes, (d, which) -> {
            pushUndo();
            try { keys.get(selected).put("shape", shapes[which]); placeKeys(); refreshSelection(); }
            catch (JSONException ignored) {}
        }).show();
    }

    private void chooseColor() {
        if (!hasSelection()) return;
        String[] names = {"افتراضي", "أزرق", "أحمر", "أخضر", "أصفر", "بنفسجي", "برتقالي", "وردي"};
        int[] colors = {0, 0xFF4FC3F7, 0xFFEF5350, 0xFF66BB6A, 0xFFFFCA28, 0xFFAB47BC, 0xFFFFA726, 0xFFF06292};
        new AlertDialog.Builder(this).setTitle("لون الزر").setItems(names, (d, which) -> {
            pushUndo();
            try { keys.get(selected).put("color", colors[which]); placeKeys(); refreshSelection(); }
            catch (JSONException ignored) {}
        }).show();
    }

    private void editIcon() {
        if (!hasSelection()) return;
        EditText input = new EditText(this);
        input.setSingleLine(true);
        input.setHint("⚔  ★  ✈");
        input.setText(keys.get(selected).optString("icon", ""));
        new AlertDialog.Builder(this).setTitle("أيقونة الزر").setView(input)
                .setNegativeButton("إلغاء", null)
                .setPositiveButton("حفظ", (d, w) -> {
                    pushUndo();
                    try { keys.get(selected).put("icon", input.getText().toString()); placeKeys(); }
                    catch (JSONException ignored) {}
                }).show();
    }

    private boolean hasSelection() {
        if (selected >= 0 && selected < keys.size()) return true;
        Toast.makeText(this, "حدد زراً أولاً", Toast.LENGTH_SHORT).show();
        return false;
    }

    private void exportShare() {
        try {
            JSONObject bundle = new JSONObject(serializeKeys()).put("name", activeProfile);
            Intent send = new Intent(Intent.ACTION_SEND);
            send.setType("application/json");
            send.putExtra(Intent.EXTRA_SUBJECT, "hotkeys-" + activeProfile + ".json");
            send.putExtra(Intent.EXTRA_TEXT, bundle.toString(2));
            startActivity(Intent.createChooser(send, "تصدير تخطيط الأزرار"));
        } catch (Exception e) {
            Toast.makeText(this, "تعذر تصدير التخطيط", Toast.LENGTH_SHORT).show();
        }
    }

    private void importFile() {
        try {
            Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT);
            intent.addCategory(Intent.CATEGORY_OPENABLE);
            intent.setType("*/*");
            startActivityForResult(intent, 8842);
        } catch (Exception e) {
            Toast.makeText(this, "تعذر فتح مدير الملفات", Toast.LENGTH_SHORT).show();
        }
    }

    @Override protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode != 8842 || resultCode != RESULT_OK || data == null || data.getData() == null) return;
        try (InputStream input = getContentResolver().openInputStream(data.getData());
             BufferedReader reader = new BufferedReader(new InputStreamReader(input, StandardCharsets.UTF_8))) {
            if (reader == null) throw new IllegalArgumentException();
            StringBuilder raw = new StringBuilder();
            String line;
            while ((line = reader.readLine()) != null && raw.length() < 1_000_000) raw.append(line).append('\n');
            if (raw.length() >= 1_000_000) throw new IllegalArgumentException();
            applyImportedLayout(raw.toString());
        } catch (Exception e) {
            Toast.makeText(this, "تعذر قراءة ملف التخطيط", Toast.LENGTH_LONG).show();
        }
    }

    private void applyImportedLayout(String raw) {
        try {
            JSONObject root = new JSONObject(raw);
            JSONArray incoming = root.getJSONArray("keys");
            if (incoming.length() == 0 || incoming.length() > 100) throw new IllegalArgumentException();
            List<JSONObject> loaded = new ArrayList<>();
            for (int i = 0; i < incoming.length(); i++) {
                JSONObject key = new JSONObject(incoming.getJSONObject(i).toString());
                if (!normalizeImportedKey(key)) throw new IllegalArgumentException();
                loaded.add(key);
            }
            pushUndo();
            keys.clear();
            keys.addAll(loaded);
            String importedName = root.optString("name", "").trim();
            if (!importedName.isEmpty() && !importedName.equals(activeProfile)) {
                JSONObject all = new JSONObject(prefs.getString("profiles", "{}"));
                String base = importedName;
                int suffix = 2;
                while (all.has(importedName)) importedName = base + " " + suffix++;
                activeProfile = importedName;
            }
            saveImportedProfile();
            selected = -1;
            placeKeys();
            selectedTitle.setText("الملف: " + activeProfile);
            Toast.makeText(this, "تم استيراد التخطيط بنجاح", Toast.LENGTH_SHORT).show();
        } catch (Exception e) {
            Toast.makeText(this, "ملف التخطيط غير صالح", Toast.LENGTH_LONG).show();
        }
    }

    private void exportClipboard() {
        try {
            JSONObject bundle = new JSONObject(serializeKeys()).put("name", activeProfile);
            ClipboardManager manager = (ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
            manager.setPrimaryClip(ClipData.newPlainText("hotkeys", bundle.toString(2)));
            Toast.makeText(this, "تم نسخ تخطيط الأزرار", Toast.LENGTH_SHORT).show();
        } catch (Exception e) {
            Toast.makeText(this, "تعذر نسخ التخطيط", Toast.LENGTH_SHORT).show();
        }
    }

    private void importClipboard() {
        try {
            ClipboardManager manager = (ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
            ClipData clip = manager.getPrimaryClip();
            if (clip == null || clip.getItemCount() == 0) throw new IllegalArgumentException();
            applyImportedLayout(String.valueOf(clip.getItemAt(0).coerceToText(this)));
        } catch (Exception e) {
            Toast.makeText(this, "الحافظة لا تحتوي ملف تخطيط صالح", Toast.LENGTH_LONG).show();
        }
    }

    private void saveImportedProfile() throws Exception {
        String layout = serializeKeys();
        JSONObject profiles = new JSONObject(prefs.getString("profiles", "{}"));
        profiles.put(activeProfile, layout);
        prefs.edit().putString("profiles", profiles.toString())
                .putString("active", activeProfile).putString("layout", layout).apply();
    }

    private void resetLayout() {
        new AlertDialog.Builder(this).setTitle("استعادة التخطيط الافتراضي")
                .setMessage("سيتم استبدال الأزرار الحالية بالتخطيط الافتراضي. يمكنك التراجع قبل الحفظ.")
                .setNegativeButton("إلغاء", null)
                .setPositiveButton("استعادة", (d, w) -> {
                    pushUndo();
                    keys.clear();
                    String[] defaults = {"E", "Q", "W", "R", "A", "S", "D", "F", "SPACE", "ESC"};
                    for (int i = 0; i < defaults.length; i++) {
                        try {
                            keys.add(new JSONObject().put("key", defaults[i])
                                    .put("x", 0.12 + (i % 5) * 0.09)
                                    .put("y", 0.66 + (i / 5) * 0.10)
                                    .put("size", 1).put("widthScale", 1).put("heightScale", 1)
                                    .put("alpha", .78).put("shape", "SQUARE").put("type", "CLICK"));
                        } catch (Exception ignored) {}
                    }
                    selected = -1;
                    placeKeys();
                    selectedTitle.setText(getString(R.string.hotkey_editor_select));
                }).show();
    }

    private void saveProfile() {
        try {
            String layout = serializeKeys();
            JSONObject profiles = new JSONObject(prefs.getString("profiles", "{}"));
            profiles.put(activeProfile, layout);
            prefs.edit().putString("profiles", profiles.toString())
                    .putString("active", activeProfile).putString("layout", layout).apply();
            Toast.makeText(this, getString(R.string.hotkey_editor_saved), Toast.LENGTH_LONG).show();
            finish();
        } catch (Exception e) {
            Toast.makeText(this, getString(R.string.hotkey_editor_save_failed), Toast.LENGTH_LONG).show();
        }
    }
}