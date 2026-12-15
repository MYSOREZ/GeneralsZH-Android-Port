package org.generals.hotkeys;

import android.animation.ValueAnimator;
import android.app.Activity;
import android.app.Dialog;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.ContentValues;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.res.ColorStateList;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.graphics.Region;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.net.Uri;
import android.os.Build;
import android.os.Environment;
import android.os.Handler;
import android.os.Looper;
import android.provider.MediaStore;
import android.text.Editable;
import android.text.InputType;
import android.text.TextUtils;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.HapticFeedbackConstants;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowManager;
import android.view.inputmethod.EditorInfo;
import android.widget.ArrayAdapter;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.ListPopupWindow;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.Switch;
import android.widget.TextView;
import android.widget.Toast;

import com.generalsx.zerohour.R;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;
import org.libsdl.app.SDLActivity;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * On-screen hotkeys with an in-game editor. Use: HotkeyOverlay.attach(this);
 *
 * Every hotkey is its own small view added straight to the activity's content
 * view, so Android's split-touch routing lets one finger hold a hotkey while
 * another finger plays on the game surface.
 *
 * Features: layout profiles, duplicate / undo, snap-to-grid, haptics, key types
 * (Click, Toggle, Control group, Macro, Panel switch), per-key colour / icon,
 * themes, live preview, auto-hide, export / import as file.
 *
 * For "import from file" add this to your SDLActivity subclass:
 *   protected void onActivityResult(int r, int c, Intent d) {
 *       super.onActivityResult(r, c, d);
 *       HotkeyOverlay.onActivityResult(r, c, d);
 *   }
 */
public class HotkeyOverlay {
    private enum Shape { CIRCLE, SQUARE, RECT, HEX, SQUIRCLE, DIAMOND, OCTAGON, PILL, SHIELD, CUT }

    /** CLICK: held while touched. TOGGLE: tap on / tap off. GROUP: tap = recall, hold = assign
     *  (CTRL+key). MACRO: sends a sequence of keys. PANEL: shows / hides keys of a panel. */
    private enum Type { CLICK, TOGGLE, GROUP, MACRO, PANEL }

    private static final int ACCENT = 0xFFE0B550;
    private static final int TEAL = 0xFF6FB3BD;
    private static final int PANEL_BG = 0xF0141920;
    private static final int LINE = 0xFF2E3A46;
    private static final int GREEN = 0xFF2E7D6B;
    private static final int RED = 0xFFE57373;
    private static final int LATCH_ON = 0xFF7CE08A;
    // design tokens used by the dialogs
    private static final int CARD = 0xFF161B22;
    private static final int SURFACE = 0xFF1E252E;
    private static final int SURFACE_HI = 0xFF2A343F;
    private static final int OUTLINE = 0xFF36414E;
    private static final int TXT = 0xFFEEF2F6;
    private static final int DIM = 0xFF8F9BA8;
    private static final int PRIMARY = 0xFF2FBF9F;
    private static final int REQ_IMPORT = 7731;
    private static final String DEFAULT_PROFILE = "الافتراضي";

    private static HotkeyOverlay instance;

    // ------------------------------------------------------------ static data

    private static final String[] MODIFIERS = {"CTRL", "SHIFT", "ALT"};
    private static final String[] MAIN_KEYS = buildKeyList();

    private static String[] buildKeyList() {
        List<String> l = new ArrayList<>();
        for (char c = 'A'; c <= 'Z'; c++) l.add(String.valueOf(c));
        for (char c = '0'; c <= '9'; c++) l.add(String.valueOf(c));
        for (int i = 1; i <= 12; i++) l.add("F" + i);
        Collections.addAll(l, "SPACE", "ESC", "TAB", "ENTER", "BACKSPACE", "DELETE", "INSERT",
                "HOME", "END", "PAGEUP", "PAGEDOWN", "UP", "DOWN", "LEFT", "RIGHT",
                "CTRL", "SHIFT", "ALT", "COMMA", "PERIOD", "MINUS", "EQUALS", "GRAVE");
        return l.toArray(new String[0]);
    }

    private static final int[] COLOR_VALUES = {
            0, 0xFF4FC3F7, 0xFFEF5350, 0xFF66BB6A, 0xFFFFCA28, 0xFFAB47BC, 0xFFFFA726, 0xFFF06292};
    private static final String[] ICON_SYMBOLS = {
            "", "⚔", "🛡", "🏠", "🔧", "💣", "✈", "🚩", "🎯", "✚", "⚡", "★", "▶", "⏹", "🔁", "👁", "⛏", "🚁"};
    private static final int[] DELAYS = {30, 60, 100, 200, 400};
    private static final String[] DELAY_SHORT = {"30", "60", "100", "200", "400"};

    private static class Theme {
        final int fill, fillDown, stroke, text;
        Theme(int fill, int fillDown, int stroke, int text) {
            this.fill = fill; this.fillDown = fillDown; this.stroke = stroke; this.text = text;
        }
    }

    private static final Theme[] THEMES = {
            new Theme(0xCC17222A, 0xFF2C4A55, 0xFF6FB3BD, 0xFFFFFFFF),
            new Theme(0xDD0B0B0D, 0xFF2A2A30, 0xFF555B63, 0xFFEDEDED),
            new Theme(0x33FFFFFF, 0x88FFFFFF, 0x99FFFFFF, 0xFFFFFFFF),
            new Theme(0xDD2A3320, 0xFF4A5A36, 0xFF8A9A5B, 0xFFE6EBD2),
            new Theme(0xCC0A0A1A, 0xFF1D2A5C, 0xFF00E5FF, 0xFFE0FBFF)};

    private static int mix(int a, int b, float t) {
        int r = Math.round(Color.red(a) + (Color.red(b) - Color.red(a)) * t);
        int g = Math.round(Color.green(a) + (Color.green(b) - Color.green(a)) * t);
        int bl = Math.round(Color.blue(a) + (Color.blue(b) - Color.blue(a)) * t);
        return Color.argb(Color.alpha(a), r, g, bl);
    }

    /** Builds the outline of a button shape inside r. Shared by the keys and the picker previews. */
    private static void shapePath(Path path, RectF r, Shape s, float d) {
        path.reset();
        float w = r.width(), h = r.height(), m = Math.min(w, h);
        switch (s) {
            case CIRCLE:
                path.addOval(r, Path.Direction.CW);
                break;
            case HEX:
                path.moveTo(r.left + w * 0.25f, r.top);
                path.lineTo(r.left + w * 0.75f, r.top);
                path.lineTo(r.right, r.centerY());
                path.lineTo(r.left + w * 0.75f, r.bottom);
                path.lineTo(r.left + w * 0.25f, r.bottom);
                path.lineTo(r.left, r.centerY());
                path.close();
                break;
            case RECT:
                path.addRoundRect(r, 6 * d, 6 * d, Path.Direction.CW);
                break;
            case SQUIRCLE:
                path.addRoundRect(r, m * 0.36f, m * 0.36f, Path.Direction.CW);
                break;
            case DIAMOND:
                path.moveTo(r.centerX(), r.top);
                path.lineTo(r.right, r.centerY());
                path.lineTo(r.centerX(), r.bottom);
                path.lineTo(r.left, r.centerY());
                path.close();
                break;
            case OCTAGON: {
                float c = m * 0.29f;
                path.moveTo(r.left + c, r.top);
                path.lineTo(r.right - c, r.top);
                path.lineTo(r.right, r.top + c);
                path.lineTo(r.right, r.bottom - c);
                path.lineTo(r.right - c, r.bottom);
                path.lineTo(r.left + c, r.bottom);
                path.lineTo(r.left, r.bottom - c);
                path.lineTo(r.left, r.top + c);
                path.close();
                break;
            }
            case PILL:
                path.addRoundRect(r, m / 2f, m / 2f, Path.Direction.CW);
                break;
            case SHIELD:
                path.moveTo(r.left, r.top + h * 0.14f);
                path.lineTo(r.centerX(), r.top);
                path.lineTo(r.right, r.top + h * 0.14f);
                path.lineTo(r.right, r.top + h * 0.55f);
                path.quadTo(r.right, r.top + h * 0.86f, r.centerX(), r.bottom);
                path.quadTo(r.left, r.top + h * 0.86f, r.left, r.top + h * 0.55f);
                path.close();
                break;
            case CUT: {
                float c = m * 0.24f;
                path.moveTo(r.left + c, r.top);
                path.lineTo(r.right, r.top);
                path.lineTo(r.right, r.bottom - c);
                path.lineTo(r.right - c, r.bottom);
                path.lineTo(r.left, r.bottom);
                path.lineTo(r.left, r.top + c);
                path.close();
                break;
            }
            default: // SQUARE
                path.addRoundRect(r, 10 * d, 10 * d, Path.Direction.CW);
        }
    }

    /** Fraction of the button width the label may use, so text never leaves the shape. */
    private static float textFrac(Shape s) {
        switch (s) {
            case CIRCLE: return 0.68f;
            case HEX: return 0.66f;
            case OCTAGON: return 0.70f;
            case DIAMOND: return 0.50f;
            case SHIELD: return 0.64f;
            case SQUIRCLE: return 0.74f;
            case PILL: return 0.82f;
            default: return 0.82f;
        }
    }

    // ------------------------------------------------------------ key model

    private static class Key {
        String name;
        float x, y;              // centre, as a fraction of the screen
        Shape shape = Shape.SQUARE;
        float size = 1f;         // base multiplier of 48dp
        float widthScale = 1f;
        float heightScale = 1f;
        float alpha = 0.78f;
        Type type = Type.CLICK;
        String label = "";       // optional text shown instead of the key name
        String icon = "";        // optional symbol shown on the button
        int color = 0;           // 0 = theme default
        int panel = 0;           // 0 = always visible, 1..3 = visible while that panel is open
        int target = 1;          // PANEL type: the panel this key opens / closes
        String macro = "";       // MACRO type: steps separated by commas or spaces
        int delay = 60;          // MACRO type: ms between steps

        Key(String name, float x, float y) { this.name = name; this.x = x; this.y = y; }

        boolean isKeyType() { return type == Type.CLICK || type == Type.TOGGLE || type == Type.GROUP; }

        void copyFrom(Key o) {
            name = o.name; x = o.x; y = o.y; shape = o.shape; size = o.size;
            widthScale = o.widthScale; heightScale = o.heightScale; alpha = o.alpha;
            type = o.type; label = o.label; icon = o.icon; color = o.color; panel = o.panel;
            target = o.target; macro = o.macro; delay = o.delay;
        }

        Key copy() { Key k = new Key(name, x, y); k.copyFrom(this); return k; }
    }

    // ------------------------------------------------------- key sending

    private static void sendDown(String combo) {
        for (String p : combo.split("\\+")) SDLActivity.onNativeKeyDown(code(p));
    }

    private static void sendUp(String combo) {
        String[] parts = combo.split("\\+");
        for (int i = parts.length - 1; i >= 0; i--) SDLActivity.onNativeKeyUp(code(parts[i]));
    }

    private static int code(String name) {
        switch (name) {
            case "ESC": name = "ESCAPE"; break;
            case "CTRL": name = "CTRL_LEFT"; break;
            case "SHIFT": name = "SHIFT_LEFT"; break;
            case "ALT": name = "ALT_LEFT"; break;
            case "DEL":
            case "DELETE": name = "FORWARD_DEL"; break;
            case "BACKSPACE": name = "DEL"; break;
            case "HOME": name = "MOVE_HOME"; break;
            case "END": name = "MOVE_END"; break;
            case "PAGEUP": name = "PAGE_UP"; break;
            case "PAGEDOWN": name = "PAGE_DOWN"; break;
            case "CAPSLOCK": name = "CAPS_LOCK"; break;
            case "UP":
            case "DOWN":
            case "LEFT":
            case "RIGHT": name = "DPAD_" + name; break;
        }
        return KeyEvent.keyCodeFromString("KEYCODE_" + name);
    }

    private static boolean valid(String name) {
        if (name == null || name.isEmpty()) return false;
        String[] parts = name.split("\\+", -1);
        if (parts.length == 0 || parts.length > 4) return false;
        java.util.HashSet<String> modifiers = new java.util.HashSet<>();
        for (int i = 0; i < parts.length - 1; i++) {
            String part = parts[i];
            if (!(part.equals("CTRL") || part.equals("SHIFT") || part.equals("ALT"))
                    || !modifiers.add(part)) return false;
        }
        String main = parts[parts.length - 1];
        boolean supported = main.matches("[A-Z]") || main.matches("[0-9]")
                || main.matches("F([1-9]|1[0-2])");
        supported |= Arrays.asList("SPACE", "ESC", "TAB", "ENTER", "BACKSPACE", "DELETE", "INSERT",
                "HOME", "END", "PAGEUP", "PAGEDOWN", "UP", "DOWN", "LEFT", "RIGHT",
                "CTRL", "SHIFT", "ALT", "COMMA", "PERIOD", "MINUS", "EQUALS", "GRAVE").contains(main);
        return supported && code(main) != KeyEvent.KEYCODE_UNKNOWN;
    }

    private static boolean macroValid(String s) {
        if (s == null || s.trim().isEmpty()) return false;
        boolean any = false;
        for (String st : s.trim().toUpperCase(Locale.ROOT).split("[,\\s]+")) {
            if (st.isEmpty()) continue;
            if (st.matches("WAIT\\d{1,5}")) continue;
            if (!valid(st)) return false;
            any = true;
        }
        return any;
    }

    // ------------------------------------------------------------- views

    /** One on-screen button, drawn in its own shape and hit-tested against that shape. */
    private static class KeyView extends View {
        final Key key;
        final float density;
        final Theme theme;
        boolean selected, down, lit, editMode, consumed;
        Runnable pending;
        private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint stroke = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint glow = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint text = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint iconPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint tag = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Path path = new Path();
        private final Region region = new Region();
        private Shader shader;
        private int shTop, shBot, shH = -1;

