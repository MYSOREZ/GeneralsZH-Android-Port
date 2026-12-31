/*
**	Command & Conquer Generals Zero Hour(tm)
**	Copyright 2025 Electronic Arts Inc.
**
**	This program is free software: you can redistribute it and/or modify
**	it under the terms of the GNU General Public License as published by
**	the Free Software Foundation, either version 3 of the License, or
**	(at your option) any later version.
**
**	This program is distributed in the hope that it will be useful,
**	but WITHOUT ANY WARRANTY; without even the implied warranty of
**	MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
**	GNU General Public License for more details.
**
**	You should have received a copy of the GNU General Public License
**	along with this program.  If not, see <http://www.gnu.org/licenses/>.
*/

// GeneralsX @build Android port 06/07/2026, reworked 07/07/2026
// Thin shell over SDL3's SDLActivity. Responsibilities:
//  1. Name the native libraries to load (libmain.so = the game).
//  2. On launch, extract the small bundled runtime files (fonts/, dxvk.conf,
//     DefaultOptions.ini) from APK assets into the external files dir, which
//     SDL3Main.cpp makes the game's working directory. Game .big archives are
//     NOT bundled — the user picks their own via the GeneralsZH Setup app.
//  3. If no valid game folder is configured yet (checked via SetupActivity's
//     saved preference, mirroring the marker file SDL3Main.cpp reads),
//     redirect to Setup INSTEAD OF calling super.onCreate() — this means
//     libmain.so is never dlopen'd on a misconfigured install, so a missing
//     game data folder can never look like (or mask) a native crash.

package com.generalsx.zerohour;

import android.content.Intent;
import android.content.res.AssetManager;
import android.graphics.Rect;
import android.net.wifi.WifiManager;
import android.os.Build;
import android.view.Display;
import android.view.KeyEvent;
import android.view.DisplayCutout;
import android.view.RoundedCorner;
import android.view.WindowInsets;
import android.view.WindowMetrics;
import android.os.Bundle;
import android.util.Log;

import androidx.core.view.WindowCompat;
import androidx.core.view.WindowInsetsControllerCompat;

import org.libsdl.app.SDLActivity;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;

public class GeneralsZHActivity extends SDLActivity {

    private static final String TAG = "GeneralsZH";

    // GeneralsX @feature Android port 23/09/2026 Launch options from the Replay check
    // screen (ReplayCheckActivity): play one replay, optionally fast-forwarded to a frame
    // or through to the end, and quit with a result file. A normal launch carries none
    // of these extras and gets the usual empty argument list.
    static final String EXTRA_REPLAY = "gx_replay";
    static final String EXTRA_FAST_TO = "gx_fast_to";
    static final String EXTRA_AUTO_QUIT = "gx_auto_quit";
    static final String EXTRA_CRC_EVERY_FRAME = "gx_crc_every_frame";

    // GeneralsX @bugfix Android LAN: many Wi-Fi drivers drop broadcast frames unless an
    // app holds a MulticastLock, which hides LAN games. Called from native code
    // (udp.cpp) with true when a LAN broadcast socket opens and false when it closes,
    // so the lock is only held while the LAN lobby or a LAN match is active.
    private WifiManager.MulticastLock lanMulticastLock;

    @SuppressWarnings("unused") // called via JNI
    public synchronized void setLanMulticastLock(boolean held) {
        try {
            if (lanMulticastLock == null) {
                WifiManager wifi = (WifiManager) getApplicationContext().getSystemService(WIFI_SERVICE);
                if (wifi == null) return;
                lanMulticastLock = wifi.createMulticastLock("GeneralsZH-LAN");
                lanMulticastLock.setReferenceCounted(true);
            }
            if (held) {
                lanMulticastLock.acquire();
            } else if (lanMulticastLock.isHeld()) {
                lanMulticastLock.release();
            }
            Log.i(TAG, "LAN multicast lock " + (lanMulticastLock.isHeld() ? "held" : "released"));
        } catch (RuntimeException e) {
            Log.w(TAG, "LAN multicast lock unavailable", e);
        }
    }

