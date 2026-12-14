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

// GeneralsX @feature Android port 23/09/2026 Replay check screen.
//
// Checking a PC recording against this build used to mean launching the game,
// opening the replay and watching it in real time until the frame that mattered.
// A replay holds commands, not state, so it cannot be cut to start later -- but it
// can be simulated faster than it is drawn. This screen lists the replays and starts
// the game on one of them with the engine options from GXReplayCheck.h:
//
//   Run it through       -gxFastTo -1 -gxAutoQuit: no watching; the engine stops a
//                        few hundred frames after the first checksum mismatch (or at
//                        the end), writes gx_replay_check_result.txt and quits back here
//   Watch from frame N   -gxFastTo N: fast-forward to N, then play normally
//
// Both force the network trace marker on, because the checksum comparison and every
// diagnostic that follows it only print with it.

package com.generalsx.zerohour;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.content.res.Configuration;
import android.os.Bundle;
import android.text.InputType;
import android.widget.EditText;
import android.widget.CheckBox;
import android.view.ViewGroup;
import android.view.View;
import android.view.Gravity;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.text.DateFormat;
import java.util.Arrays;
import java.util.ArrayList;
import java.util.Date;
import java.util.HashMap;
import java.util.Map;
import java.util.Locale;
import java.util.LinkedHashSet;
import java.util.Set;
import androidx.core.content.FileProvider;

public class ReplayCheckActivity extends Activity {

    private static final String RESULT_FILE = "gx_replay_check_result.txt";
    private static final String NET_TRACE_MARKER = "gx_net_trace.txt";
    private static final String CRC_EVERY_FRAME_MARKER = "gx_crc_every_frame.txt";
    private static final String PREFS = "replay_check";
    private static final String PREF_CRC_EVERY_FRAME = "crc_every_frame";
    private static final String PREF_TRACE_BY_CHECK = "net_trace_by_check";
    private static final int REQUEST_IMPORT_REPLAY = 4107;

    private static final int MODE_RUN_THROUGH = 0;
    private static final int MODE_WATCH_FROM = 1;

    // GeneralsX @performance Android port 18/10/2026 Undo what a check switched on, before an
    // ordinary game. The network trace a check turned on stayed on, and the every-frame checksum
    // marker stayed in the game folder: every later skirmish took the world's checksum on every
    // frame and logged it, and a player saw the game crawl. Called by the launcher's Play; a
    // trace the player turned on in Diagnostics is left alone.
    static void clearCheckMarkers(Context context) {
        String gamePath = SetupActivity.getSavedGamePath(context, SetupActivity.GAME_ZERO_HOUR);
        if (gamePath == null) {
            return;
        }
        new File(gamePath, CRC_EVERY_FRAME_MARKER).delete();
        android.content.SharedPreferences prefs = context.getSharedPreferences(PREFS, MODE_PRIVATE);
        if (prefs.getBoolean(PREF_TRACE_BY_CHECK, false)) {
            new File(gamePath, NET_TRACE_MARKER).delete();
            prefs.edit().remove(PREF_TRACE_BY_CHECK).apply();
        }
    }

    static boolean traceTurnedOnByCheck(Context context) {
        return context.getSharedPreferences(PREFS, MODE_PRIVATE).getBoolean(PREF_TRACE_BY_CHECK, false);
    }

    private int mode = MODE_RUN_THROUGH;
    private TextView resultText;
    private EditText frameInput;
    private LinearLayout frameRow;
    private LinearLayout replayList;
    private EditText searchInput;
    private boolean newestFirst = true;
    private File[] replayFiles = new File[0];
    private LinearLayout selectionButtons;
    private com.google.android.material.button.MaterialButton selectionDeleteButton;
    private final Set<String> selectedReplays = new LinkedHashSet<>();
    private boolean selectionMode;
    private Intent pendingLaunch;
    private com.google.android.material.materialswitch.MaterialSwitch crcEveryFrameSwitch;