        KeyView(Context c, Key key, float density, Theme theme) {
            super(c);
            this.key = key;
            this.density = density;
            this.theme = theme;
            fill.setStyle(Paint.Style.FILL);
            stroke.setStyle(Paint.Style.STROKE);
            glow.setStyle(Paint.Style.STROKE);
            tag.setStyle(Paint.Style.FILL);
            tag.setTextAlign(Paint.Align.CENTER);
            tag.setFakeBoldText(true);
            text.setTextAlign(Paint.Align.CENTER);
            text.setFakeBoldText(true);
            iconPaint.setTextAlign(Paint.Align.CENTER);
        }

        private void buildPath(int w, int h) {
            float i = Math.max(1f, density) * 3;
            RectF r = new RectF(i, i, w - i, h - i);
            shapePath(path, r, key.shape, density);
            region.setPath(path, new Region(0, 0, Math.max(w, 1), Math.max(h, 1)));
        }

        @Override
        protected void onSizeChanged(int w, int h, int ow, int oh) {
            buildPath(w, h);
        }

        /** Re-reads shape / colours after the key's fields changed (used by the live preview). */
        void refreshLook() {
            buildPath(getWidth(), getHeight());
            invalidate();
        }

        /** True when the point is inside the drawn shape, not just its bounding box. */
        boolean hit(float x, float y) {
            return region.contains(Math.round(x), Math.round(y));
        }

        /** Sends the key press / release to the game. Safe to call repeatedly. */
        void setDown(boolean d) {
            if (d == down) return;
            down = d;
            if (key.isKeyType()) {
                if (d) sendDown(key.name); else sendUp(key.name);
            }
            setAlpha(d ? 1f : key.alpha);
            invalidate();
        }

        private void drawLabel(Canvas canvas, String s, float ts, float avail, float cx, float cy) {
            text.setTextSize(ts);
            float tw = text.measureText(s);
            if (tw > avail) text.setTextSize(ts * avail / tw);
            Paint.FontMetrics fm = text.getFontMetrics();
            canvas.drawText(s, cx, cy - (fm.ascent + fm.descent) / 2f, text);
        }

        @Override
        protected void onDraw(Canvas canvas) {
            boolean on = down || lit;
            int base = theme.fill, baseDown = theme.fillDown, sc = theme.stroke;
            if (key.color != 0) {
                base = mix(base, key.color, 0.28f);
                baseDown = mix(baseDown, key.color, 0.55f);
                sc = key.color;
            }
            boolean latch = key.type == Type.TOGGLE || key.type == Type.PANEL;
            int ring = selected ? ACCENT : (latch && on ? LATCH_ON : sc);
            float w = getWidth(), h = getHeight();

            // soft glow while pressed / latched / selected
            if (on || selected) {
                glow.setStrokeWidth(density * 4f);
                glow.setColor((ring & 0x00FFFFFF) | 0x55000000);
                canvas.drawPath(path, glow);
            }

            // vertical gradient fill: a lighter top edge gives the button some depth
            int c = on ? baseDown : base;
            int top = mix(c, 0xFFFFFFFF, 0.14f);
            if (shader == null || shTop != top || shBot != c || shH != getHeight()) {
                shader = new LinearGradient(0, 0, 0, Math.max(1, getHeight()), top, c, Shader.TileMode.CLAMP);
                shTop = top;
                shBot = c;
                shH = getHeight();
            }
            fill.setShader(shader);
            canvas.drawPath(path, fill);

            stroke.setStrokeWidth(Math.max(1f, density) * (selected ? 2.5f : 1.25f));
            stroke.setColor(ring);
            canvas.drawPath(path, stroke);

            String shown = key.label.isEmpty() ? key.name : key.label;
            text.setColor(theme.text);
            float availW = w * textFrac(key.shape);
            float tm = key.shape == Shape.DIAMOND ? 0.8f : 1f;
            if (!key.icon.isEmpty()) {
                iconPaint.setTextSize(Math.min(w, h) * 0.44f * tm);
                Paint.FontMetrics im = iconPaint.getFontMetrics();
                canvas.drawText(key.icon, w / 2f, h * 0.40f - (im.ascent + im.descent) / 2f, iconPaint);
                drawLabel(canvas, shown, Math.min(w, h) * 0.2f * tm, availW, w / 2f, h * 0.76f);
            } else {
                drawLabel(canvas, shown, Math.min(w, h) * 0.38f * tm, availW, w / 2f, h / 2f);
            }

            // type marker, top right (kept inside the outline of every shape)
            boolean dia = key.shape == Shape.DIAMOND;
            float mx = dia ? 0.64f : 0.78f, my = dia ? 0.34f : 0.24f;
            tag.setColor(latch && on ? LATCH_ON : sc);
            float tx = w * mx, ty = h * my;
            if (key.type == Type.TOGGLE) {
                canvas.drawCircle(tx, ty, 2.5f * density, tag);
            } else if (key.type != Type.CLICK) {
                tag.setTextSize(Math.min(w, h) * 0.2f);
                String m = key.type == Type.GROUP ? "#" : key.type == Type.MACRO ? "M" : "P";
                canvas.drawText(m, tx, ty + tag.getTextSize() * 0.35f, tag);
            }
            // panel membership badge, top left, only while editing
            if (editMode && selected) {
                // Large visual target with a generous invisible touch target in drag().
                float hx = w - 10f * density, hy = h - 10f * density;
                tag.setStyle(Paint.Style.FILL);
                tag.setColor(0xFF07131B);
                canvas.drawCircle(hx, hy, 10f * density, tag);
                tag.setColor(ACCENT);
                canvas.drawCircle(hx, hy, 6.5f * density, tag);
                tag.setColor(Color.WHITE);
                canvas.drawCircle(hx, hy, 2f * density, tag);
            }
            if (editMode && key.panel != 0) {
                tag.setColor(ACCENT);
                float r = Math.min(w, h) * 0.12f;
                float bx = w * (dia ? 0.36f : 0.22f), by = h * (dia ? 0.34f : 0.24f);
                canvas.drawCircle(bx, by, r, tag);
                tag.setColor(0xFF000000);
                tag.setTextSize(r * 1.4f);
                canvas.drawText(String.valueOf(key.panel), bx, by + r * 0.48f, tag);
            }
        }
    }

    /** Light grid shown behind the keys while editing with snap-to-grid on. */
    private static class GridView extends View {
        private final Paint p = new Paint();
        private final float step;

        GridView(Context c, float step) {
            super(c);
            this.step = step;
            p.setColor(0x26FFFFFF);
            p.setStrokeWidth(1f);
        }

        @Override
        protected void onDraw(Canvas c) {
            for (float x = step; x < getWidth(); x += step) c.drawLine(x, 0, x, getHeight(), p);
            for (float y = step; y < getHeight(); y += step) c.drawLine(0, y, getWidth(), y, p);
        }
    }

    // --------------------------------------------------------------- state

    private final Activity activity;
    private final SharedPreferences prefs;
    private final float density;
    private final ViewGroup content;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final List<Key> keys = new ArrayList<>();
    private final List<View> added = new ArrayList<>();
    private final List<KeyView> keyViews = new ArrayList<>();
    private final Map<String, String> profiles = new LinkedHashMap<>();
    private final ArrayDeque<String> undo = new ArrayDeque<>();
    private final boolean[] panelOpen = new boolean[4];
    private String active = DEFAULT_PROFILE;
    private boolean editing;
    private Key selected;
    private float gearX = -1f, gearY = -1f; // centre as a fraction; -1 = default (top right)
    private TextView status;
    private View toolEdit, toolDelete, toolDup, toolUndo;
    private String dragSnapshot;
    private boolean dragMoved, dimmed, resizing;
    private float resizeStartRawX, resizeStartRawY, resizeStartWidth, resizeStartHeight;
    private float dragOffsetX, dragOffsetY;

    // settings
    private boolean snap, haptic = true, fGroups = true, fMacro = true, fPanels = true, autohide;
    private int autohideSec = 5, themeIdx;

    private final Runnable hideRun = () -> {
        if (!autohide || editing) return;
        dimmed = true;
        for (KeyView kv : keyViews)
            if (!kv.down && !kv.lit) kv.animate().alpha(Math.min(kv.key.alpha, 0.12f)).setDuration(300).start();
    };

    /** On/off switch for the launcher's Interface page. */
    public static View createToggle(Context c) {
        SharedPreferences p = c.getSharedPreferences("hotkeys", Context.MODE_PRIVATE);
        Switch toggle = new Switch(c);
        toggle.setText(c.getString(R.string.setup_hotkeys_title));
        toggle.setShowText(false);
        toggle.setChecked(p.getBoolean("enabled", true));
        toggle.setOnCheckedChangeListener((b, on) -> p.edit().putBoolean("enabled", on).apply());
        return toggle;
    }

    public static void attach(Activity activity) {
        if (!activity.getSharedPreferences("hotkeys", Context.MODE_PRIVATE)
                .getBoolean("enabled", true)) return;
        instance = new HotkeyOverlay(activity);
    }

    /** Call from the activity's onActivityResult so "import from file" works. */
    public static void onActivityResult(int req, int res, Intent data) {
        if (instance != null) instance.handleResult(req, res, data);
    }

    private HotkeyOverlay(Activity a) {
        activity = a;
        density = a.getResources().getDisplayMetrics().density;
        prefs = a.getSharedPreferences("hotkeys", Context.MODE_PRIVATE);
        gearX = prefs.getFloat("gear_x", -1f);
        gearY = prefs.getFloat("gear_y", -1f);
        loadSettings();
        loadProfiles();
        String json = profiles.get(active);
        if (json == null || !load(json)) {
            reset();
            profiles.put(active, save());
            saveProfiles();
        }

        content = a.getWindow().getDecorView().findViewById(android.R.id.content);
        // Each finger goes to the view under it: a hotkey and the game at the same time.
        content.setMotionEventSplittingEnabled(true);
        content.addOnLayoutChangeListener((v, l, t, r, b, oldL, oldT, oldR, oldB) -> {
            if (r - l != oldR - oldL || b - t != oldB - oldT) content.post(this::rebuild);
        });
        if (content.getWidth() > 0) content.post(this::rebuild);
    }

    private void reset() {
        keys.clear();
        String[] names = {"E", "Q", "W", "R", "A", "S", "D", "F", "SPACE", "ESC"};
        for (int i = 0; i < names.length; i++)
            keys.add(new Key(names[i], 0.12f + i * 0.084f, 0.68f));
        selected = null;
    }

    // ------------------------------------------------------ settings / profiles

    private void loadSettings() {
        snap = prefs.getBoolean("snap", false);
        haptic = prefs.getBoolean("haptic", true);
        fGroups = prefs.getBoolean("f_groups", true);
        fMacro = prefs.getBoolean("f_macro", true);
        fPanels = prefs.getBoolean("f_panels", true);
        autohide = prefs.getBoolean("autohide", false);
        autohideSec = prefs.getInt("autohide_sec", 5);
        themeIdx = Math.max(0, Math.min(THEMES.length - 1, prefs.getInt("theme", 0)));
    }

    private void saveSettings() {
        prefs.edit().putBoolean("snap", snap).putBoolean("haptic", haptic)
                .putBoolean("f_groups", fGroups).putBoolean("f_macro", fMacro)
                .putBoolean("f_panels", fPanels).putBoolean("autohide", autohide)
                .putInt("autohide_sec", autohideSec).putInt("theme", themeIdx).apply();
    }

    private Theme theme() { return THEMES[themeIdx]; }

    private void loadProfiles() {
        profiles.clear();
        try {
            JSONObject o = new JSONObject(prefs.getString("profiles", ""));
            Iterator<String> it = o.keys();
            while (it.hasNext()) {
                String n = it.next();
                profiles.put(n, o.getString(n));
            }
        } catch (JSONException ignored) { }
        active = prefs.getString("active", DEFAULT_PROFILE);
        if (profiles.isEmpty()) { // first run, or a layout saved by an older version
            String legacy = prefs.getString("layout", "");
            if (!legacy.isEmpty()) profiles.put(DEFAULT_PROFILE, legacy);
            active = DEFAULT_PROFILE;
        }
        if (!profiles.isEmpty() && !profiles.containsKey(active))
            active = profiles.keySet().iterator().next();
    }

    private void saveProfiles() {
        try {
            JSONObject o = new JSONObject();
            for (Map.Entry<String, String> e : profiles.entrySet()) o.put(e.getKey(), e.getValue());
            prefs.edit().putString("profiles", o.toString()).putString("active", active).apply();
        } catch (JSONException ignored) { }
    }

    private String unique(String name) {
        String n = name;
        int i = 2;
        while (profiles.containsKey(n)) n = name + " " + i++;
        return n;
    }

    private void reloadActive() {
        String j = profiles.get(active);
        if (j == null || !load(j)) reset();
    }

    private void activate(String name) {
        if (!profiles.containsKey(name)) return;
        // Switching profiles while editing must not silently discard the current layout.
        if (editing && !name.equals(active)) {
            profiles.put(active, save());
            saveProfiles();
        }
        active = name;
        saveProfiles();
        reloadActive();
        undo.clear();
        selected = null;
        Arrays.fill(panelOpen, false);
        rebuild();
    }

    // ------------------------------------------------------------ small helpers

    private int dp(float v) {
        return Math.round(v * density);
    }