    // GeneralsX @feature Android port 04/10/2026 Rooms: the engine's LAN sockets (udp.cpp) send
    // and receive through the room the launcher joined (RoomSession), when one is active.
    @SuppressWarnings("unused") // called via JNI
    public int roomIP() {
        return RoomSession.INSTANCE.engineIP();
    }

    @SuppressWarnings("unused") // called via JNI
    public int roomSend(int srcPort, int dstIP, int dstPort, byte[] data) {
        return RoomSession.INSTANCE.send(srcPort, dstIP, dstPort, data);
    }

    @SuppressWarnings("unused") // called via JNI
    public byte[] roomReceive(int port) {
        return RoomSession.INSTANCE.receive(port);
    }

    @SuppressWarnings("unused") // called via JNI
    public void roomReset(int port) {
        RoomSession.INSTANCE.reset(port);
    }

    @Override
    protected void onDestroy() {
        RoomSession.INSTANCE.endGame();
        super.onDestroy();
    }

    // GeneralsX @feature Android port 02/10/2026 The game's text fields are edited in an
    // EditText bar (cursor, selection, copy, paste) -- see TextEditorBar and the engine's
    // AndroidTextEditor.cpp. The engine calls show/hide from its own thread; the bar reports
    // back through the two native methods, which only queue for the engine's next frame.
    private TextEditorBar textEditorBar;

    private static native void nativeTextEditorChanged(String text, int serial);
    private static native void nativeTextEditorDone(String text, boolean submit, int serial);

    @SuppressWarnings("unused") // called via JNI
    public void showTextEditor(final String text, final int maxLength, final int flags, final int serial) {
        runOnUiThread(() -> {
            if (mLayout == null) {
                return;
            }
            if (textEditorBar == null) {
                textEditorBar = new TextEditorBar(this, mLayout, new TextEditorBar.Listener() {
                    @Override public void onChanged(String changed, int changedSerial) {
                        nativeTextEditorChanged(changed, changedSerial);
                    }
                    @Override public void onDone(String finished, boolean submit, int doneSerial) {
                        nativeTextEditorDone(finished, submit, doneSerial);
                    }
                }, () -> {
                    if (mSurface != null) {
                        mSurface.requestFocus();
                    }
                });
            }
            textEditorBar.show(text, maxLength, flags, serial);
        });
    }

    @SuppressWarnings("unused") // called via JNI
    public void hideTextEditor() {
        runOnUiThread(() -> {
            if (textEditorBar != null) {
                textEditorBar.hide();
            }
        });
    }

    // Back closes the bar (keeping the text) instead of reaching the game. While the keyboard
    // is up, the keyboard takes the first Back itself.
    @Override
    public boolean dispatchKeyEvent(KeyEvent event) {
        if (event.getKeyCode() == KeyEvent.KEYCODE_BACK && textEditorBar != null && textEditorBar.isShown()) {
            if (event.getAction() == KeyEvent.ACTION_UP) {
                textEditorBar.finish(false);
            }
            return true;
        }
        return super.dispatchKeyEvent(event);
    }