    @Override
    protected void attachBaseContext(android.content.Context newBase) {
        super.attachBaseContext(LocaleHelper.wrap(newBase));
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        // GeneralsX @feature Android port 18/10/2026 The launcher's appearance (ThemeHelper).
        ThemeHelper.apply(this);
        super.onCreate(savedInstanceState);
        ThemeHelper.applyBars(this);
        setTitle(R.string.replaycheck_title);

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(UiKit.color(this, R.color.gzh_background));
        UiKit.appBar(root, getString(R.string.setup_window_title),
            getString(R.string.replaycheck_title), R.drawable.ic_gzh_refresh,
            getString(R.string.replaycheck_refresh), this::refresh);

        LinearLayout page = UiKit.scrollingPage(root);

        LinearLayout resultCard = UiKit.card(page);
        UiKit.sectionHeader(resultCard, R.drawable.ic_gzh_check,
            getString(R.string.replaycheck_last_result), false);
        resultText = UiKit.body(resultCard, "");
        resultText.setTextIsSelectable(true);
        UiKit.button(resultCard, UiKit.BTN_TONAL, R.drawable.ic_gzh_doc,
            getString(R.string.setup_button_view_logs),
            () -> startActivity(new Intent(this, LogViewerActivity.class)));

        LinearLayout modeCard = UiKit.card(page);
        UiKit.sectionHeader(modeCard, R.drawable.ic_gzh_sliders,
            getString(R.string.replaycheck_mode), false);
        UiKit.segmented(modeCard, new CharSequence[] {
                getString(R.string.replaycheck_mode_run),
                getString(R.string.replaycheck_mode_watch)
            }, mode, index -> {
                mode = index;
                updateModeUi();
            });
        UiKit.supporting(modeCard, getString(R.string.replaycheck_mode_help));
        frameRow = new LinearLayout(this);
        frameRow.setOrientation(LinearLayout.VERTICAL);
        modeCard.addView(frameRow);
        UiKit.caption(frameRow, getString(R.string.replaycheck_frame_label));
        frameInput = new EditText(this);
        frameInput.setInputType(InputType.TYPE_CLASS_NUMBER);
        frameInput.setHint("3400");
        frameRow.addView(frameInput);
        crcEveryFrameSwitch = UiKit.switchRow(modeCard, getString(R.string.replaycheck_crc_every_frame),
            getString(R.string.replaycheck_crc_every_frame_help));
        // Kept across launches: this screen can be recreated while the game runs.
        crcEveryFrameSwitch.setChecked(getSharedPreferences(PREFS, MODE_PRIVATE)
            .getBoolean(PREF_CRC_EVERY_FRAME, false));
        crcEveryFrameSwitch.setOnCheckedChangeListener((button, checked) ->
            getSharedPreferences(PREFS, MODE_PRIVATE).edit().putBoolean(PREF_CRC_EVERY_FRAME, checked).apply());

        LinearLayout listCard = UiKit.card(page);
        UiKit.sectionHeader(listCard, R.drawable.ic_gzh_play,
            getString(R.string.replaycheck_pick), false);
        UiKit.supporting(listCard, getString(R.string.replay_library_scope));
        searchInput = new EditText(this);
        searchInput.setSingleLine(true);
        searchInput.setHint(R.string.mods_search_hint);
        listCard.addView(searchInput, new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        LinearLayout replayButtons = UiKit.buttonRow(listCard);
        com.google.android.material.button.MaterialButton importButton = UiKit.button(
            replayButtons, UiKit.BTN_PRIMARY, R.drawable.ic_gzh_folder,
            getString(R.string.replay_library_import), this::pickReplay);
        UiKit.share(importButton, true);
        com.google.android.material.button.MaterialButton sortButton = UiKit.button(
            replayButtons, UiKit.BTN_OUTLINE, R.drawable.ic_gzh_refresh,
            getString(R.string.replay_library_sort), () -> {
                newestFirst = !newestFirst;
                refresh();
            });
        UiKit.share(sortButton, false);
        selectionButtons = UiKit.buttonRow(listCard);
        selectionButtons.setVisibility(View.GONE);
        selectionDeleteButton = UiKit.button(selectionButtons, UiKit.BTN_DANGER,
            R.drawable.ic_gzh_trash, getString(R.string.replay_library_delete_selected, 0),
            this::confirmDeleteSelected);
        UiKit.share(selectionDeleteButton, true);
        com.google.android.material.button.MaterialButton cancelSelectionButton = UiKit.button(
            selectionButtons, UiKit.BTN_OUTLINE, 0, getString(R.string.common_cancel), () -> {
                selectionMode = false;
                selectedReplays.clear();
                renderReplays();
            });
        UiKit.share(cancelSelectionButton, false);
        replayList = new LinearLayout(this);
        replayList.setOrientation(LinearLayout.VERTICAL);
        listCard.addView(replayList);
        searchInput.addTextChangedListener(new android.text.TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) {
                renderReplays();
            }
            @Override public void afterTextChanged(android.text.Editable e) {}
        });