    private GradientDrawable box(int color, float radius, int stroke) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(color);
        g.setCornerRadius(radius);
        if (stroke != 0) g.setStroke(dp(1), stroke);
        return g;
    }

    private void add(View v, FrameLayout.LayoutParams lp) {
        content.addView(v, lp);
        added.add(v);
    }

    private int[] sizeOf(Key k) {
        int base = dp(48 * k.size);
        float f = k.shape == Shape.RECT ? 1.6f : k.shape == Shape.PILL ? 2f : 1f;
        int w = Math.max(dp(24), Math.round(base * f * k.widthScale));
        int h = Math.max(dp(24), Math.round(base * k.heightScale));
        return new int[]{w, h};
    }

    private void place(Key k, View v) {
        int[] wh = sizeOf(k);
        int cw = Math.max(1, content.getWidth());
        int ch = Math.max(1, content.getHeight());
        // Keep the entire hit target reachable, including after rotation or resizing.
        float halfW = Math.min(0.49f, wh[0] / (2f * cw));
        float halfH = Math.min(0.49f, wh[1] / (2f * ch));
        k.x = clamp(k.x, halfW, 1f - halfW);
        k.y = clamp(k.y, halfH, 1f - halfH);
        v.setX(k.x * cw - wh[0] / 2f);
        v.setY(k.y * ch - wh[1] / 2f);
    }

    /** Picks a free-ish default spot so newly added buttons do not stack at screen centre. */
    private Key createNewKey() {
        float[][] spots = {
                {0.50f, 0.50f}, {0.28f, 0.42f}, {0.72f, 0.42f},
                {0.28f, 0.62f}, {0.72f, 0.62f}, {0.50f, 0.30f},
                {0.50f, 0.76f}, {0.14f, 0.50f}, {0.86f, 0.50f}
        };
        float bestX = 0.5f, bestY = 0.5f, bestScore = -1f;
        for (float[] spot : spots) {
            float nearest = Float.MAX_VALUE;
            for (Key key : keys) {
                float dx = (spot[0] - key.x) * content.getWidth();
                float dy = (spot[1] - key.y) * content.getHeight();
                nearest = Math.min(nearest, (float) Math.hypot(dx, dy));
            }
            if (keys.isEmpty()) nearest = Float.MAX_VALUE;
            if (nearest > bestScore) {
                bestScore = nearest;
                bestX = spot[0];
                bestY = spot[1];
            }
        }
        return new Key("A", bestX, bestY);
    }

    private static float clamp(float f) { return Math.max(0.03f, Math.min(0.97f, f)); }

    private static float clamp(float f, float lo, float hi) { return Math.max(lo, Math.min(hi, f)); }

    private static int indexOf(String[] a, String s) {
        for (int i = 0; i < a.length; i++) if (a[i].equals(s)) return i;
        return -1;
    }

    private void pushUndo(String snap) {
        if (!undo.isEmpty() && undo.peek().equals(snap)) return;
        undo.push(snap);
        while (undo.size() > 40) undo.removeLast();
    }

    private void buzz(View v) {
        if (haptic)
            v.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY,
                    HapticFeedbackConstants.FLAG_IGNORE_GLOBAL_SETTING);
    }

    private ClipboardManager clipboard() {
        return (ClipboardManager) activity.getSystemService(Context.CLIPBOARD_SERVICE);
    }

    private void toast(String text) {
        Toast.makeText(activity, text, Toast.LENGTH_SHORT).show();
    }

    // ------------------------------------------------------------ rebuild

    private void rebuild() {
        if (content.getWidth() == 0 || content.getHeight() == 0) return;
        handler.removeCallbacks(hideRun);
        dimmed = false;
        for (KeyView kv : keyViews) kv.setDown(false); // never leave a key stuck down
        for (View v : added) content.removeView(v);
        added.clear();
        keyViews.clear();
        status = null;
        toolEdit = toolDelete = toolDup = toolUndo = null;

        if (editing) {
            View dim = new View(activity);
            dim.setBackgroundColor(0x66000000);
            dim.setClickable(true); // while editing, the game gets no touches
            dim.setOnClickListener(v -> { // tap on empty space = deselect
                if (selected != null) { selected = null; rebuild(); }
            });
            add(dim, new FrameLayout.LayoutParams(-1, -1));
            if (snap) add(new GridView(activity, dp(24)), new FrameLayout.LayoutParams(-1, -1));
        }

        Theme th = theme();
        for (Key k : keys) {
            KeyView v = new KeyView(activity, k, density, th);
            v.selected = editing && k == selected;
            v.editMode = editing;
            v.lit = k.type == Type.PANEL && panelOpen[k.target];
            v.setAlpha(k.alpha);
            int[] wh = sizeOf(k);
            add(v, new FrameLayout.LayoutParams(wh[0], wh[1], Gravity.TOP | Gravity.LEFT));
            place(k, v);
            v.setOnTouchListener((view, e) -> editing ? drag(k, v, e) : press(v, e));
            keyViews.add(v);
        }
        applyVisibility();

        if (editing) {
            addToolbar();
            addStatus();
            addSliders();
        }
        addGear(); // last = on top of everything
        if (!editing) wake();
    }

    /** Keys that belong to a closed panel are hidden (never while editing). */
    private void applyVisibility() {
        for (KeyView kv : keyViews) {
            boolean vis = editing || !fPanels || kv.key.panel == 0 || panelOpen[kv.key.panel];
            if (!vis && kv.down) kv.setDown(false);
            kv.setVisibility(vis ? View.VISIBLE : View.GONE);
        }
    }

    private void togglePanel(Key k) {
        int t = k.target;
        panelOpen[t] = !panelOpen[t];
        for (KeyView o : keyViews)
            if (o.key.type == Type.PANEL && o.key.target == t) {
                o.lit = panelOpen[t];
                o.invalidate();
            }
        applyVisibility();
    }

    // ------------------------------------------------------------ auto-hide

    private void wake() {
        handler.removeCallbacks(hideRun);
        if (dimmed) {
            dimmed = false;
            for (KeyView kv : keyViews)
                kv.animate().alpha(kv.down ? 1f : kv.key.alpha).setDuration(120).start();
        }
        if (autohide && !editing) handler.postDelayed(hideRun, autohideSec * 1000L);
    }

    // ------------------------------------------------------------ pressing

    private void tap(String combo) {
        sendDown(combo);
        handler.postDelayed(() -> sendUp(combo), 40);
    }

    private void runMacro(Key k) {
        long t = 0;
        for (String st : k.macro.trim().toUpperCase(Locale.ROOT).split("[,\\s]+")) {
            if (st.isEmpty()) continue;
            if (st.startsWith("WAIT")) {
                try { t += Integer.parseInt(st.substring(4)); } catch (NumberFormatException ignored) { }
                continue;
            }
            final String s = st;
            handler.postDelayed(() -> sendDown(s), t);
            handler.postDelayed(() -> sendUp(s), t + 40);
            t += 40 + k.delay;
        }
    }

    private boolean press(KeyView v, MotionEvent e) {
        Key k = v.key;
        int a = e.getActionMasked();
        if (a == MotionEvent.ACTION_DOWN) {
            // Outside the drawn shape (corner of the box): let the game have this finger.
            if (!v.hit(e.getX(), e.getY())) return false;
            wake();
            buzz(v);
            switch (k.type) {
                case TOGGLE:
                    v.setDown(!v.down);
                    break;
                case GROUP:
                    if (fGroups) {
                        v.consumed = false;
                        v.pending = () -> {
                            v.consumed = true; // long press = assign the group
                            buzz(v);
                            tap("CTRL+" + k.name);
                            v.lit = true;
                            v.invalidate();
                            v.postDelayed(() -> { v.lit = false; v.invalidate(); }, 250);
                        };
                        v.postDelayed(v.pending, 450);
                    } else {
                        v.setDown(true);
                    }
                    break;
                case MACRO:
                    if (fMacro) runMacro(k);
                    break;
                case PANEL:
                    if (fPanels) togglePanel(k);
                    break;
                default:
                    v.setDown(true);
            }
            return true;
        }
        if (a == MotionEvent.ACTION_UP || a == MotionEvent.ACTION_CANCEL) {
            if (k.type == Type.CLICK) {
                v.setDown(false);
            } else if (k.type == Type.GROUP) {
                if (fGroups) {
                    if (v.pending != null) v.removeCallbacks(v.pending);
                    if (!v.consumed && a == MotionEvent.ACTION_UP) tap(k.name); // short press = recall
                } else {
                    v.setDown(false);
                }
            }
        }
        return true;
    }

    private boolean isResizeHandle(KeyView v, float x, float y) {
        float hx = v.getWidth() - dp(10);
        float hy = v.getHeight() - dp(10);
        float radius = dp(25); // forgiving touch target around the small visible handle
        float dx = x - hx, dy = y - hy;
        return dx * dx + dy * dy <= radius * radius;
    }

    private boolean drag(Key k, KeyView v, MotionEvent e) {
        switch (e.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                boolean handleWasVisible = selected == k;
                selected = k;
                resizing = handleWasVisible && isResizeHandle(v, e.getX(), e.getY());
                if (resizing) {
                    resizeStartRawX = e.getRawX();
                    resizeStartRawY = e.getRawY();
                    resizeStartWidth = k.widthScale;
                    resizeStartHeight = k.heightScale;
                } else {
                    int[] location = new int[2];
                    v.getLocationOnScreen(location);
                    dragOffsetX = e.getRawX() - (location[0] + v.getWidth() / 2f);
                    dragOffsetY = e.getRawY() - (location[1] + v.getHeight() / 2f);
                }
                dragSnapshot = save();
                dragMoved = false;
                for (KeyView o : keyViews) {
                    o.selected = o.key == k;
                    o.invalidate();
                }
                refreshSelectionUi();
                return true;
            case MotionEvent.ACTION_MOVE: {
                if (!dragMoved) {
                    dragMoved = true;
                    if (dragSnapshot != null) pushUndo(dragSnapshot);
                    refreshSelectionUi();
                }
                if (resizing) {
                    float dx = e.getRawX() - resizeStartRawX;
                    float dy = e.getRawY() - resizeStartRawY;
                    float base = dp(48 * k.size);
                    float shapeWidth = base * (k.shape == Shape.RECT ? 1.6f : k.shape == Shape.PILL ? 2f : 1f);
                    k.widthScale = clamp(resizeStartWidth + dx / Math.max(dp(24), shapeWidth), 0.45f, 2.8f);
                    k.heightScale = clamp(resizeStartHeight + dy / Math.max(dp(24), base), 0.45f, 2.8f);
                    int[] wh = sizeOf(k);
                    ViewGroup.LayoutParams lp = v.getLayoutParams();
                    lp.width = wh[0]; lp.height = wh[1];
                    v.setLayoutParams(lp);
                    place(k, v);
                    v.invalidate();
                    return true;
                }
                int[] origin = new int[2];
                content.getLocationOnScreen(origin);
                float px = e.getRawX() - origin[0] - dragOffsetX;
                float py = e.getRawY() - origin[1] - dragOffsetY;
                if (snap) {
                    float g = dp(24);
                    px = Math.round(px / g) * g;
                    py = Math.round(py / g) * g;
                }
                k.x = clamp(px / content.getWidth());
                k.y = clamp(py / content.getHeight());
                place(k, v);
                return true;
            }
            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_CANCEL:
                resizing = false;
                content.post(this::rebuild); // refresh the slider labels
                return true;
            default:
                return true;
        }
    }

    // ------------------------------------------------------------ gear

    private void toggleEditing() {
        if (editing) reloadActive(); // close without saving
        editing = !editing;
        selected = null;
        undo.clear();
        rebuild();
    }

    private void placeGear(View g) {
        int s = dp(40), w = content.getWidth(), h = content.getHeight();
        float cx = gearX < 0 ? 1f - (dp(8) + s / 2f) / w : gearX;
        float cy = gearY < 0 ? (dp(8) + s / 2f) / h : gearY;
        g.setX(clamp(cx * w - s / 2f, 0, w - s));
        g.setY(clamp(cy * h - s / 2f, 0, h - s));
    }

    /** Tap = open / close the editor. Long press, then drag = move the gear. */
    private void addGear() {
        TextView g = new TextView(activity);
        g.setText("⚙");
        g.setTextSize(20);
        g.setTextColor(ACCENT);
        g.setGravity(Gravity.CENTER);
        g.setBackground(box(0xCC17222A, dp(20), ACCENT));
        g.setAlpha(editing ? 1f : 0.6f);
        add(g, new FrameLayout.LayoutParams(dp(40), dp(40), Gravity.TOP | Gravity.LEFT));
        placeGear(g);

        final float slop = ViewConfiguration.get(activity).getScaledTouchSlop();
        final float[] start = new float[2];
        final boolean[] dragging = {false};
        final Runnable longPress = () -> {
            dragging[0] = true;
            g.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS);
            g.setAlpha(1f);
            g.animate().scaleX(1.25f).scaleY(1.25f).setDuration(120).start();
        };
        g.setOnTouchListener((v, e) -> {
            switch (e.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    dragging[0] = false;
                    start[0] = e.getRawX();
                    start[1] = e.getRawY();
                    v.postDelayed(longPress, ViewConfiguration.getLongPressTimeout());
                    return true;
                case MotionEvent.ACTION_MOVE:
                    if (dragging[0]) {
                        int[] o = new int[2];
                        content.getLocationOnScreen(o);
                        gearX = clamp((e.getRawX() - o[0]) / content.getWidth(), 0f, 1f);
                        gearY = clamp((e.getRawY() - o[1]) / content.getHeight(), 0f, 1f);
                        placeGear(v);
                    } else if (Math.hypot(e.getRawX() - start[0], e.getRawY() - start[1]) > slop) {
                        v.removeCallbacks(longPress);
                    }
                    return true;
                case MotionEvent.ACTION_UP:
                    v.removeCallbacks(longPress);
                    v.animate().scaleX(1f).scaleY(1f).setDuration(120).start();
                    if (dragging[0]) {
                        prefs.edit().putFloat("gear_x", gearX).putFloat("gear_y", gearY).apply();
                        v.setAlpha(editing ? 1f : 0.6f);
                    } else {
                        toggleEditing();
                    }
                    return true;
                case MotionEvent.ACTION_CANCEL:
                    v.removeCallbacks(longPress);
                    v.animate().scaleX(1f).scaleY(1f).setDuration(120).start();
                    return true;
                default:
                    return true;
            }
        });
    }

    // ------------------------------------------------------------ toolbar

    private void addToolbar() {
        LinearLayout bar = new LinearLayout(activity);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        bar.setLayoutDirection(View.LAYOUT_DIRECTION_RTL);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        bar.setPadding(dp(6), dp(4), dp(6), dp(4));
        bar.setBackground(box(PANEL_BG, dp(26), LINE));

        // key actions
        tool(bar, "＋", activity.getString(R.string.hotkey_ui_add), ACCENT, 0, () -> ask(null));
        toolEdit = tool(bar, "✎", activity.getString(R.string.hotkey_ui_edit), TEAL, 0, () -> {
            if (selected != null) ask(selected);
            else toast(activity.getString(R.string.hotkey_ui_select));
        });
        toolDup = tool(bar, "⧉", activity.getString(R.string.hotkey_ui_duplicate), TEAL, 0, () -> {
            if (selected == null) { toast(activity.getString(R.string.hotkey_ui_select)); return; }
            pushUndo(save());
            Key c = selected.copy();
            c.x = clamp(c.x + 0.06f);
            c.y = clamp(c.y + 0.06f);
            keys.add(c);
            selected = c;
            rebuild();
        });
        toolDelete = tool(bar, "⌫", activity.getString(R.string.hotkey_ui_delete), RED, 0, () -> {
            if (selected == null) { toast(activity.getString(R.string.hotkey_ui_select)); return; }
            pushUndo(save());
            keys.remove(selected);
            selected = null;
            rebuild();
        });
        divider(bar);
        toolUndo = tool(bar, "↶", activity.getString(R.string.hotkey_ui_undo), TEAL, 0, () -> {
            if (undo.isEmpty()) { toast(activity.getString(R.string.hotkey_ui_undo_empty)); return; }
            load(undo.pop());
            selected = null;
            rebuild();
        });
        tool(bar, "☷", activity.getString(R.string.hotkey_ui_profiles), ACCENT, 0, this::profilesDialog);
        divider(bar);
        tool(bar, "⇧", activity.getString(R.string.hotkey_ui_export), TEAL, 0, this::exportDialog);
        tool(bar, "⇩", activity.getString(R.string.hotkey_ui_import), TEAL, 0, this::importDialog);
        tool(bar, "↺", activity.getString(R.string.hotkey_ui_defaults), TEAL, 0, () -> {
            pushUndo(save());
            reset();
            rebuild();
        });
        divider(bar);
        tool(bar, "☰", activity.getString(R.string.hotkey_ui_settings), ACCENT, 0, this::settingsDialog);
        divider(bar);
        tool(bar, "✕", activity.getString(R.string.hotkey_ui_cancel), RED, 0, this::toggleEditing);
        tool(bar, "✓", activity.getString(R.string.hotkey_ui_save), Color.WHITE, GREEN, () -> {
            profiles.put(active, save());
            saveProfiles();
            editing = false;
            selected = null;
            undo.clear();
            rebuild();
            toast(activity.getString(R.string.hotkey_ui_save) + ": " + profileDisplayName(active));
        });

        HorizontalScrollView scroll = new HorizontalScrollView(activity);
        scroll.setHorizontalScrollBarEnabled(false);
        scroll.addView(bar);
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(-2, -2, Gravity.TOP | Gravity.CENTER_HORIZONTAL);
        lp.setMargins(dp(56), dp(6), dp(56), 0); // leaves room for the gear at the corners
        add(scroll, lp);
    }

    private void divider(LinearLayout bar) {
        View d = new View(activity);
        d.setBackgroundColor(LINE);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(dp(1), dp(30));
        lp.setMargins(dp(6), 0, dp(6), 0);
        bar.addView(d, lp);
    }

    /** One toolbar button: icon above a small label. fill != 0 makes it a filled primary button. */
    private View tool(LinearLayout bar, String icon, String label, int color, int fill, Runnable action) {
        LinearLayout b = new LinearLayout(activity);
        b.setOrientation(LinearLayout.VERTICAL);
        b.setGravity(Gravity.CENTER);
        b.setMinimumWidth(dp(52));
        b.setPadding(dp(7), dp(4), dp(7), dp(4));

        TextView ic = new TextView(activity);
        ic.setText(icon);
        ic.setTextSize(18);
        ic.setTextColor(color);
        ic.setGravity(Gravity.CENTER);
        TextView lb = new TextView(activity);
        lb.setText(label);
        lb.setTextSize(10);
        lb.setSingleLine();
        lb.setTextColor(fill != 0 ? Color.WHITE : 0xFFC9D3D8);
        lb.setGravity(Gravity.CENTER);
        b.addView(ic);
        b.addView(lb);

        Drawable base = fill != 0 ? box(fill, dp(16), 0) : null;
        b.setBackground(new RippleDrawable(ColorStateList.valueOf(0x44FFFFFF), base, box(Color.WHITE, dp(16), 0)));
        b.setOnClickListener(x -> action.run());
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-2, -2);
        lp.setMargins(dp(1), 0, dp(1), 0);
        bar.addView(b, lp);
        return b;
    }

    private void addStatus() {
        status = new TextView(activity);
        status.setTextColor(Color.WHITE);
        status.setTextSize(12);
        status.setPadding(dp(14), dp(5), dp(14), dp(5));
        status.setBackground(box(0xAA000000, dp(14), 0));
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(-2, -2, Gravity.TOP | Gravity.CENTER_HORIZONTAL);
        lp.setMargins(0, dp(68), 0, 0);
        add(status, lp);
        refreshSelectionUi();
    }

    private String profileDisplayName(String name) {
        return DEFAULT_PROFILE.equals(name)
                ? activity.getString(R.string.hotkey_ui_default_profile) : name;
    }

    private void refreshSelectionUi() {
        if (status != null) {
            String who = selected != null
                    ? activity.getString(R.string.hotkey_ui_selected_hint,
                            selected.label.isEmpty() ? selected.name : selected.label)
                    : activity.getString(R.string.hotkey_ui_select_hint);
            status.setText(activity.getString(R.string.hotkey_ui_profile_label,
                    profileDisplayName(active)) + "  |  " + who);
        }
        float a = selected != null ? 1f : 0.4f;
        if (toolEdit != null) toolEdit.setAlpha(a);
        if (toolDelete != null) toolDelete.setAlpha(a);
        if (toolDup != null) toolDup.setAlpha(a);
        if (toolUndo != null) toolUndo.setAlpha(undo.isEmpty() ? 0.4f : 1f);
    }

    // ------------------------------------------------------------ sliders

    /** The selected key, or every key when none is selected. */
    private List<Key> targets() {
        return selected != null ? Collections.singletonList(selected) : keys;
    }

    private void addSliders() {
        List<Key> t = targets();
        float width = t.isEmpty() ? 1f : t.get(0).widthScale;
        float height = t.isEmpty() ? 1f : t.get(0).heightScale;
        float alpha = t.isEmpty() ? 0.78f : t.get(0).alpha;
        String who = selected == null ? activity.getString(R.string.hotkey_ui_all_buttons) : activity.getString(R.string.hotkey_ui_selected_button);

        // Compact floating adjustment dock: one slim horizontal strip instead of
        // three permanently stacked controls covering the lower part of the game.
        LinearLayout panel = new LinearLayout(activity);
        panel.setOrientation(LinearLayout.VERTICAL);
        panel.setBackground(box(0xF0182029, dp(16), 0x883B4A58));
        panel.setPadding(dp(8), dp(5), dp(8), dp(5));

        LinearLayout heading = new LinearLayout(activity);
        heading.setGravity(Gravity.CENTER_VERTICAL);
        TextView caption = new TextView(activity);
        caption.setText(selected == null
                ? activity.getString(R.string.hotkey_ui_all_buttons)
                : activity.getString(R.string.hotkey_ui_selected_button));
        caption.setTextColor(TXT);
        caption.setTextSize(10);
        caption.setTypeface(null, Typeface.BOLD);
        heading.addView(caption, new LinearLayout.LayoutParams(0, dp(20), 1f));
        TextView collapse = new TextView(activity);
        collapse.setText("⌄");
        collapse.setTextColor(0xFFE8F7F3);
        collapse.setTextSize(18);
        collapse.setGravity(Gravity.CENTER);
        collapse.setBackground(box(0x332FBF9F, dp(9), 0));
        heading.addView(collapse, new LinearLayout.LayoutParams(dp(32), dp(25)));
        panel.addView(heading);

        HorizontalScrollView scroll = new HorizontalScrollView(activity);
        scroll.setHorizontalScrollBarEnabled(false);
        LinearLayout controls = new LinearLayout(activity);
        controls.setOrientation(LinearLayout.HORIZONTAL);
        slider(controls, activity.getString(R.string.hotkey_ui_width), Math.round(width * 100) - 45, 235, 45, p -> {
            for (Key k : targets()) k.widthScale = (p + 45) / 100f;
        });
        slider(controls, activity.getString(R.string.hotkey_ui_height), Math.round(height * 100) - 45, 235, 45, p -> {
            for (Key k : targets()) k.heightScale = (p + 45) / 100f;
        });
        slider(controls, activity.getString(R.string.hotkey_ui_opacity), Math.round(alpha * 100) - 20, 80, 20, p -> {
            for (Key k : targets()) k.alpha = (p + 20) / 100f;
        });
        scroll.addView(controls, new HorizontalScrollView.LayoutParams(-2, -2));
        panel.addView(scroll);
        scroll.setVisibility(View.GONE);
        collapse.setText("⌃");
        heading.setOnClickListener(v -> {
            boolean expand = scroll.getVisibility() != View.VISIBLE;
            scroll.setVisibility(expand ? View.VISIBLE : View.GONE);
            collapse.setText(expand ? "⌄" : "⌃");
        });

        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL);
        lp.setMargins(dp(8), 0, dp(8), dp(8));
        add(panel, lp);
    }

    private interface IntSetter { void set(int value); }

    private interface BoolSetter { void set(boolean value); }

    private interface StringSetter { void set(String value); }

    /** Pushes size / opacity changes to the buttons on screen while a slider moves. */
    private void applyLive() {
        for (KeyView kv : keyViews) {
            int[] wh = sizeOf(kv.key);
            ViewGroup.LayoutParams lp = kv.getLayoutParams();
            lp.width = wh[0];
            lp.height = wh[1];
            kv.setLayoutParams(lp);
            place(kv.key, kv);
            kv.setAlpha(kv.key.alpha);
        }
    }

    private void slider(LinearLayout row, String label, int value, int max, int offset, IntSetter setter) {
        LinearLayout card = new LinearLayout(activity);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setPadding(dp(10), dp(7), dp(10), dp(5));
        card.setBackground(HotkeyOverlay.this.box(SURFACE, dp(14), OUTLINE));

        LinearLayout heading = new LinearLayout(activity);
        heading.setGravity(Gravity.CENTER_VERTICAL);
        TextView title = new TextView(activity);
        title.setText(label);
        title.setTextSize(11);
        title.setTypeface(null, Typeface.BOLD);
        title.setTextColor(TXT);
        heading.addView(title, new LinearLayout.LayoutParams(0, dp(28), 1f));

        TextView valueBadge = new TextView(activity);
        valueBadge.setText((value + offset) + "%");
        valueBadge.setTextSize(11);
        valueBadge.setTypeface(null, Typeface.BOLD);
        valueBadge.setTextColor(0xFFE8F7F3);
        valueBadge.setGravity(Gravity.CENTER);
        valueBadge.setMinWidth(dp(48));
        valueBadge.setPadding(dp(8), 0, dp(8), 0);
        valueBadge.setBackground(HotkeyOverlay.this.box(0x332FBF9F, dp(9), 0x665FBFAE));
        valueBadge.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        heading.addView(valueBadge, new LinearLayout.LayoutParams(-2, dp(26)));

        SeekBar bar = new SeekBar(activity);
        bar.setMinimumHeight(dp(50));
        bar.setPadding(dp(5), dp(8), dp(5), dp(8));
        bar.setMax(max);
        bar.setProgress(value);
        bar.setProgressTintList(ColorStateList.valueOf(PRIMARY));
        bar.setProgressBackgroundTintList(ColorStateList.valueOf(OUTLINE));
        bar.setThumbTintList(ColorStateList.valueOf(0xFFE8F7F3));
        bar.setSplitTrack(false);
        bar.setContentDescription(label + ": " + (value + offset) + "%");
        bar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            public void onProgressChanged(SeekBar s, int p, boolean user) {
                if (user) {
                    setter.set(p);
                    applyLive();
                    String current = (p + offset) + "%";
                    valueBadge.setText(current);
                    s.setContentDescription(label + ": " + current);
                }
            }
            public void onStartTrackingTouch(SeekBar s) {
                pushUndo(save());
                refreshSelectionUi();
            }
            public void onStopTrackingTouch(SeekBar s) {}
        });

        // Let a finger grab the track itself, not only the small thumb. This is
        // especially important on touch screens where the thumb is easy to miss.
        // Mapping the whole track also avoids the extra tap some device themes
        // otherwise require before a SeekBar starts moving.
        bar.setOnTouchListener((view, event) -> {
            int action = event.getActionMasked();
            if (action == MotionEvent.ACTION_DOWN) {
                pushUndo(save());
                refreshSelectionUi();
                bar.setPressed(true);
            } else if (action != MotionEvent.ACTION_MOVE
                    && action != MotionEvent.ACTION_UP
                    && action != MotionEvent.ACTION_CANCEL) {
                return false;
            }

            if (action == MotionEvent.ACTION_DOWN || action == MotionEvent.ACTION_MOVE
                    || action == MotionEvent.ACTION_UP) {
                float trackStart = bar.getPaddingLeft();
                float trackWidth = bar.getWidth() - bar.getPaddingLeft() - bar.getPaddingRight();
                float fraction = trackWidth > 0
                        ? (event.getX() - trackStart) / trackWidth : 0f;
                fraction = Math.max(0f, Math.min(1f, fraction));
                int progress = Math.round(fraction * bar.getMax());
                bar.setProgress(progress);
                setter.set(progress);
                applyLive();
                String current = (progress + offset) + "%";
                valueBadge.setText(current);
                bar.setContentDescription(label + ": " + current);
            }

            if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) {
                bar.setPressed(false);
            }
            return true;
        });
        card.addView(heading);
        card.addView(bar);
        LinearLayout.LayoutParams sliderLp = new LinearLayout.LayoutParams(dp(148), -2);
        sliderLp.setMargins(dp(3), dp(2), dp(3), dp(2));
        row.addView(card, sliderLp);
    }

    // ------------------------------------------------------------ dialog toolkit

    // ---- small custom controls (all drawn by us, so no system theme can turn text invisible)

    /** Preview of a shape (shape != null) or a colour dot / "default" ring. */
    private static class Swatch extends View {
        private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Path path = new Path();
        private final float d;
        Shape shape;
        int color;
        boolean ring;

        Swatch(Context c, float density) {
            super(c);
            d = density;
        }

        @Override
        protected void onDraw(Canvas cv) {
            float w = getWidth(), h = getHeight();
            if (shape != null) {
                float sw = Math.min(w, h) * 0.58f, sh = sw;
                if (shape == Shape.RECT) { sw = w * 0.74f; sh = sw * 0.625f; }
                else if (shape == Shape.PILL) { sw = w * 0.76f; sh = sw * 0.5f; }
                RectF r = new RectF((w - sw) / 2f, (h - sh) / 2f, (w + sw) / 2f, (h + sh) / 2f);
                shapePath(path, r, shape, d * 0.6f);
                p.setStyle(Paint.Style.FILL);
                p.setColor(0x33FFFFFF);
                cv.drawPath(path, p);
                p.setStyle(Paint.Style.STROKE);
                p.setStrokeWidth(d * 1.6f);
                p.setColor(TXT);
                cv.drawPath(path, p);
            } else {
                float rad = Math.min(w, h) * 0.30f;
                if (ring) {
                    p.setStyle(Paint.Style.STROKE);
                    p.setStrokeWidth(d * 2f);
                    p.setColor(color);
                    cv.drawCircle(w / 2f, h / 2f, rad, p);
                    cv.drawLine(w / 2f - rad * 0.7f, h / 2f + rad * 0.7f,
                            w / 2f + rad * 0.7f, h / 2f - rad * 0.7f, p);
                } else {
                    p.setStyle(Paint.Style.FILL);
                    p.setColor(color);
                    cv.drawCircle(w / 2f, h / 2f, rad, p);
                }
            }
        }
    }

    /** Mini preview of a theme: how a key looks on a game-like background. */
    private static class ThemeSwatch extends View {
        private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Theme th;
        private final float d;

        ThemeSwatch(Context c, float density, Theme th) {
            super(c);
            this.th = th;
            d = density;
            p.setTextAlign(Paint.Align.CENTER);
            p.setFakeBoldText(true);
        }

        @Override
        protected void onDraw(Canvas cv) {
            float w = getWidth(), h = getHeight();
            p.setStyle(Paint.Style.FILL);
            p.setColor(0xFF33443A);
            cv.drawRoundRect(new RectF(0, 0, w, h), 8 * d, 8 * d, p);
            float s = Math.min(w, h) * 0.72f;
            RectF r = new RectF((w - s) / 2f, (h - s) / 2f, (w + s) / 2f, (h + s) / 2f);
            p.setColor(th.fill);
            cv.drawRoundRect(r, 8 * d, 8 * d, p);
            p.setStyle(Paint.Style.STROKE);
            p.setStrokeWidth(d * 1.25f);
            p.setColor(th.stroke);
            cv.drawRoundRect(r, 8 * d, 8 * d, p);
            p.setStyle(Paint.Style.FILL);
            p.setColor(th.text);
            p.setTextSize(s * 0.5f);
            Paint.FontMetrics fm = p.getFontMetrics();
            cv.drawText("Q", w / 2f, h / 2f - (fm.ascent + fm.descent) / 2f, p);
        }
    }

    /** A real on/off switch: green track + knob on the right = ON, grey = OFF. */
    private static class ToggleView extends View {
        private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF r = new RectF();
        private final float d;
        private boolean on;
        private float prog;
        private ValueAnimator anim;
        BoolSetter listener;

        ToggleView(Context c, float density, boolean on) {
            super(c);
            d = density;
            this.on = on;
            prog = on ? 1f : 0f;
        }

        void toggle() {
            on = !on;
            if (anim != null) anim.cancel();
            anim = ValueAnimator.ofFloat(prog, on ? 1f : 0f);
            anim.setDuration(160);
            anim.addUpdateListener(a -> {
                prog = (Float) a.getAnimatedValue();
                invalidate();
            });
            anim.start();
            if (listener != null) listener.set(on);
        }

        @Override
        protected void onDraw(Canvas cv) {
            float w = getWidth(), h = getHeight();
            r.set(0, 0, w, h);
            p.setStyle(Paint.Style.FILL);
            p.setColor(mix(0xFF3A4452, PRIMARY, prog));
            cv.drawRoundRect(r, h / 2f, h / 2f, p);
            float kr = h / 2f - d * 3f;
            float cx = h / 2f + (w - h) * prog;
            p.setColor(mix(0xFF9AA5B1, 0xFFFFFFFF, prog));
            cv.drawCircle(cx, h / 2f, kr, p);
        }
    }

    private interface CellMaker { View make(int i); }

    /** Single choice shown as a row of tappable visual cells (shapes, colours, icons, themes). */
    private class PickRow {
        final HorizontalScrollView view;
        final List<View> cells = new ArrayList<>();
        final Runnable onChange;
        int index;

        PickRow(int n, int start, int cellW, int cellH, CellMaker mk, Runnable onChange) {
            this.onChange = onChange;
            index = Math.max(0, Math.min(n - 1, start));
            view = new HorizontalScrollView(activity);
            view.setHorizontalScrollBarEnabled(false);
            view.setOverScrollMode(View.OVER_SCROLL_NEVER);
            LinearLayout row = new LinearLayout(activity);
            row.setPadding(dp(1), dp(2), dp(1), dp(2));
            for (int i = 0; i < n; i++) {
                final int idx = i;
                FrameLayout cell = new FrameLayout(activity);
                cell.addView(mk.make(i), new FrameLayout.LayoutParams(-1, -1, Gravity.CENTER));
                cell.setOnClickListener(v -> {
                    index = idx;
                    paint();
                    if (this.onChange != null) this.onChange.run();
                });
                LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(dp(cellW), dp(cellH));
                lp.setMargins(dp(3), 0, dp(3), 0);
                row.addView(cell, lp);
                cells.add(cell);
            }
            view.addView(row);
            paint();
            view.post(() -> {
                View c = cells.get(index);
                view.scrollTo(Math.max(0, c.getLeft() - (view.getWidth() - c.getWidth()) / 2), 0);
            });
        }

        void paint() {
            for (int i = 0; i < cells.size(); i++) {
                boolean sel = i == index;
                cells.get(i).setBackground(box(sel ? SURFACE_HI : SURFACE, dp(12), sel ? PRIMARY : OUTLINE));
            }
        }
    }

    /** Segmented control: a few short options side by side, the chosen one highlighted. */
    private class Segmented {
        final LinearLayout view = new LinearLayout(activity);
        final List<TextView> cells = new ArrayList<>();
        final Runnable onChange;
        int index;
        boolean enabled = true;

        Segmented(String[] labels, int start, Runnable onChange) {
            this.onChange = onChange;
            index = Math.max(0, Math.min(labels.length - 1, start));
            view.setBackground(box(SURFACE, dp(14), OUTLINE));
            view.setPadding(dp(3), dp(3), dp(3), dp(3));
            for (int i = 0; i < labels.length; i++) {
                final int idx = i;
                TextView c = new TextView(activity);
                c.setText(labels[i]);
                c.setTextSize(13);
                c.setSingleLine();
                c.setGravity(Gravity.CENTER);
                c.setPadding(dp(4), dp(10), dp(4), dp(10));
                c.setOnClickListener(v -> {
                    if (!enabled) return;
                    index = idx;
                    paint();
                    if (this.onChange != null) this.onChange.run();
                });
                view.addView(c, new LinearLayout.LayoutParams(0, -2, 1));
                cells.add(c);
            }
            paint();
        }

        void paint() {
            for (int i = 0; i < cells.size(); i++) {
                TextView c = cells.get(i);
                boolean sel = i == index;
                c.setTextColor(sel ? 0xFF04211B : DIM);
                c.setTypeface(null, sel ? Typeface.BOLD : Typeface.NORMAL);
                c.setBackground(sel ? box(PRIMARY, dp(11), 0) : null);
            }
        }
    }

    /** A "field with an arrow". Tapping opens our own dark picker (list, or a grid for long lists). */
    private class Dropdown {
        final LinearLayout view = new LinearLayout(activity);
        final TextView value;
        final String title;
        final String[] items;
        final Runnable onChange;
        int index, cols = 1;

        Dropdown(String label, String[] items, int start, Runnable onChange) {
            this.title = label;
            this.items = items;
            this.onChange = onChange;
            index = Math.max(0, Math.min(items.length - 1, start));
            view.setOrientation(LinearLayout.VERTICAL);

            LinearLayout row = new LinearLayout(activity);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setMinimumHeight(dp(48));
            row.setPadding(dp(14), 0, dp(12), 0);
            row.setBackground(box(SURFACE, dp(12), OUTLINE));

            value = new TextView(activity);
            value.setText(items[index]);
            value.setTextColor(TXT);
            value.setTextSize(16);
            value.setSingleLine();
            value.setEllipsize(TextUtils.TruncateAt.END);
            TextView arrow = new TextView(activity);
            arrow.setText("▾");
            arrow.setTextSize(18);
            arrow.setTextColor(DIM);
            row.addView(value, new LinearLayout.LayoutParams(0, -2, 1));
            row.addView(arrow);

            view.addView(caption(label));
            view.addView(row);
            row.setOnClickListener(v -> open());
        }

        Dropdown grid(int c) {
            cols = c;
            return this;
        }

        private void choose(int pos, Dialog d) {
            index = pos;
            value.setText(items[pos]);
            d.dismiss();
            if (onChange != null) onChange.run();
        }

        private TextView cell(int i, boolean grid) {
            boolean sel = i == index;
            TextView t = new TextView(activity);
            t.setText(items[i]);
            t.setTextSize(grid ? 14 : 15);
            t.setSingleLine();
            t.setTextColor(sel ? PRIMARY : TXT);
            t.setTypeface(null, sel ? Typeface.BOLD : Typeface.NORMAL);
            t.setGravity(grid ? Gravity.CENTER : (Gravity.CENTER_VERTICAL | Gravity.START));
            t.setPadding(dp(grid ? 4 : 16), 0, dp(grid ? 4 : 16), 0);
            t.setBackground(box(sel ? SURFACE_HI : SURFACE, dp(12), sel ? PRIMARY : OUTLINE));
            return t;
        }

        private void open() {
            final Dialog d = baseDialog();
            LinearLayout card = newCard();
            card.addView(headerView(title, null));

            LinearLayout list = new LinearLayout(activity);
            list.setOrientation(LinearLayout.VERTICAL);
            final View[] selView = new View[1];
            if (cols <= 1) {
                for (int i = 0; i < items.length; i++) {
                    final int pos = i;
                    TextView t = cell(i, false);
                    t.setOnClickListener(v -> choose(pos, d));
                    list.addView(t, new LinearLayout.LayoutParams(-1, dp(46)));
                    ((LinearLayout.LayoutParams) t.getLayoutParams()).topMargin = dp(6);
                    if (i == index) selView[0] = t;
                }
            } else {
                LinearLayout r = null;
                for (int i = 0; i < items.length; i++) {
                    final int pos = i;
                    if (i % cols == 0) {
                        r = new LinearLayout(activity);
                        list.addView(r, topGap(6));
                    }
                    TextView t = cell(i, true);
                    t.setOnClickListener(v -> choose(pos, d));
                    LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, dp(42), 1);
                    lp.setMargins(dp(3), 0, dp(3), 0);
                    r.addView(t, lp);
                    if (i == index) selView[0] = r;
                }
                int rem = items.length % cols;
                if (rem != 0 && r != null)
                    for (int j = rem; j < cols; j++)
                        r.addView(new View(activity), new LinearLayout.LayoutParams(0, dp(42), 1));
            }
            final ScrollView sv = scrollWrap(list);
            LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(-1, 0, 1);
            slp.topMargin = dp(8);
            card.addView(sv, slp);
            TextView close = textBtn(activity.getString(R.string.hotkey_ui_close));
            close.setOnClickListener(v -> d.dismiss());
            card.addView(buttonRow(close), topGap(6));
            showCard(d, card, cols > 1 ? 560 : 420, screenH(0.9f));
            sv.post(() -> {
                if (selView[0] != null) sv.scrollTo(0, Math.max(0, selView[0].getTop() - dp(40)));
            });
        }
    }

    private int screenH(float frac) {
        return Math.round(activity.getResources().getDisplayMetrics().heightPixels * frac);
    }

    private View shapeCell(Shape s) {
        Swatch sw = new Swatch(activity, density);
        sw.shape = s;
        return sw;
    }

    private View colorCell(int i) {
        Swatch sw = new Swatch(activity, density);
        sw.color = i == 0 ? DIM : COLOR_VALUES[i];
        sw.ring = i == 0;
        return sw;
    }

    private View iconCell(int i) {
        TextView t = new TextView(activity);
        t.setText(i == 0 ? "—" : ICON_SYMBOLS[i]);
        t.setTextSize(20);
        t.setTextColor(i == 0 ? DIM : TXT);
        t.setGravity(Gravity.CENTER);
        return t;
    }

    private View themeCell(int i) {
        LinearLayout l = new LinearLayout(activity);
        l.setOrientation(LinearLayout.VERTICAL);
        l.setGravity(Gravity.CENTER);
        l.setPadding(dp(6), dp(6), dp(6), dp(4));
        l.addView(new ThemeSwatch(activity, density, THEMES[i]), new LinearLayout.LayoutParams(-1, 0, 1));
        TextView t = new TextView(activity);
        t.setText(activity.getResources().getStringArray(R.array.hotkey_theme_names)[i]);
        t.setTextSize(11);
        t.setSingleLine();
        t.setTextColor(TXT);
        t.setGravity(Gravity.CENTER);
        t.setPadding(0, dp(4), 0, 0);
        l.addView(t, new LinearLayout.LayoutParams(-1, -2));
        return l;
    }

    // ---- layout helpers

    private View headerView(String title, String sub) {
        LinearLayout h = new LinearLayout(activity);
        h.setOrientation(LinearLayout.VERTICAL);
        h.setPadding(0, 0, 0, dp(6));
        h.addView(titleView(title));
        if (sub != null) {
            TextView s = new TextView(activity);
            s.setText(sub);
            s.setTextSize(12);
            s.setTextColor(DIM);
            s.setPadding(0, dp(2), 0, 0);
            h.addView(s);
        }
        return h;
    }

    private TextView sectionTitle(String s) {
        TextView t = new TextView(activity);
        t.setText(s);
        t.setTextSize(12);
        t.setTextColor(PRIMARY);
        t.setTypeface(null, Typeface.BOLD);
        t.setPadding(dp(6), dp(16), dp(6), dp(6));
        return t;
    }

    private LinearLayout sectionCard() {
        LinearLayout l = new LinearLayout(activity);
        l.setOrientation(LinearLayout.VERTICAL);
        l.setBackground(box(SURFACE, dp(18), OUTLINE));
        l.setClipToOutline(true);
        return l;
    }

    private void addHairline(LinearLayout parent) {
        View v = new View(activity);
        v.setBackgroundColor(OUTLINE);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, 1);
        lp.setMargins(dp(16), 0, dp(16), 0);
        parent.addView(v, lp);
    }

    private LinearLayout block(String cap, View v) {
        LinearLayout b = new LinearLayout(activity);
        b.setOrientation(LinearLayout.VERTICAL);
        b.addView(caption(cap));
        b.addView(v, new LinearLayout.LayoutParams(-1, -2));
        return b;
    }

    /** Title + short description on one side, a real switch + a clear "on / off" word on the other. */
    private View optionRow(String title, String desc, boolean value, BoolSetter setter) {
        LinearLayout row = new LinearLayout(activity);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(dp(16), dp(12), dp(16), dp(12));
        row.setBackground(new RippleDrawable(ColorStateList.valueOf(0x22FFFFFF), null, new ColorDrawable(Color.WHITE)));

        LinearLayout texts = new LinearLayout(activity);
        texts.setOrientation(LinearLayout.VERTICAL);
        TextView t = new TextView(activity);
        t.setText(title);
        t.setTextColor(TXT);
        t.setTextSize(15);
        texts.addView(t);
        TextView dsc = new TextView(activity);
        dsc.setText(desc);
        dsc.setTextColor(DIM);
        dsc.setTextSize(12);
        dsc.setPadding(0, dp(2), 0, 0);
        texts.addView(dsc);
        row.addView(texts, new LinearLayout.LayoutParams(0, -2, 1));

        final TextView state = new TextView(activity);
        state.setTextSize(11);
        state.setTypeface(null, Typeface.BOLD);
        state.setText(activity.getString(value ? R.string.hotkey_ui_enabled : R.string.hotkey_ui_disabled));
        state.setTextColor(value ? PRIMARY : DIM);
        state.setPadding(dp(10), 0, dp(10), 0);
        row.addView(state);

        final ToggleView tg = new ToggleView(activity, density, value);
        tg.listener = on -> {
            state.setText(activity.getString(on ? R.string.hotkey_ui_enabled : R.string.hotkey_ui_disabled));
            state.setTextColor(on ? PRIMARY : DIM);
            setter.set(on);
        };
        row.addView(tg, new LinearLayout.LayoutParams(dp(48), dp(28)));
        row.setOnClickListener(v -> tg.toggle());
        return row;
    }

    private Dialog baseDialog() {
        Dialog d = new Dialog(activity);
        d.requestWindowFeature(Window.FEATURE_NO_TITLE);
        return d;
    }

    private LinearLayout newCard() {
        LinearLayout card = new LinearLayout(activity);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setLayoutDirection(View.LAYOUT_DIRECTION_RTL);
        card.setBackground(box(CARD, dp(28), OUTLINE));
        card.setPadding(dp(22), dp(18), dp(22), dp(12));
        return card;
    }

    private ScrollView scrollWrap(View v) {
        ScrollView sv = new ScrollView(activity);
        sv.addView(v);
        return sv;
    }

    private void showCard(Dialog d, View contentView, int widthDp, int heightPx) {
        d.setContentView(contentView);
        Window w = d.getWindow();
        if (w != null) {
            w.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
            int width = Math.min(dp(widthDp), Math.round(activity.getResources().getDisplayMetrics().widthPixels * 0.92f));
            w.setLayout(width, heightPx <= 0 ? ViewGroup.LayoutParams.WRAP_CONTENT : heightPx);
            w.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
        }
        d.show();
    }

    private TextView titleView(String s) {
        TextView t = new TextView(activity);
        t.setText(s);
        t.setTextColor(TXT);
        t.setTextSize(20);
        t.setTypeface(null, Typeface.BOLD);
        return t;
    }

    private TextView caption(String s) {
        TextView t = new TextView(activity);
        t.setText(s);
        t.setTextSize(12);
        t.setTextColor(DIM);
        t.setPadding(dp(4), 0, dp(4), dp(4));
        return t;
    }

    private TextView primaryBtn(String s) {
        TextView t = new TextView(activity);
        t.setText(s);
        t.setTextSize(15);
        t.setTextColor(Color.WHITE);
        t.setGravity(Gravity.CENTER);
        t.setTextColor(0xFF04211B);
        t.setTypeface(null, Typeface.BOLD);
        t.setBackground(new RippleDrawable(ColorStateList.valueOf(0x44FFFFFF), box(PRIMARY, dp(20), 0), box(Color.WHITE, dp(20), 0)));
        t.setPadding(dp(30), dp(11), dp(30), dp(11));
        return t;
    }

    private TextView textBtn(String s) {
        TextView t = new TextView(activity);
        t.setText(s);
        t.setTextSize(15);
        t.setTextColor(TEAL);
        t.setGravity(Gravity.CENTER);
        t.setPadding(dp(20), dp(10), dp(20), dp(10));
        return t;
    }

    private TextView smallChip(String s, int color) {
        TextView t = new TextView(activity);
        t.setText(s);
        t.setTextSize(12);
        t.setTextColor(color);
        t.setGravity(Gravity.CENTER);
        t.setBackground(box(SURFACE, dp(10), OUTLINE));
        t.setPadding(dp(10), dp(6), dp(10), dp(6));
        return t;
    }

    private TextView rowButton(String s) {
        TextView t = new TextView(activity);
        t.setText(s);
        t.setTextSize(16);
        t.setTextColor(Color.WHITE);
        t.setBackground(box(SURFACE, dp(12), OUTLINE));
        t.setPadding(dp(16), dp(14), dp(16), dp(14));
        return t;
    }

    private EditText editField(String text, String hint) {
        EditText e = new EditText(activity);
        e.setText(text);
        e.setHint(hint);
        e.setSingleLine();
        e.setTextColor(Color.WHITE);
        e.setHintTextColor(0xFF6B757C);
        e.setTextSize(16);
        e.setInputType(InputType.TYPE_CLASS_TEXT);
        e.setImeOptions(EditorInfo.IME_FLAG_NO_EXTRACT_UI);
        e.setBackground(box(SURFACE, dp(12), OUTLINE));
        e.setPadding(dp(14), dp(10), dp(14), dp(10));
        return e;
    }

    private void watch(EditText e, Runnable r) {
        e.addTextChangedListener(new TextWatcher() {
            public void beforeTextChanged(CharSequence s, int a, int b, int c) {}
            public void onTextChanged(CharSequence s, int a, int b, int c) {}
            public void afterTextChanged(Editable s) { r.run(); }
        });
    }

    private LinearLayout buttonRow(View... btns) {
        LinearLayout r = new LinearLayout(activity);
        r.setGravity(Gravity.CENTER_VERTICAL | Gravity.START);
        for (View b : btns) r.addView(b);
        return r;
    }

    private LinearLayout.LayoutParams topGap(int dpv) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
        lp.topMargin = dp(dpv);
        return lp;
    }

    private LinearLayout twoColumns(View a, View b) {
        LinearLayout r = new LinearLayout(activity);
        LinearLayout.LayoutParams la = new LinearLayout.LayoutParams(0, -2, 1);
        la.setMargins(0, 0, dp(6), 0);
        LinearLayout.LayoutParams lb = new LinearLayout.LayoutParams(0, -2, 1);
        lb.setMargins(dp(6), 0, 0, 0);
        r.addView(a, la);
        r.addView(b, lb);
        return r;
    }

    private void inputDialog(String title, String initial, StringSetter ok) {
        Dialog d = baseDialog();
        LinearLayout card = newCard();
        card.addView(titleView(title));
        EditText ed = editField(initial, "");
        card.addView(ed, topGap(12));
        TextView okB = primaryBtn(activity.getString(R.string.hotkey_ui_dialog_ok));
        TextView cancel = textBtn(activity.getString(R.string.hotkey_ui_cancel));
        okB.setOnClickListener(v -> {
            String s = ed.getText().toString().trim();
            if (s.isEmpty()) return;
            d.dismiss();
            ok.set(s);
        });
        cancel.setOnClickListener(v -> d.dismiss());
        card.addView(buttonRow(okB, cancel), topGap(14));
        showCard(d, scrollWrap(card), 420, 0);
        if (d.getWindow() != null)
            d.getWindow().setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_VISIBLE
                    | WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
    }

    private void confirmDialog(String msg, Runnable ok) {
        Dialog d = baseDialog();
        LinearLayout card = newCard();
        TextView t = new TextView(activity);
        t.setText(msg);
        t.setTextColor(Color.WHITE);
        t.setTextSize(16);
        card.addView(t);
        TextView okB = primaryBtn(activity.getString(R.string.hotkey_ui_dialog_yes));
        TextView cancel = textBtn(activity.getString(R.string.hotkey_ui_cancel));
        okB.setOnClickListener(v -> { d.dismiss(); ok.run(); });
        cancel.setOnClickListener(v -> d.dismiss());
        card.addView(buttonRow(okB, cancel), topGap(16));
        showCard(d, scrollWrap(card), 420, 0);
    }

    private void choiceDialog(String title, String[] labels, Runnable[] actions) {
        Dialog d = baseDialog();
        LinearLayout card = newCard();
        card.addView(titleView(title));
        for (int i = 0; i < labels.length; i++) {
            final int idx = i;
            TextView b = rowButton(labels[i]);
            b.setOnClickListener(v -> { d.dismiss(); actions[idx].run(); });
            card.addView(b, topGap(10));
        }
        TextView cancel = textBtn(activity.getString(R.string.hotkey_ui_cancel));
        cancel.setOnClickListener(v -> d.dismiss());
        card.addView(buttonRow(cancel), topGap(10));
        showCard(d, scrollWrap(card), 420, 0);
    }

    // ------------------------------------------------------------ profiles dialog

    private void profilesDialog() {
        Dialog d = baseDialog();
        LinearLayout card = newCard();
        card.addView(titleView(activity.getString(R.string.hotkey_ui_profiles_title)));
        card.addView(caption(activity.getString(R.string.hotkey_ui_profiles_hint)), topGap(4));

        for (String name : new ArrayList<>(profiles.keySet())) {
            boolean isActive = name.equals(active);
            LinearLayout row = new LinearLayout(activity);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPadding(dp(14), dp(8), dp(10), dp(8));
            row.setBackground(box(isActive ? 0xFF23424A : SURFACE, dp(12), isActive ? TEAL : OUTLINE));

            TextView t = new TextView(activity);
            String displayName = DEFAULT_PROFILE.equals(name)
                    ? activity.getString(R.string.hotkey_ui_default_profile) : name;
            t.setText((isActive ? "✓  " : "") + displayName);
            t.setTextColor(Color.WHITE);
            t.setTextSize(16);
            t.setSingleLine();
            t.setEllipsize(TextUtils.TruncateAt.END);
            t.setPadding(0, dp(6), 0, dp(6));
            t.setOnClickListener(v -> { d.dismiss(); activate(name); });
            row.addView(t, new LinearLayout.LayoutParams(0, -2, 1));

            TextView ren = smallChip(activity.getString(R.string.hotkey_ui_rename), TEAL);
            ren.setOnClickListener(v -> {
                d.dismiss();
                inputDialog(activity.getString(R.string.hotkey_ui_profile_name), name, s -> {
                    if (s.equals(name)) return;
                    String nn = unique(s);
                    Map<String, String> copy = new LinkedHashMap<>();
                    for (Map.Entry<String, String> e : profiles.entrySet())
                        copy.put(e.getKey().equals(name) ? nn : e.getKey(), e.getValue());
                    profiles.clear();
                    profiles.putAll(copy);
                    if (active.equals(name)) active = nn;
                    saveProfiles();
                    refreshSelectionUi();
                    profilesDialog();
                });
            });
            TextView dup = smallChip(activity.getString(R.string.hotkey_ui_copy), TEAL);
            dup.setOnClickListener(v -> {
                if (isActive) {
                    profiles.put(active, save());
                    saveProfiles();
                }
                String src = isActive ? save() : profiles.get(name);
                profiles.put(unique(name + activity.getString(R.string.hotkey_ui_copy_suffix)), src);
                saveProfiles();
                d.dismiss();
                profilesDialog();
            });
            TextView del = smallChip(activity.getString(R.string.hotkey_ui_delete), RED);
            del.setOnClickListener(v -> {
                if (profiles.size() <= 1) { toast(activity.getString(R.string.hotkey_ui_need_one_profile)); return; }
                d.dismiss();
                confirmDialog(activity.getString(R.string.hotkey_ui_confirm_delete_profile, profileDisplayName(name)), () -> {
                    profiles.remove(name);
                    if (name.equals(active)) {
                        active = profiles.keySet().iterator().next();
                        saveProfiles();
                        activate(active);
                    } else {
                        saveProfiles();
                        profilesDialog();
                    }
                });
            });
            LinearLayout.LayoutParams cl = new LinearLayout.LayoutParams(-2, -2);
            cl.setMargins(dp(4), 0, 0, 0);
            row.addView(ren, cl);
            row.addView(dup, cl);
            row.addView(del, cl);
            card.addView(row, topGap(8));
        }

        TextView add = primaryBtn(activity.getString(R.string.hotkey_ui_new_profile));
        add.setOnClickListener(v -> {
            d.dismiss();
            inputDialog(activity.getString(R.string.hotkey_ui_new_profile_title), "", s -> {
                // Commit the active profile before cloning its current layout.
                profiles.put(active, save());
                String nn = unique(s);
                profiles.put(nn, save());
                active = nn;
                saveProfiles();
                undo.clear();
                refreshSelectionUi();
                toast(activity.getString(R.string.hotkey_ui_created_profile, nn));
            });
        });
        TextView close = textBtn(activity.getString(R.string.hotkey_ui_close));
        close.setOnClickListener(v -> d.dismiss());
        card.addView(add, topGap(14));
        card.addView(buttonRow(close), topGap(6));
        showCard(d, scrollWrap(card), 520, 0);
    }

    // ------------------------------------------------------------ settings dialog

    private void settingsDialog() {
        final Dialog d = baseDialog();
        LinearLayout card = newCard();
        card.addView(headerView(activity.getString(R.string.hotkey_ui_options), activity.getString(R.string.hotkey_ui_changes_apply)));

        LinearLayout body = new LinearLayout(activity);
        body.setOrientation(LinearLayout.VERTICAL);

        // --- editing
        body.addView(sectionTitle(activity.getString(R.string.hotkey_ui_editing)));
        LinearLayout s1 = sectionCard();
        s1.addView(optionRow(activity.getString(R.string.hotkey_ui_snap_title),
                activity.getString(R.string.hotkey_ui_snap_desc), snap, on -> snap = on));
        addHairline(s1);
        s1.addView(optionRow(activity.getString(R.string.hotkey_ui_haptic_title),
                activity.getString(R.string.hotkey_ui_haptic_desc), haptic, on -> haptic = on));
        body.addView(s1);

        // --- advanced features
        body.addView(sectionTitle(activity.getString(R.string.hotkey_ui_advanced)));
        LinearLayout s2 = sectionCard();
        s2.addView(optionRow(activity.getString(R.string.hotkey_ui_groups_title),
                activity.getString(R.string.hotkey_ui_groups_desc), fGroups, on -> fGroups = on));
        addHairline(s2);
        s2.addView(optionRow(activity.getString(R.string.hotkey_ui_macro_title),
                activity.getString(R.string.hotkey_ui_macro_desc), fMacro, on -> fMacro = on));
        addHairline(s2);
        s2.addView(optionRow(activity.getString(R.string.hotkey_ui_panels_title),
                activity.getString(R.string.hotkey_ui_panels_desc), fPanels, on -> fPanels = on));
        body.addView(s2);

        // --- auto hide
        final int[] secs = {3, 5, 10};
        int si = 1;
        for (int i = 0; i < secs.length; i++) if (secs[i] == autohideSec) si = i;
        final Segmented secSeg = new Segmented(new String[]{"3 s", "5 s", "10 s"}, si, null);
        secSeg.enabled = autohide;
        final LinearLayout secRow = new LinearLayout(activity);
        secRow.setGravity(Gravity.CENTER_VERTICAL);
        secRow.setPadding(dp(16), dp(10), dp(16), dp(12));
        secRow.setAlpha(autohide ? 1f : 0.45f);
        TextView secLbl = new TextView(activity);
        secLbl.setText(activity.getString(R.string.hotkey_ui_hide_delay));
        secLbl.setTextColor(TXT);
        secLbl.setTextSize(14);
        secRow.addView(secLbl, new LinearLayout.LayoutParams(0, -2, 1));
        secRow.addView(secSeg.view, new LinearLayout.LayoutParams(dp(210), -2));

        body.addView(sectionTitle(activity.getString(R.string.hotkey_ui_auto_hide)));
        LinearLayout s3 = sectionCard();
        s3.addView(optionRow(activity.getString(R.string.hotkey_ui_auto_hide_title),
                activity.getString(R.string.hotkey_ui_auto_hide_desc), autohide, on -> {
                    autohide = on;
                    secSeg.enabled = on;
                    secRow.setAlpha(on ? 1f : 0.45f);
                }));
        addHairline(s3);
        s3.addView(secRow);
        body.addView(s3);

        // --- theme
        body.addView(sectionTitle(activity.getString(R.string.hotkey_ui_appearance)));
        final PickRow themeRow = new PickRow(THEMES.length, themeIdx, 92, 84, this::themeCell, null);
        body.addView(themeRow.view);

        d.setOnDismissListener(x -> {
            autohideSec = secs[secSeg.index];
            themeIdx = themeRow.index;
            saveSettings();
            rebuild();
        });

        TextView close = primaryBtn(activity.getString(R.string.hotkey_ui_done));
        close.setOnClickListener(v -> d.dismiss());

        card.addView(scrollWrap(body), new LinearLayout.LayoutParams(-1, 0, 1));
        card.addView(buttonRow(close), topGap(12));
        showCard(d, card, 600, screenH(0.92f));
    }

    // ------------------------------------------------------------ key dialog

    private static String compose(boolean[] mods, String main) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < MODIFIERS.length; i++)
            if (mods[i] && !MODIFIERS[i].equals(main)) sb.append(MODIFIERS[i]).append('+');
        return sb.append(main).toString();
    }

    private TextView chip(String text, boolean on) {
        TextView c = new TextView(activity);
        c.setText(text);
        c.setTextSize(13);
        c.setGravity(Gravity.CENTER);
        c.setSingleLine();
        styleChip(c, on);
        return c;
    }

    private void styleChip(TextView c, boolean on) {
        c.setTextColor(on ? Color.WHITE : DIM);
        c.setTypeface(null, on ? Typeface.BOLD : Typeface.NORMAL);
        c.setBackground(box(on ? 0xFF1F5E55 : SURFACE, dp(12), on ? PRIMARY : OUTLINE));
    }

    /** Add / edit dialog: live preview on one side, the settings grouped on the other. */
    private void ask(Key existing) {
        final Key w = existing != null ? existing.copy() : createNewKey();

        final List<Type> avail = new ArrayList<>();
        avail.add(Type.CLICK);
        avail.add(Type.TOGGLE);
        if (fGroups || w.type == Type.GROUP) avail.add(Type.GROUP);
        if (fMacro || w.type == Type.MACRO) avail.add(Type.MACRO);
        if (fPanels || w.type == Type.PANEL) avail.add(Type.PANEL);
        String[] typeLabels = activity.getResources().getStringArray(R.array.hotkey_type_short);
        String[] typeNames = new String[avail.size()];
        for (int i = 0; i < typeNames.length; i++) typeNames[i] = typeLabels[avail.get(i).ordinal()];

        // split an existing name such as CTRL+SHIFT+Q into modifiers + main key
        final boolean[] mods = new boolean[MODIFIERS.length];
        String mainName = "A";
        if (existing != null && w.isKeyType()) {
            String[] parts = w.name.split("\\+");
            List<String> others = new ArrayList<>();
            for (String p : parts) {
                int mi = indexOf(MODIFIERS, p);
                if (mi >= 0) mods[mi] = true; else others.add(p);
            }
            if (others.isEmpty()) { // a lone modifier such as SHIFT is the main key itself
                mainName = parts[parts.length - 1];
                int mi = indexOf(MODIFIERS, mainName);
                if (mi >= 0) mods[mi] = false;
            } else {
                mainName = others.get(others.size() - 1);
            }
        }
        final List<String> keyItems = new ArrayList<>(Arrays.asList(MAIN_KEYS));
        if (!keyItems.contains(mainName)) keyItems.add(0, mainName);

        int colorIdx = 0;
        for (int i = 0; i < COLOR_VALUES.length; i++) if (COLOR_VALUES[i] == w.color) colorIdx = i;
        int delayIdx = 1;
        for (int i = 0; i < DELAYS.length; i++) if (DELAYS[i] == w.delay) delayIdx = i;

        final Runnable[] refresh = new Runnable[1];
        final Runnable cb = () -> refresh[0].run();

        // ---- controls
        final Segmented typeSeg = new Segmented(typeNames, Math.max(0, avail.indexOf(w.type)), cb);
        final Dropdown keyDd = new Dropdown(activity.getString(R.string.hotkey_ui_key_field), keyItems.toArray(new String[0]), keyItems.indexOf(mainName), cb).grid(6);
        final PickRow shapeRow = new PickRow(Shape.values().length, w.shape.ordinal(), 54, 46,
                i -> shapeCell(Shape.values()[i]), cb);
        final PickRow colorRow = new PickRow(COLOR_VALUES.length, colorIdx, 46, 46, this::colorCell, cb);
        final PickRow iconRow = new PickRow(ICON_SYMBOLS.length, Math.max(0, indexOf(ICON_SYMBOLS, w.icon)), 46, 46,
                this::iconCell, cb);
        final Segmented panelSeg = new Segmented(activity.getResources().getStringArray(R.array.hotkey_panel_short), w.panel, cb);
        final Segmented targetSeg = new Segmented(activity.getResources().getStringArray(R.array.hotkey_target_names), w.target - 1, cb);
        final Segmented delaySeg = new Segmented(DELAY_SHORT, delayIdx, cb);

        final EditText macroEdit = editField(w.macro, activity.getString(R.string.hotkey_ui_macro_sequence));
        final EditText labelEdit = editField(w.label, activity.getString(R.string.hotkey_ui_optional));
        watch(macroEdit, cb);
        watch(labelEdit, cb);

        // modifiers: three toggle chips
        LinearLayout chips = new LinearLayout(activity);
        for (int i = 0; i < MODIFIERS.length; i++) {
            final int idx = i;
            final TextView c = chip(MODIFIERS[i], mods[i]);
            c.setOnClickListener(v -> {
                mods[idx] = !mods[idx];
                styleChip(c, mods[idx]);
                refresh[0].run();
            });
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, dp(44), 1);
            lp.setMargins(dp(3), 0, dp(3), 0);
            chips.addView(c, lp);
        }
        final LinearLayout modBox = block(activity.getString(R.string.hotkey_ui_helper_keys), chips);
        final LinearLayout macroBox = block(activity.getString(R.string.hotkey_ui_macro_sequence), macroEdit);
        final LinearLayout delayBox = block(activity.getString(R.string.hotkey_ui_delay_steps), delaySeg.view);
        final LinearLayout targetBox = block(activity.getString(R.string.hotkey_ui_controls_panel), targetSeg.view);
        final LinearLayout panelBox = block(activity.getString(R.string.hotkey_ui_visible_on), panelSeg.view);
        panelBox.setVisibility(fPanels ? View.VISIBLE : View.GONE);

        // ---- live preview (left pane)
        final Key pk = w.copy();
        final Dialog dialog = baseDialog();
        final KeyView pv = new KeyView(activity, pk, density, theme());
        FrameLayout stage = new FrameLayout(activity);
        stage.setBackground(box(SURFACE, dp(20), OUTLINE));
        stage.setClipToOutline(true);
        stage.addView(new GridView(activity, dp(14)), new FrameLayout.LayoutParams(-1, -1));
        stage.addView(pv, new FrameLayout.LayoutParams(dp(64), dp(64), Gravity.CENTER));
        final TextView previewName = new TextView(activity);
        previewName.setTextColor(ACCENT);
        previewName.setTextSize(16);
        previewName.setTypeface(null, Typeface.BOLD);
        previewName.setGravity(Gravity.CENTER);
        previewName.setPadding(0, dp(10), 0, 0);
        final TextView hint = new TextView(activity);
        hint.setTextColor(DIM);
        hint.setTextSize(12);
        hint.setGravity(Gravity.CENTER);
        hint.setPadding(dp(4), dp(6), dp(4), 0);

        LinearLayout previewPane = new LinearLayout(activity);
        previewPane.setOrientation(LinearLayout.VERTICAL);
        previewPane.addView(stage, new LinearLayout.LayoutParams(-1, dp(120)));
        previewPane.addView(previewName, new LinearLayout.LayoutParams(-1, -2));
        previewPane.addView(hint, new LinearLayout.LayoutParams(-1, -2));

        // ---- form (right pane)
        LinearLayout form = new LinearLayout(activity);
        form.setOrientation(LinearLayout.VERTICAL);
        form.setPadding(0, 0, dp(2), dp(4));
        form.addView(block(activity.getString(R.string.hotkey_ui_button_type), typeSeg.view));
        form.addView(keyDd.view, topGap(12));
        form.addView(modBox, topGap(12));
        form.addView(macroBox, topGap(12));
        form.addView(delayBox, topGap(12));
        form.addView(targetBox, topGap(12));
        form.addView(sectionTitle(activity.getString(R.string.hotkey_ui_appearance)));
        form.addView(block(activity.getString(R.string.hotkey_ui_shape), shapeRow.view));
        form.addView(block(activity.getString(R.string.hotkey_ui_color), colorRow.view), topGap(10));
        form.addView(block(activity.getString(R.string.hotkey_ui_icon), iconRow.view), topGap(10));
        form.addView(block(activity.getString(R.string.hotkey_ui_button_label), labelEdit), topGap(10));
        form.addView(panelBox, topGap(14));

        refresh[0] = () -> {
            Type t = avail.get(typeSeg.index);
            boolean keyType = t == Type.CLICK || t == Type.TOGGLE || t == Type.GROUP;
            keyDd.view.setVisibility(keyType ? View.VISIBLE : View.GONE);
            modBox.setVisibility(keyType ? View.VISIBLE : View.GONE);
            macroBox.setVisibility(t == Type.MACRO ? View.VISIBLE : View.GONE);
            delayBox.setVisibility(t == Type.MACRO ? View.VISIBLE : View.GONE);
            targetBox.setVisibility(t == Type.PANEL ? View.VISIBLE : View.GONE);
            hint.setText(activity.getResources().getStringArray(R.array.hotkey_type_hints)[t.ordinal()]);

            pk.type = t;
            pk.name = keyType ? compose(mods, keyItems.get(keyDd.index))
                    : (t == Type.MACRO ? "M" : "P" + (targetSeg.index + 1));
            pk.label = labelEdit.getText().toString().trim();
            pk.shape = Shape.values()[shapeRow.index];
            pk.color = COLOR_VALUES[colorRow.index];
            pk.icon = ICON_SYMBOLS[iconRow.index];
            pk.size = 1.3f;
            previewName.setText(pk.label.isEmpty() ? pk.name : pk.label);
            int[] wh = sizeOf(pk);
            ViewGroup.LayoutParams lp = pv.getLayoutParams();
            lp.width = wh[0];
            lp.height = wh[1];
            pv.setLayoutParams(lp);
            pv.post(pv::refreshLook);
        };

        // ---- buttons
        TextView apply = primaryBtn(activity.getString(R.string.hotkey_ui_apply));
        TextView cancel = textBtn(activity.getString(R.string.hotkey_ui_cancel));
        cancel.setOnClickListener(v -> dialog.dismiss());
        apply.setOnClickListener(v -> {
            Type t = avail.get(typeSeg.index);
            boolean keyType = t == Type.CLICK || t == Type.TOGGLE || t == Type.GROUP;
            String name;
            if (keyType) {
                name = compose(mods, keyItems.get(keyDd.index));
                if (!valid(name)) { toast(activity.getString(R.string.hotkey_ui_invalid_key)); return; }
            } else if (t == Type.MACRO) {
                String m = macroEdit.getText().toString();
                if (!macroValid(m)) { toast(activity.getString(R.string.hotkey_ui_invalid_macro)); return; }
                w.macro = m.trim().toUpperCase(Locale.ROOT);
                w.delay = DELAYS[delaySeg.index];
                name = "M";
            } else {
                w.target = targetSeg.index + 1;
                name = "P" + w.target;
            }
            w.type = t;
            w.name = name;
            w.label = labelEdit.getText().toString().trim();
            w.shape = Shape.values()[shapeRow.index];
            w.color = COLOR_VALUES[colorRow.index];
            w.icon = ICON_SYMBOLS[iconRow.index];
            if (fPanels) w.panel = panelSeg.index;

            pushUndo(save());
            if (existing != null) {
                existing.copyFrom(w);
            } else {
                keys.add(w);
                selected = w;
            }
            dialog.dismiss();
            rebuild();
        });

        // Responsive editor: side-by-side on tablets, stacked on phones so the
        // form never gets squeezed into a narrow unusable column.
        LinearLayout bodyRow = new LinearLayout(activity);
        float screenWidthDp = activity.getResources().getDisplayMetrics().widthPixels / density;
        if (screenWidthDp >= 720f) {
            bodyRow.setOrientation(LinearLayout.HORIZONTAL);
            bodyRow.addView(scrollWrap(form), new LinearLayout.LayoutParams(0, -1, 1));
            bodyRow.addView(new View(activity), new LinearLayout.LayoutParams(dp(16), 1));
            bodyRow.addView(previewPane, new LinearLayout.LayoutParams(dp(190), -1));
        } else {
            bodyRow.setOrientation(LinearLayout.VERTICAL);
            previewPane.setOrientation(LinearLayout.HORIZONTAL);
            stage.setLayoutParams(new LinearLayout.LayoutParams(dp(92), dp(92)));
            previewPane.addView(new View(activity), new LinearLayout.LayoutParams(dp(8), 1));
            LinearLayout previewInfo = new LinearLayout(activity);
            previewInfo.setOrientation(LinearLayout.VERTICAL);
            previewInfo.setGravity(Gravity.CENTER_VERTICAL);
            previewInfo.addView(previewName);
            previewInfo.addView(hint);
            previewPane.removeView(previewName);
            previewPane.removeView(hint);
            previewPane.addView(previewInfo, new LinearLayout.LayoutParams(0, -1, 1));
            bodyRow.addView(previewPane, new LinearLayout.LayoutParams(-1, dp(104)));
            bodyRow.addView(scrollWrap(form), new LinearLayout.LayoutParams(-1, 0, 1));
        }

        LinearLayout card = newCard();
        card.addView(headerView(existing == null ? activity.getString(R.string.hotkey_ui_add_button) : activity.getString(R.string.hotkey_ui_edit_button),
                existing == null ? activity.getString(R.string.hotkey_ui_add_desc) : activity.getString(R.string.hotkey_ui_edit_desc)));
        card.addView(bodyRow, new LinearLayout.LayoutParams(-1, 0, 1));
        card.addView(buttonRow(apply, cancel), topGap(10));

        showCard(dialog, card, 780, Math.min(dp(420), screenH(0.92f)));
        refresh[0].run();
    }

    // ------------------------------------------------------------ export / import

    private String bundle() {
        try {
            return new JSONObject(save()).put("name", active).toString(2);
        } catch (JSONException e) {
            return save();
        }
    }

    private void exportDialog() {
        choiceDialog(activity.getString(R.string.hotkey_ui_export_title, profileDisplayName(active)),
                new String[]{activity.getString(R.string.hotkey_ui_export_file), activity.getString(R.string.hotkey_ui_export_share), activity.getString(R.string.hotkey_ui_export_clipboard)},
                new Runnable[]{this::exportFile, this::exportShare, () -> {
                    clipboard().setPrimaryClip(ClipData.newPlainText("hotkeys", bundle()));
                    toast(activity.getString(R.string.hotkey_ui_copied));
                }});
    }

    private void exportFile() {
        String fname = "hotkeys-" + active.replaceAll("[^\\p{L}\\p{N}_-]+", "_") + ".json";
        byte[] data = bundle().getBytes(StandardCharsets.UTF_8);
        try {
            if (Build.VERSION.SDK_INT >= 29) {
                ContentValues cv = new ContentValues();
                cv.put(MediaStore.MediaColumns.DISPLAY_NAME, fname);
                cv.put(MediaStore.MediaColumns.MIME_TYPE, "application/json");
                cv.put(MediaStore.MediaColumns.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS + "/GeneralsHotkeys");
                Uri uri = activity.getContentResolver().insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, cv);
                if (uri == null) throw new java.io.IOException("insert failed");
                try (OutputStream os = activity.getContentResolver().openOutputStream(uri)) {
                    if (os == null) throw new java.io.IOException("open failed");
                    os.write(data);
                }
                toast(activity.getString(R.string.hotkey_ui_saved_download, fname));
            } else {
                File dir = activity.getExternalFilesDir(null);
                if (dir == null) throw new java.io.IOException("no storage");
                File f = new File(dir, fname);
                try (FileOutputStream os = new FileOutputStream(f)) {
                    os.write(data);
                }
                toast(activity.getString(R.string.hotkey_ui_saved_path, f.getAbsolutePath()));
            }
        } catch (Exception e) {
            toast(activity.getString(R.string.hotkey_ui_save_failed));
        }
    }

    private void exportShare() {
        Intent send = new Intent(Intent.ACTION_SEND);
        send.setType("text/plain");
        send.putExtra(Intent.EXTRA_SUBJECT, "hotkeys-" + active);
        send.putExtra(Intent.EXTRA_TEXT, bundle());
        activity.startActivity(Intent.createChooser(send, activity.getString(R.string.hotkey_ui_share_layout)));
    }

    private void importDialog() {
        choiceDialog(activity.getString(R.string.hotkey_ui_import_title),
                new String[]{activity.getString(R.string.hotkey_ui_from_file), activity.getString(R.string.hotkey_ui_from_clipboard)},
                new Runnable[]{() -> {
                    Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
                    i.addCategory(Intent.CATEGORY_OPENABLE);
                    i.setType("*/*");
                    try {
                        activity.startActivityForResult(i, REQ_IMPORT);
                    } catch (Exception e) {
                        toast(activity.getString(R.string.hotkey_ui_open_files_failed));
                    }
                }, () -> {
                    ClipData clip = clipboard().getPrimaryClip();
                    String text = clip == null || clip.getItemCount() == 0
                            ? "" : String.valueOf(clip.getItemAt(0).getText());
                    importText(text);
                }});
    }

    private void handleResult(int req, int res, Intent data) {
        if (req != REQ_IMPORT || res != Activity.RESULT_OK || data == null || data.getData() == null) return;
        try (InputStream in = activity.getContentResolver().openInputStream(data.getData())) {
            if (in == null) throw new java.io.IOException("open failed");
            BufferedReader r = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8));
            StringBuilder sb = new StringBuilder();
            char[] buf = new char[4096];
            int n;
            while ((n = r.read(buf)) > 0 && sb.length() < 1_000_000) sb.append(buf, 0, n);
            importText(sb.toString());
        } catch (Exception e) {
            toast(activity.getString(R.string.hotkey_ui_read_failed));
        }
    }

    /** Imports a layout as a new profile and switches to it. */
    private void importText(String text) {
        if (!load(text)) { toast(activity.getString(R.string.hotkey_ui_invalid_layout)); return; }
        String name = "";
        try { name = new JSONObject(text).optString("name", ""); } catch (JSONException ignored) { }
        if (name.isEmpty()) name = activity.getString(R.string.hotkey_ui_import);
        name = unique(name);
        profiles.put(name, save());
        active = name;
        saveProfiles();
        undo.clear();
        Arrays.fill(panelOpen, false);
        rebuild();
        toast(activity.getString(R.string.hotkey_ui_imported, name));
    }

    // ------------------------------------------------------------ storage

    private String save() {
        try {
            JSONArray list = new JSONArray();
            for (Key k : keys)
                list.put(new JSONObject().put("key", k.name).put("x", k.x).put("y", k.y)
                        .put("shape", k.shape.name()).put("size", k.size)
                        .put("widthScale", k.widthScale).put("heightScale", k.heightScale).put("alpha", k.alpha)
                        .put("type", k.type.name()).put("label", k.label).put("icon", k.icon)
                        .put("color", k.color).put("panel", k.panel).put("target", k.target)
                        .put("macro", k.macro).put("delay", k.delay));
            return new JSONObject().put("keys", list).toString();
        } catch (JSONException e) {
            return "";
        }
    }

    private boolean load(String text) {
        try {
            JSONObject root = new JSONObject(text);
            JSONArray list = root.getJSONArray("keys");
            // Keep the runtime parser aligned with the launcher's import limits.
            if (list.length() == 0 || list.length() > 100) return false;
            // Layouts saved by the old version had one global size / opacity.
            float defSize = (float) root.optDouble("scale", 1.0);
            float defAlpha = (float) root.optDouble("opacity", 0.78);
            List<Key> read = new ArrayList<>();
            for (int i = 0; i < list.length(); i++) {
                JSONObject o = list.getJSONObject(i);
                String name = o.getString("key").trim().toUpperCase(Locale.ROOT);
                float x = (float) o.getDouble("x");
                float y = (float) o.getDouble("y");
                if (name.isEmpty() || !Float.isFinite(x) || !Float.isFinite(y)
                        || x < 0f || x > 1f || y < 0f || y > 1f) return false;
                Key k = new Key(name, x, y);
                k.size = clamp((float) o.optDouble("size", defSize), 0.5f, 2f);
                k.widthScale = clamp((float) o.optDouble("widthScale", 1.0), 0.45f, 2.8f);
                k.heightScale = clamp((float) o.optDouble("heightScale", 1.0), 0.45f, 2.8f);
                k.alpha = clamp((float) o.optDouble("alpha", defAlpha), 0.2f, 1f);
                try {
                    k.shape = Shape.valueOf(o.optString("shape", "SQUARE"));
                } catch (IllegalArgumentException ex) {
                    k.shape = Shape.SQUARE;
                }
                try {
                    k.type = Type.valueOf(o.optString("type", o.optBoolean("toggle", false) ? "TOGGLE" : "CLICK"));
                } catch (IllegalArgumentException ex) {
                    k.type = Type.CLICK;
                }
                k.label = o.optString("label", "");
                k.icon = o.optString("icon", "");
                k.color = o.optInt("color", 0);
                k.panel = Math.max(0, Math.min(3, o.optInt("panel", 0)));
                k.target = Math.max(1, Math.min(3, o.optInt("target", 1)));
                k.macro = o.optString("macro", "");
                k.delay = Math.max(10, Math.min(2000, o.optInt("delay", 60)));
                if (k.isKeyType() && !valid(k.name)) return false;
                if (k.type == Type.MACRO && !macroValid(k.macro)) return false;
                read.add(k);
            }
            keys.clear();
            keys.addAll(read);
            selected = null;
            return true;
        } catch (JSONException e) {
            return false;
        }
    }
}