    // singleInstance: a relaunch from the Replay check screen can arrive here instead of
    // creating a new activity; keep the newest launch's extras for getArguments().
    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
    }

    @Override
    protected String[] getArguments() {
        java.util.ArrayList<String> args = new java.util.ArrayList<>();
        String safeInsets = computeSafeInsetsArgument();
        if (safeInsets != null) {
            args.add("-gxSafeInsets");
            args.add(safeInsets);
        }
        // GeneralsX @feature Android port 05/10/2026 The launcher's "skip intro" switch.
        if (SetupActivity.isSkipIntroEnabled(this)) {
            args.add("-nologo");
        }
        // GeneralsX @feature Android port 18/10/2026 The mods switched on in the launcher's Mods
        // screen, in their order, for the game being started (ModManager, GXManagedMods.h). Written
        // here so both engines, a replay and every way of starting the game read the same list.
        ModManager.writeActiveList(this);
        SetupActivity.writeSubtitlesMarker(this);
        writeZeroHourArtPath();
        Intent intent = getIntent();
        String replay = intent != null ? intent.getStringExtra(EXTRA_REPLAY) : null;
        if (replay == null || replay.isEmpty()) {
            return args.toArray(new String[0]);
        }
        args.add("-replay");
        args.add(replay);
        // GeneralsX @performance Android port 25/10/2026 The network trace marker is the check's
        // own: the engine keeps it to this replay and off any game played after it in the same run.
        if (ReplayCheckActivity.traceTurnedOnByCheck(this)) {
            args.add("-gxCheckTrace");
        }
        int fastTo = intent.getIntExtra(EXTRA_FAST_TO, 0);
        if (fastTo != 0) {
            args.add("-gxFastTo");
            args.add(Integer.toString(fastTo));
        }
        if (intent.getBooleanExtra(EXTRA_AUTO_QUIT, false)) {
            args.add("-gxAutoQuit");
        }
        if (intent.getBooleanExtra(EXTRA_CRC_EVERY_FRAME, false)) {
            args.add("-gxCrcEveryFrame");
        }
        Log.i(TAG, "Replay check launch: " + args);
        return args.toArray(new String[0]);
    }

    // GeneralsX @feature Android port 24/09/2026 Issue #20: the engine's corner HUD (FPS,
    // clock, match timer, credit line) was clipped by display cutouts and rounded corners.
    // Measure the safe insets of this window -- the cutout's safe insets, and on Android 12+
    // the part of each rounded corner a line of text at the edge would run into -- and pass
    // them as fractions of the window, "left,top,right,bottom", for Common/GXSafeArea.h.
    // Returns null when nothing is known (Android 9).
    private String computeSafeInsetsArgument() {
        try {
            int width;
            int height;
            int left = 0, top = 0, right = 0, bottom = 0;
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                WindowMetrics metrics = getWindowManager().getCurrentWindowMetrics();
                Rect bounds = metrics.getBounds();
                width = bounds.width();
                height = bounds.height();
                android.graphics.Insets cut = metrics.getWindowInsets()
                    .getInsetsIgnoringVisibility(WindowInsets.Type.displayCutout());
                left = cut.left; top = cut.top; right = cut.right; bottom = cut.bottom;
            } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                android.util.DisplayMetrics dm = new android.util.DisplayMetrics();
                getWindowManager().getDefaultDisplay().getRealMetrics(dm);
                width = dm.widthPixels;
                height = dm.heightPixels;
                DisplayCutout cutout = getWindowManager().getDefaultDisplay().getCutout();
                if (cutout != null) {
                    left = cutout.getSafeInsetLeft(); top = cutout.getSafeInsetTop();
                    right = cutout.getSafeInsetRight(); bottom = cutout.getSafeInsetBottom();
                }
            } else {
                return null;
            }
            boolean cornersKnown = false;
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                // A text line hugging an edge meets the corner arc about 0.3 of the radius in
                // (1 - cos 45 degrees); apply that to both sides of every corner.
                Display display = getDisplay();
                int[][] corners = {
                    { RoundedCorner.POSITION_TOP_LEFT, 1, 1, 0, 0 },
                    { RoundedCorner.POSITION_TOP_RIGHT, 0, 1, 1, 0 },
                    { RoundedCorner.POSITION_BOTTOM_RIGHT, 0, 0, 1, 1 },
                    { RoundedCorner.POSITION_BOTTOM_LEFT, 1, 0, 0, 1 },
                };
                for (int[] c : corners) {
                    RoundedCorner corner = display != null ? display.getRoundedCorner(c[0]) : null;
                    if (corner == null) continue;
                    cornersKnown = true;
                    int inset = (int) Math.ceil(corner.getRadius() * 0.3);
                    if (c[1] == 1) left = Math.max(left, inset);
                    if (c[2] == 1) top = Math.max(top, inset);
                    if (c[3] == 1) right = Math.max(right, inset);
                    if (c[4] == 1) bottom = Math.max(bottom, inset);
                }
            }
            // GeneralsX @bugfix Android port 28/09/2026 Before Android 12 the system cannot tell
            // the corner radius, and some Android 12+ firmwares report none: on such a phone the
            // FPS/clock line sat at the very top edge and was cut off (the old test phone, a
            // teardrop notch that gave a left inset only). Assume a typical phone corner, a radius
            // of 8% of the short side, and keep the same 0.3 of it clear on every side.
            if (!cornersKnown && width > 0 && height > 0) {
                int inset = (int) Math.ceil(Math.min(width, height) * 0.08 * 0.3);
                left = Math.max(left, inset);
                top = Math.max(top, inset);
                right = Math.max(right, inset);
                bottom = Math.max(bottom, inset);
            }
            if (width <= 0 || height <= 0 || (left | top | right | bottom) == 0) {
                return null;
            }
            String arg = String.format(java.util.Locale.ROOT, "%.4f,%.4f,%.4f,%.4f",
                (double) left / width, (double) top / height, (double) right / width, (double) bottom / height);
            Log.i(TAG, "HUD safe insets px l=" + left + " t=" + top + " r=" + right + " b=" + bottom
                + " of " + width + "x" + height + " -> " + arg);
            return arg;
        } catch (RuntimeException e) {
            Log.w(TAG, "could not measure the safe insets; the HUD keeps its default corners", e);
            return null;
        }
    }

    @Override
    protected String[] getLibraries() {
        // GeneralsX @feature Android port 15/09/2026 The APK carries two builds of the
        // engine and this is where one of them is chosen.
        //
        // The simulation tick rate cannot be a runtime option: WWSyncPerSecond is an
        // enum constant, so it is baked into every static_assert, array bound and
        // derived timing constant at compile time, and GameLogic declares
        // m_frameLegacy/m_frameLegacyLast behind the same macro - a build that
        // disagreed about it would disagree about the class layout. So the choice is
        // made by loading a different .so, not by reading a flag at startup.
        //
        // libmain.so is the 30 Hz engine, libmain60.so the 60 Hz one that can hold
        // lockstep with the Windows client. If the 60 Hz library is somehow missing
        // from the APK, fall back rather than fail to start.
        // GeneralsX @feature Android port 04/10/2026 And of which game: libmain*.so is Zero Hour,
        // libgenerals*.so the base game (SetupActivity.engineLibraries()).
        final String[] engines = SetupActivity.engineLibraries(this);
        String engine = engines[0];
        if (SetupActivity.getSimHz(this) == SetupActivity.SIM_HZ_CROSSPLAY
                && new java.io.File(getApplicationInfo().nativeLibraryDir, "lib" + engines[1] + ".so").isFile()) {
            engine = engines[1];
        }
        Log.i(TAG, "Loading engine library: lib" + engine + ".so");
        return new String[] {
            "SDL3",
            // The game itself (z_generals target, android-vulkan preset). Its
            // DT_NEEDED entries (SDL3_image, openal, c++_shared, gamespy) resolve
            // from the same APK; the DXVK d3d8/d3d9 libraries are dlopen()ed by the
            // engine at D3D init.
            engine
        };
    }

    // GeneralsX @feature Android port 27/09/2026 An engine delivered by UpdateManager (signed
    // manifest, SHA-256 checked, built against this APK's own libraries) runs instead of the
    // APK's. Only the engine library is replaced; SDL3 and everything the engine links against
    // or dlopen()s by name still come from the APK, which is why the manifest has to name the
    // exact libraries it was built with. Null means the APK's own engine.
    private String mEngineOverridePath;

    @Override
    public void loadLibraries() {
        for (String lib : getLibraries()) {
            // Signed engine updates are Zero Hour's (UpdateManager.ENGINE_LIBS).
            if ("main".equals(lib) || "main60".equals(lib)) {
                int seq = UpdateManager.activeEngineSeq(this);
                if (seq > 0 && UpdateManager.noteEngineBoot(this, seq)) {
                    String path = UpdateManager.activeEngineLibrary(this, "lib" + lib + ".so");
                    if (path != null) {
                        try {
                            System.load(path);
                            mEngineOverridePath = path;
                            Log.i(TAG, "Loaded updated engine " + seq + ": " + path);
                            continue;
                        } catch (UnsatisfiedLinkError e) {
                            Log.e(TAG, "updated engine " + seq + " failed to load; using the APK's", e);
                        }
                    }
                }
            }
            System.loadLibrary(lib);
        }
    }

    @Override
    protected String getMainSharedObject() {
        return mEngineOverridePath != null ? mEngineOverridePath : super.getMainSharedObject();
    }

    // TheSuperHackers @bugfix Android port 08/07/2026 THE reason the game kept
    // rotating despite the manifest's screenOrientation="landscape" AND the
    // setRequestedOrientation() call in onCreate(): SDL3's native window
    // creation calls SDLActivity.setOrientation() over JNI, which lands here
    // (setOrientationBis) and — for a non-resizable landscape window with no
    // SDL_HINT_ORIENTATIONS hint — applies SCREEN_ORIENTATION_SENSOR_LANDSCAPE,
    // silently overriding both earlier locks and re-enabling accelerometer
    // rotation (including the 180° landscape flip the user kept seeing).
    // SDL documents this method as "This can be overridden": pin it to the
    // absolute landscape orientation unconditionally.
    // GeneralsX @tweak Android port 08/11/2026 USER_LANDSCAPE: both landscape sides, but only when the
    // phone's auto-rotate is on (4PDA: "auto-rotate does not work", S23 Ultra). With it off the game stays
    // on one side, which is what the lock above was for; SENSOR_LANDSCAPE ignored that setting.
    @Override
    public void setOrientationBis(int w, int h, boolean resizable, String hint) {
        setRequestedOrientation(android.content.pm.ActivityInfo.SCREEN_ORIENTATION_USER_LANDSCAPE);
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        // TheSuperHackers @bugfix Android port 07/07/2026 Belt-and-suspenders
        // on top of the manifest's screenOrientation="landscape": a real
        // device log still showed Resolve_Present_BackBuffer_Size catching a
        // portrait-sized window during the Setup -> Launch transition, so the
        // manifest lock alone isn't settling fast enough on every device/OEM
        // skin. Setting it again here in code takes effect before this
        // Activity's window is even measured, closing the gap further.
        setRequestedOrientation(android.content.pm.ActivityInfo.SCREEN_ORIENTATION_USER_LANDSCAPE);

        extractBundledRuntime();

        String gamePath = getSavedGamePath();
        final String game = SetupActivity.getSelectedGame(this);
        boolean haveCustomPath = gamePath != null && SetupActivity.isValidGameFolder(new File(gamePath), game);
        boolean haveLegacyPath = !haveCustomPath && isValidGameFolder(legacyGameDataDir());

        if (!haveCustomPath && !haveLegacyPath) {
            // Never touch libmain.so on a misconfigured install: redirect to
            // Setup instead of letting SDLActivity load the native library
            // into an app state that can only end in a black screen or a
            // confusing crash the user has no way to diagnose.
            Log.i(TAG, "no valid game folder configured; redirecting to Setup");
            startActivity(new Intent(this, SetupActivity.class));
            finish();
            return;
        }

        // GeneralsX @bugfix Android port 12/07/2026 GeneralsOnline session
        // tokens expire server-side within hours, but native code reads a
        // static token from the session marker file -- a player who signed in
        // earlier the same day got "Could not connect to GeneralsOnline (HTTP
        // response code said error)" (401 on MOTD + WebSocket, confirmed by
        // device log). Trade the cached refresh_token for a fresh session on
        // every launch, in the background, before the player can reach the
        // Online button; on failure the old marker stays (nothing regresses
        // offline).
        GeneralsOnlineSession.refreshSessionAsync(this);

        // GeneralsX @bugfix Android port 07/07/2026 Apply the fonts/dxvk.conf/
        // DefaultOptions.ini copy-if-missing fix retroactively on every launch,
        // not just when the folder is freshly picked in Setup — an install that
        // already had a custom path saved before this fix shipped would
        // otherwise keep missing fonts/ forever (every button renders with no
        // text; see SetupActivity.copyBundledRuntimeIfMissing for why).
        if (haveCustomPath) {
            // GeneralsX @feature Android port 04/10/2026 SDL3Main.cpp enters the folder this marker
            // names: point it at the game about to start.
            SetupActivity.writeNativeGameMarker(this, gamePath);
            File bundledRoot = getExternalFilesDir(null);
            if (bundledRoot != null) {
                SetupActivity.copyBundledRuntimeIfMissing(bundledRoot, gamePath);
            }
        }

        super.onCreate(savedInstanceState);
    }

    // GeneralsX @bugfix Android port 02/08/2026 A tester reported the camera
    // panning to the map's left edge and then not responding to further
    // swipes to bring it back -- until opening and closing the in-game menu
    // "fixed" it. A real device log showed the exact culprit: after the pan
    // that hit the edge, zero touch events of any kind reached
    // handleTouchEvent() (SDL3GameEngine.cpp) for the rest of the session --
    // not a camera-math bug (screenToTerrain never failed), a touch-DELIVERY
    // one. SDLActivity already requests SYSTEM_UI_FLAG_IMMERSIVE_STICKY, but
    // that only suppresses the legacy 3-button nav bar; on gesture-navigation
    // Android (10+), a drag starting near the left/right screen edge is
    // reserved for the system back gesture regardless of immersive-sticky,
    // and is never delivered to the app at all. A camera already pinned at a
    // map boundary is exactly when the player's next recovery swipe is most
    // likely to start right at that edge -- explaining both symptoms in one
    // shot. setSystemGestureExclusionRects() (API 29+) is the documented fix;
    // the system doesn't enforce its usual per-app exclusion-height cap on
    // windows already in sticky immersive mode, which this one is.
    @Override
    public void onWindowFocusChanged(boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);
        if (hasFocus) {
            applyGestureNavBackBehavior();
            // GeneralsX @bugfix Android port 25/10/2026 Hide the bars again when the window gets its
            // focus back. With BEHAVIOR_DEFAULT (kept for the back gesture, below) bars the system
            // showed stay shown until the app hides them: after the notification shade was pulled
            // down, the gesture bar stayed over the command bar until the game was restarted (4PDA,
            // HyperOS 3 / Android 17). Again a moment later, once the shade's closing animation has
            // handed the bars back.
            hideSystemBars();
            getWindow().getDecorView().postDelayed(this::hideSystemBars, 600);
        }
    }

    private void hideSystemBars() {
        if (!hasWindowFocus()) {
            return;
        }
        WindowInsetsControllerCompat controller =
            WindowCompat.getInsetsController(getWindow(), getWindow().getDecorView());
        if (controller != null) {
            // GeneralsX @bugfix Android port 08/11/2026 The same bars as SDLActivity hides
            // (hideSystemUiModern in android/patches/sdl-android-gesture-nav-back.patch): under gesture
            // navigation only the status bar. Hiding the navigation pill too broke the home gesture
            // again -- the bar flashed and the game could not be minimized (4PDA, S23 Ultra).
            controller.hide(usesGestureNavigation()
                ? androidx.core.view.WindowInsetsCompat.Type.statusBars()
                : androidx.core.view.WindowInsetsCompat.Type.systemBars());
        }
    }

    private boolean usesGestureNavigation() {
        try {
            android.content.res.Resources res = getResources();
            int id = res.getIdentifier("config_navBarInteractionMode", "integer", "android");
            // 0 = three button, 1 = two button, 2 = fully gestural
            return id > 0 && res.getInteger(id) == 2;
        } catch (Throwable t) {
            return true;
        }
    }

    // GeneralsX @bugfix Android port 04/08/2026, corrected 04/08/2026 A
    // first attempt here set BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE, which
    // was backwards -- traced through AOSP (ViewRootImpl / NavigationBar /
    // QuickStepContract): with the nav bar hidden, THAT specific behavior
    // is exactly what disables the edge back gesture at the source
    // (EdgeBackGestureHandler never arms; SystemUI's
    // SYSUI_STATE_NAV_BAR_HIDDEN disables back unless
    // SYSUI_STATE_ALLOW_GESTURE_IGNORING_BAR_VISIBILITY is also set, which
    // only happens when behavior != SHOW_TRANSIENT_BARS_BY_SWIPE). It's
    // also SDLActivity's own IMPLICIT default whenever
    // SYSTEM_UI_FLAG_IMMERSIVE_STICKY/FLAG_FULLSCREEN is set and nothing
    // has explicitly overridden it -- so setting it explicitly here just
    // pinned the exact state that was already breaking the gesture.
    // BEHAVIOR_DEFAULT is what actually keeps back-gesture recognition
    // alive while the bars stay hidden. (SDLActivity.java's own
    // COMMAND_CHANGE_WINDOW_STYLE handler sets this too, right where the
    // conflicting legacy flags are (re)applied from native at unpredictable
    // times -- this call here is a secondary safety net on focus-change,
    // not the only place it's enforced.)
    private void applyGestureNavBackBehavior() {
        WindowInsetsControllerCompat controller =
            WindowCompat.getInsetsController(getWindow(), getWindow().getDecorView());
        if (controller != null) {
            controller.setSystemBarsBehavior(WindowInsetsControllerCompat.BEHAVIOR_DEFAULT);
        }
    }

    // GeneralsX @bugfix Android port 04/08/2026, REMOVED 04/08/2026 This used
    // to call setSystemGestureExclusionRects() with a band capped at 200dp
    // and centered vertically on each edge, meant to protect an in-app
    // camera-pan-recovery swipe from being stolen by the OS back gesture.
    // The math assumed a tall portrait surface; this app is
    // android:screenOrientation="landscape" (AndroidManifest.xml), so
    // mSurface.getHeight() is the SHORT dimension -- on a typical 20:9
    // landscape phone that's ~360dp, giving only ~80dp of open margin on
    // each side (out of a "200dp centered" band that assumed hundreds of
    // dp more room than actually existed), not the few hundred dp intended.
    // Combined with AOSP's own bottom-gesture-height inset eating most of
    // the lower margin, the actually-usable open region shrank to a sliver
    // -- exactly the "works in some tiny millimeter" the tester reported.
    // Removed entirely rather than re-tuned: the touch-classification
    // state machine in SDL3GameEngine.cpp (PENDING -> PANNING dead-zone
    // logic) has been substantially rewritten since the original camera-
    // pinned-at-edge bug this was protecting against, so it's not
    // confirmed that bug still reproduces the same way -- removing this
    // is also the only way to find out, and a live back gesture is worth
    // more than a speculative fix for a bug that may no longer exist in
    // its original form.

    private String getSavedGamePath() {
        return SetupActivity.getSavedGamePath(this);
    }

    // Legacy convention from before the in-app Setup flow existed (an adb
    // push into <external>/GameData) — still honored so nothing breaks for
    // anyone who already has files there.
    private File legacyGameDataDir() {
        File root = getExternalFilesDir(null);
        return root != null ? new File(root, "GameData") : null;
    }

    private boolean isValidGameFolder(File dir) {
        return SetupActivity.isValidGameFolder(dir, SetupActivity.getSelectedGame(this));
    }

    /**
     * Copy the APK's bundled runtime files into the external files dir
     * (the game's working directory). Existing files are left alone so a
     * user-edited dxvk.conf or replaced font survives updates; delete the
     * file to get a fresh copy on next launch. The one exception is
     * gamedata/Window/ -- see copyAssetTree's comment on ALWAYS_OVERWRITE_PREFIX.
     */
    private void extractBundledRuntime() {
        File root = getExternalFilesDir(null);
        if (root == null) {
            Log.e(TAG, "external files dir unavailable; asset extraction skipped");
            return;
        }
        copyAssetTree("gamedata", root);
    }

    // GeneralsX @bugfix Android port 02/08/2026 gamedata/Window/ holds loose
    // .wnd screens WE inject (GroupPanel.wnd) that the player never edits --
    // unlike dxvk.conf/DefaultOptions.ini/fonts/ below it, which are meant to
    // survive an update untouched, a stale copy of OUR OWN file here just
    // means every change we ship (this exact feature went through several
    // rounds of position/behavior fixes) silently never reaches an existing
    // install. Always overwrite this one subtree; everything else keeps the
    // normal "leave it alone if it already exists" behavior.
    private static final String ALWAYS_OVERWRITE_PREFIX = "Window/";

    private void copyAssetTree(String assetPath, File destRoot) {
        AssetManager assets = getAssets();
        try {
            String[] children = assets.list(assetPath);
            if (children == null || children.length == 0) {
                // Leaf: a real file
                String rel = assetPath.substring("gamedata".length());
                if (rel.startsWith("/")) rel = rel.substring(1);
                if (rel.isEmpty()) return;
                File dest = new File(destRoot, rel);
                boolean alwaysOverwrite = rel.startsWith(ALWAYS_OVERWRITE_PREFIX);
                if (dest.exists() && !alwaysOverwrite) return;
                File parent = dest.getParentFile();
                if (parent != null && !parent.exists() && !parent.mkdirs()) {
                    Log.e(TAG, "mkdirs failed for " + parent);
                    return;
                }
                try (InputStream in = assets.open(assetPath);
                     OutputStream out = new FileOutputStream(dest)) {
                    byte[] buf = new byte[65536];
                    int n;
                    while ((n = in.read(buf)) > 0) {
                        out.write(buf, 0, n);
                    }
                }
                Log.i(TAG, "extracted " + rel);
            } else {
                for (String child : children) {
                    copyAssetTree(assetPath + "/" + child, destRoot);
                }
            }
        } catch (IOException e) {
            Log.e(TAG, "asset extraction failed for " + assetPath, e);
        }
    }

    // GeneralsX @feature Android port 18/10/2026 Generals borrows the pictures it lacks from the Zero
    // Hour install (owner: the touch force-attack button's art is in Zero Hour, take it from there).
    // The engine mounts that folder's TexturesZH.big below its own archives (StdBIGFileSystem.cpp),
    // so a picture Generals has is always its own. Native code reads this plain-text marker, as it
    // does gamedata_path.txt; it is removed for Zero Hour or when no Zero Hour folder is chosen.
    private void writeZeroHourArtPath() {
        java.io.File marker = new java.io.File(getFilesDir(), "zerohour_art_path.txt");
        String zh = SetupActivity.getSavedGamePath(this, SetupActivity.GAME_ZERO_HOUR);
        if (!SetupActivity.GAME_GENERALS.equals(SetupActivity.getSelectedGame(this)) || zh == null || zh.isEmpty()) {
            marker.delete();
            return;
        }
        try (java.io.FileWriter w = new java.io.FileWriter(marker, false)) {
            w.write(zh);
            w.write("\n");
        } catch (java.io.IOException e) {
            android.util.Log.w("GeneralsZHActivity", "could not write the Zero Hour art marker", e);
        }
    }
}