        setContentView(root);
        InsetUtil.applySafeInsets(root);
        updateModeUi();
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (pendingLaunch == null) {
            setRequestedOrientation(android.content.pm.ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED);
        }
        refresh();
    }

    private void updateModeUi() {
        frameRow.setVisibility(mode == MODE_WATCH_FROM ? android.view.View.VISIBLE : android.view.View.GONE);
    }

    private File replayDirectory() {
        return new File(DataPackInstaller.userDataDir(), "Replays");
    }

    private void refresh() {
        resultText.setText(describeLastResult());
        if (!SetupActivity.hasStorageAccess(this)) {
            replayFiles = new File[0];
            selectedReplays.clear();
            selectionMode = false;
            replayList.removeAllViews();
            UiKit.supporting(replayList, getString(R.string.setup_toast_grant_all_files));
            updateSelectionActions();
            return;
        }
        File[] files = replayDirectory().listFiles((d, name) -> name.toLowerCase(Locale.ROOT).endsWith(".rep"));
        replayFiles = files == null ? new File[0] : files;
        Set<String> availableNames = new LinkedHashSet<>();
        for (File replay : replayFiles) availableNames.add(replay.getName());
        selectedReplays.retainAll(availableNames);
        Arrays.sort(replayFiles, (a, b) -> newestFirst
            ? Long.compare(b.lastModified(), a.lastModified())
            : a.getName().compareToIgnoreCase(b.getName()));
        renderReplays();
    }

    private void renderReplays() {
        if (replayList == null) return;
        replayList.removeAllViews();
        String query = searchInput == null ? "" : searchInput.getText().toString().trim().toLowerCase(Locale.ROOT);
        DateFormat fmt = DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT);
        int shown = 0;
        for (File f : replayFiles) {
            if (!f.getName().toLowerCase(Locale.ROOT).contains(query)) continue;
            if (shown++ > 0) UiKit.divider(replayList);
            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            int pad = UiKit.dim(this, R.dimen.gzh_item_gap);
            row.setPadding(pad, pad, pad, pad);
            CheckBox check = new CheckBox(this);
            check.setButtonTintList(UiKit.tint(this, R.color.gzh_primary));
            check.setVisibility(selectionMode ? View.VISIBLE : View.GONE);
            check.setChecked(selectedReplays.contains(f.getName()));
            check.setOnCheckedChangeListener((button, checked) -> {
                if (checked) selectedReplays.add(f.getName());
                else selectedReplays.remove(f.getName());
                updateSelectionActions();
            });
            row.addView(check);
            LinearLayout labels = new LinearLayout(this);
            labels.setOrientation(LinearLayout.VERTICAL);
            TextView title = UiKit.body(labels, f.getName());
            title.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
            UiKit.supporting(labels, fmt.format(new Date(f.lastModified())) + " · " + (f.length() / 1024) + " KB");
            row.addView(labels, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            row.setClickable(true);
            row.setFocusable(true);
            row.setOnClickListener(v -> {
                if (selectionMode) check.setChecked(!check.isChecked());
                else showReplayActions(f);
            });
            row.setOnLongClickListener(v -> {
                selectionMode = true;
                selectedReplays.add(f.getName());
                renderReplays();
                return true;
            });
            replayList.addView(row);
        }
        if (shown == 0) UiKit.supporting(replayList, query.isEmpty()
            ? getString(R.string.replaycheck_none, replayDirectory().getAbsolutePath())
            : getString(R.string.replay_library_search_empty));
        updateSelectionActions();
    }

    private void updateSelectionActions() {
        if (selectionButtons == null) return;
        selectionButtons.setVisibility(selectionMode ? View.VISIBLE : View.GONE);
        selectionDeleteButton.setText(getString(R.string.replay_library_delete_selected, selectedReplays.size()));
    }

    private void confirmDeleteSelected() {
        ArrayList<File> targets = new ArrayList<>();
        for (String name : selectedReplays) targets.add(new File(replayDirectory(), name));
        if (targets.isEmpty()) return;
        new AlertDialog.Builder(this).setTitle(getString(R.string.replay_library_delete_many_title, targets.size()))
            .setMessage(R.string.replay_library_delete_many_message)
            .setNegativeButton(R.string.common_cancel, null)
            .setPositiveButton(R.string.mods_delete_button, (dialog, which) -> {
                int failed = 0;
                for (File f : targets) if (f.exists() && !f.delete()) failed++;
                selectionMode = false;
                selectedReplays.clear();
                refresh();
                if (failed > 0) Toast.makeText(this, getString(R.string.replay_library_delete_failed, failed), Toast.LENGTH_LONG).show();
            }).show();
    }
    private void showReplayActions(File replay) {
        String[] actions = {getString(R.string.replay_library_play), getString(R.string.replay_library_check),
            getString(R.string.logviewer_button_share), getString(R.string.replay_library_rename),
            getString(R.string.mods_delete_button)};
        new AlertDialog.Builder(this).setTitle(replay.getName()).setItems(actions, (d, which) -> {
            if (which == 0) playNormally(replay);
            else if (which == 1) launch(replay);
            else if (which == 2) shareReplay(replay);
            else if (which == 3) renameReplay(replay);
            else confirmDelete(replay);
        }).show();
    }

    private void pickReplay() {
        if (!SetupActivity.hasStorageAccess(this)) {
            Toast.makeText(this, R.string.setup_toast_grant_all_files, Toast.LENGTH_LONG).show();
            SetupActivity.requestStorageAccess(this);
            return;
        }
        Intent pick = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        pick.setType("*/*");
        pick.addCategory(Intent.CATEGORY_OPENABLE);
        startActivityForResult(pick, REQUEST_IMPORT_REPLAY);
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode != REQUEST_IMPORT_REPLAY || resultCode != RESULT_OK || data == null || data.getData() == null) return;
        Uri uri = data.getData();
        String name = "replay.rep";
        try (android.database.Cursor c = getContentResolver().query(uri, new String[] {android.provider.OpenableColumns.DISPLAY_NAME}, null, null, null)) {
            if (c != null && c.moveToFirst()) {
                int col = c.getColumnIndex(android.provider.OpenableColumns.DISPLAY_NAME);
                if (col >= 0 && c.getString(col) != null) name = new File(c.getString(col)).getName();
            }
        } catch (RuntimeException ignored) {}
        if (!name.toLowerCase(Locale.ROOT).endsWith(".rep")) {
            Toast.makeText(this, R.string.replay_library_import_bad_type, Toast.LENGTH_LONG).show();
            return;
        }
        File dir = replayDirectory();
        if (!dir.exists() && !dir.mkdirs()) {
            Toast.makeText(this, R.string.replay_library_import_folder_failed, Toast.LENGTH_LONG).show();
            return;
        }
        try {
            String incomingHash = sha256(uri);
            File[] existingFiles = dir.listFiles((d, n) -> n.toLowerCase(Locale.ROOT).endsWith(".rep"));
            if (existingFiles != null) {
                for (File existing : existingFiles) {
                    if (incomingHash.equals(sha256(existing))) {
                        Toast.makeText(this, getString(R.string.replay_library_duplicate, existing.getName()),
                            Toast.LENGTH_LONG).show();
                        return;
                    }
                }
            }
        } catch (Exception e) {
            Toast.makeText(this, getString(R.string.replay_library_duplicate_check_failed, e.getMessage()),
                Toast.LENGTH_LONG).show();
            return;
        }
        String base = name.substring(0, name.length() - 4);
        File dest = new File(dir, name);
        int suffix = 2;
        while (dest.exists()) dest = new File(dir, base + " (" + suffix++ + ").rep");
        try (InputStream in = getContentResolver().openInputStream(uri); OutputStream out = new java.io.FileOutputStream(dest)) {
            if (in == null) throw new IOException("Unable to read selected file");
            byte[] buffer = new byte[65536];
            int n;
            while ((n = in.read(buffer)) != -1) out.write(buffer, 0, n);
            refresh();
            Toast.makeText(this, R.string.replay_library_imported, Toast.LENGTH_SHORT).show();
        } catch (IOException | RuntimeException e) {
            dest.delete();
            Toast.makeText(this, getString(R.string.replay_library_import_failed, e.getMessage()), Toast.LENGTH_LONG).show();
        }
    }

    private String sha256(Uri uri) throws Exception {
        java.security.MessageDigest digest = java.security.MessageDigest.getInstance("SHA-256");
        try (InputStream in = getContentResolver().openInputStream(uri)) {
            if (in == null) throw new IOException("Unable to read replay");
            byte[] buffer = new byte[65536];
            int n;
            while ((n = in.read(buffer)) != -1) digest.update(buffer, 0, n);
        }
        return toHex(digest.digest());
    }

    private String sha256(File file) throws Exception {
        java.security.MessageDigest digest = java.security.MessageDigest.getInstance("SHA-256");
        try (InputStream in = new java.io.FileInputStream(file)) {
            byte[] buffer = new byte[65536];
            int n;
            while ((n = in.read(buffer)) != -1) digest.update(buffer, 0, n);
        }
        return toHex(digest.digest());
    }

    private static String toHex(byte[] bytes) {
        StringBuilder out = new StringBuilder(bytes.length * 2);
        for (byte value : bytes) out.append(String.format(Locale.ROOT, "%02x", value & 0xff));
        return out.toString();
    }

    private void shareReplay(File replay) {
        try {
            // Replays live in shared /Generals data, outside FileProvider's intentionally
            // narrow roots. Share a temporary copy from cache instead of exposing that tree.
            File shareDir = new File(getCacheDir(), "shared-replays");
            if (!shareDir.exists() && !shareDir.mkdirs()) throw new IOException("Could not create share cache");
            File sharedCopy = new File(shareDir, replay.getName());
            try (InputStream in = new java.io.FileInputStream(replay);
                 OutputStream out = new java.io.FileOutputStream(sharedCopy, false)) {
                byte[] buffer = new byte[65536];
                int n;
                while ((n = in.read(buffer)) != -1) out.write(buffer, 0, n);
            }
            Uri uri = FileProvider.getUriForFile(this, getPackageName() + ".fileprovider", sharedCopy);
            Intent share = new Intent(Intent.ACTION_SEND);
            share.setType("application/octet-stream");
            share.putExtra(Intent.EXTRA_STREAM, uri);
            share.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            startActivity(Intent.createChooser(share, getString(R.string.logviewer_share_chooser_title)));
        } catch (IOException | RuntimeException e) {
            Toast.makeText(this, getString(R.string.replay_library_share_failed, e.getMessage()), Toast.LENGTH_LONG).show();
        }
    }

    private void renameReplay(File replay) {
        EditText input = new EditText(this);
        input.setSingleLine(true);
        input.setText(replay.getName().substring(0, replay.getName().length() - 4));
        new AlertDialog.Builder(this).setTitle(R.string.replay_library_rename_title).setView(input)
            .setNegativeButton(R.string.common_cancel, null)
            .setPositiveButton(android.R.string.ok, (d, which) -> {
                String name = new File(input.getText().toString().trim()).getName();
                if (name.isEmpty()) return;
                if (!name.toLowerCase(Locale.ROOT).endsWith(".rep")) name += ".rep";
                File target = new File(replay.getParentFile(), name);
                if (target.exists()) {
                    Toast.makeText(this, R.string.replay_library_rename_exists, Toast.LENGTH_LONG).show();
                    return;
                }
                if (!replay.renameTo(target)) Toast.makeText(this, R.string.replay_library_rename_failed, Toast.LENGTH_LONG).show();
                refresh();
            }).show();
    }

    private void confirmDelete(File replay) {
        new AlertDialog.Builder(this).setTitle(R.string.replay_library_delete_title)
            .setMessage(getString(R.string.replay_library_delete_message, replay.getName()))
            .setNegativeButton(R.string.common_cancel, null)
            .setPositiveButton(R.string.mods_delete_button, (d, which) -> {
                if (!replay.delete()) Toast.makeText(this, getString(R.string.replay_library_delete_failed, 1), Toast.LENGTH_LONG).show();
                refresh();
            }).show();
    }
    private String describeLastResult() {
        File f = new File(DataPackInstaller.userDataDir(), RESULT_FILE);
        if (!f.isFile()) {
            return getString(R.string.replaycheck_no_result);
        }
        Map<String, String> kv = new HashMap<>();
        try (BufferedReader r = new BufferedReader(new FileReader(f))) {
            String line;
            while ((line = r.readLine()) != null) {
                int eq = line.indexOf('=');
                if (eq > 0) {
                    kv.put(line.substring(0, eq), line.substring(eq + 1));
                }
            }
        } catch (IOException e) {
            return getString(R.string.replaycheck_no_result);
        }
        String replay = kv.getOrDefault("replay", "?");
        String frames = kv.getOrDefault("frames", "?");
        String checkpoints = kv.getOrDefault("checkpoints", "0");
        String matched = kv.getOrDefault("matched", "0");
        String seconds = kv.getOrDefault("seconds", "?");
        String first = kv.getOrDefault("first_mismatch", "0");
        String lastOk = kv.getOrDefault("last_matched", "0");
        if (!"0".equals(first)) {
            return getString(R.string.replaycheck_result_mismatch, replay, first, lastOk,
                matched, checkpoints, frames, seconds);
        }
        return getString(R.string.replaycheck_result_match, replay, matched, checkpoints, frames, seconds);
    }

    private boolean ensureReplayGameSelected() {
        if (SetupActivity.GAME_ZERO_HOUR.equals(SetupActivity.getSelectedGame(this))) return true;
        Toast.makeText(this, R.string.replay_library_scope, Toast.LENGTH_LONG).show();
        return false;
    }

    private void playNormally(File replay) {
        if (!ensureReplayGameSelected()) return;
        // Ordinary playback must not inherit the checksum screen's auto-quit or trace markers.
        clearCheckMarkers(this);
        Intent intent = new Intent(this, GeneralsZHActivity.class);
        intent.putExtra(GeneralsZHActivity.EXTRA_REPLAY, replay.getName());
        startReplayIntent(intent);
    }

    private void startReplayIntent(Intent intent) {
        // Rotate first, so the engine's window-size probe never sees portrait.
        if (getResources().getConfiguration().orientation == Configuration.ORIENTATION_LANDSCAPE) {
            startActivity(intent);
            return;
        }
        pendingLaunch = intent;
        setRequestedOrientation(android.content.pm.ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE);
    }

    private void launch(File replay) {
        if (!ensureReplayGameSelected()) return;
        String gamePath = SetupActivity.getSavedGamePath(this, SetupActivity.GAME_ZERO_HOUR);
        if (gamePath == null) {
            Toast.makeText(this, R.string.replaycheck_no_game_folder, Toast.LENGTH_LONG).show();
            return;
        }

        int fastTo = -1;
        boolean autoQuit = true;
        if (mode == MODE_WATCH_FROM) {
            autoQuit = false;
            try {
                fastTo = Integer.parseInt(frameInput.getText().toString().trim());
            } catch (NumberFormatException e) {
                fastTo = 0;
            }
            if (fastTo <= 0) {
                Toast.makeText(this, R.string.replaycheck_need_frame, Toast.LENGTH_LONG).show();
                return;
            }
        }

        // The comparison and all of its diagnostics print only with the network trace on.
        File marker = new File(gamePath, NET_TRACE_MARKER);
        if (!marker.isFile()) {
            try {
                marker.createNewFile();
                getSharedPreferences(PREFS, MODE_PRIVATE).edit().putBoolean(PREF_TRACE_BY_CHECK, true).apply();
                Toast.makeText(this, R.string.replaycheck_trace_enabled, Toast.LENGTH_SHORT).show();
            } catch (IOException ignored) {
                Toast.makeText(this, R.string.replaycheck_trace_failed, Toast.LENGTH_LONG).show();
            }
        }
        // The engine also reads this marker, in case the launch argument is lost.
        boolean everyFrame = crcEveryFrameSwitch != null && crcEveryFrameSwitch.isChecked();
        File everyFrameMarker = new File(gamePath, CRC_EVERY_FRAME_MARKER);
        if (everyFrame) {
            try {
                everyFrameMarker.createNewFile();
            } catch (IOException e) {
                Toast.makeText(this, R.string.replaycheck_trace_failed, Toast.LENGTH_LONG).show();
            }
        } else {
            everyFrameMarker.delete();
        }

        // A stale result must not be mistaken for this run's.
        new File(DataPackInstaller.userDataDir(), RESULT_FILE).delete();

        Intent intent = new Intent(this, GeneralsZHActivity.class);
        intent.putExtra(GeneralsZHActivity.EXTRA_REPLAY, replay.getName());
        intent.putExtra(GeneralsZHActivity.EXTRA_FAST_TO, fastTo);
        intent.putExtra(GeneralsZHActivity.EXTRA_AUTO_QUIT, autoQuit);
        intent.putExtra(GeneralsZHActivity.EXTRA_CRC_EVERY_FRAME, everyFrame);

        startReplayIntent(intent);
    }

    @Override
    public void onConfigurationChanged(Configuration newConfig) {
        super.onConfigurationChanged(newConfig);
        if (pendingLaunch != null && newConfig.orientation == Configuration.ORIENTATION_LANDSCAPE) {
            Intent intent = pendingLaunch;
            pendingLaunch = null;
            startActivity(intent);
        }
    }
}
