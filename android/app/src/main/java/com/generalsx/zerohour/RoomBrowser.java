package com.generalsx.zerohour;

import android.content.SharedPreferences;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.Gravity;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.Consumer;

/** Server bookmarks stay on the device. Only the Internet tab downloads the registry. */
final class RoomBrowser {
    private static final int INTERNET = 0, PRIVATE = 1, FAVORITES = 2;
    private static final String[] KEYS = {"public_cache", "private_servers", "favorites"};
    private final RoomActivity host;
    private final SharedPreferences prefs;
    private final Consumer<String> select;
    private final EditText search;
    private final LinearLayout rows;
    private final TextView status;
    private final Map<String, RoomServers.Server> servers = new LinkedHashMap<>();
    private final ExecutorService workers = Executors.newFixedThreadPool(8);
    private final Runnable redraw = this::render;
    private volatile int generation;
    private boolean loading, failed;
    private int tab;

    RoomBrowser(RoomActivity host, LinearLayout page, SharedPreferences prefs, Consumer<String> select) {
        this.host = host;
        this.prefs = prefs;
        this.select = select;
        tab = Math.max(0, Math.min(2, prefs.getInt("server_tab", INTERNET)));
        LinearLayout card = UiKit.card(page);
        UiKit.sectionHeader(card, R.drawable.ic_gzh_globe, host.getString(R.string.rooms_card_list), false);
        search = new EditText(host);
        UiKit.segmented(card, new String[]{host.getString(R.string.srv_public),
            host.getString(R.string.srv_private), host.getString(R.string.srv_stars)}, tab, i -> {
            if (tab == i) return;
            tab = i;
            prefs.edit().putInt("server_tab", i).apply();
            search.setText("");
            refresh();
        });
        search.setSingleLine(true);
        search.setHint(R.string.srv_search);
        card.addView(search);
        search.addTextChangedListener(new TextWatcher() {
            public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
            public void onTextChanged(CharSequence s, int start, int before, int count) {}
            public void afterTextChanged(Editable s) { render(); }
        });
        UiKit.button(card, UiKit.BTN_TONAL, R.drawable.ic_gzh_refresh,
            host.getString(R.string.rooms_list_refresh), this::refresh);
        UiKit.button(card, UiKit.BTN_OUTLINE, R.drawable.ic_gzh_globe,
            host.getString(R.string.srv_manual), () -> select.accept(null));
        status = UiKit.supporting(card, "");
        rows = new LinearLayout(host);
        rows.setOrientation(LinearLayout.VERTICAL);
        card.addView(rows);
        refresh();
    }


    void close() {
        generation++;
        rows.removeCallbacks(redraw);
        workers.shutdownNow();
    }

    private Set<String> entries(int category) {
        return new LinkedHashSet<>(prefs.getStringSet(KEYS[category], Collections.emptySet()));
    }

    boolean saved(String url) { return entries(PRIVATE).contains(url); }

    void togglePrivate(String url) {
        toggle(PRIVATE, url);
        if (tab == PRIVATE) refresh();
    }

    private void toggle(int category, String url) {
        Set<String> urls = entries(category);
        if (!urls.remove(url)) urls.add(url);
        prefs.edit().putStringSet(KEYS[category], urls).apply();
    }

    private void refresh() {
        int request = ++generation;
        failed = false;
        loading = tab == INTERNET;
        servers.clear();
        if (loading) fetchRegistry(request);
        for (String url : entries(tab)) add(url, request);
        render();
    }

    private void fetchRegistry(int request) {
        String registry = UpdateManager.remoteConfig(host, "rooms_registry", RoomServers.DEFAULT_REGISTRY);
        workers.execute(() -> {
            try {
                Set<String> urls = RoomServers.registry(RoomServers.get(registry, 8000));
                host.runOnUiThread(() -> {
                    if (generation != request) return;
                    prefs.edit().putStringSet(KEYS[INTERNET], urls).apply();
                    servers.keySet().retainAll(urls);
                    for (String url : urls) add(url, request);
                    loading = false;
                    render();
                });
            } catch (Exception e) {
                host.runOnUiThread(() -> {
                    if (generation != request) return;
                    loading = false;
                    failed = true;
                    render();
                });
            }
        });
    }

    private void add(String url, int request) {
        if (servers.containsKey(url) || !url.equals(RoomServers.normalize(url))) return;
        servers.put(url, new RoomServers.Server(url));
        workers.execute(() -> {
            if (generation != request) return;
            RoomServers.Server s = new RoomServers.Server(url);
            RoomServers.health(s);
            host.runOnUiThread(() -> {
                if (generation != request || !servers.containsKey(url)) return;
                servers.put(url, s);
                rows.removeCallbacks(redraw);
                rows.postDelayed(redraw, 100);
            });
        });
    }

    private void render() {
        rows.removeAllViews();
        Set<String> stars = entries(FAVORITES);
        java.util.List<RoomServers.Server> shown = RoomServers.filter(servers.values(), search.getText().toString());
        String summary = shown.size() + " / " + servers.size();
        if (failed) summary = host.getString(R.string.srv_offline);
        else if (loading) summary = host.getString(R.string.rooms_list_loading);
        else if (shown.isEmpty()) summary = host.getString(servers.isEmpty() && tab != FAVORITES
            ? R.string.srv_empty : R.string.srv_no_matches);
        status.setText(summary);
        for (RoomServers.Server s : shown) {
            boolean starred = stars.contains(s.url);
            String title = s.name.isEmpty() ? s.url : s.name;
            String detail = s.alive ? host.getString(R.string.rooms_list_detail, s.pingMs, s.rooms, s.players)
                : host.getString(!s.checked ? R.string.rooms_connecting :
                    s.incompatible ? R.string.rooms_error_version : R.string.rooms_list_down);
            UiKit.Row row = UiKit.listRow(rows, 0, title, detail + (s.name.isEmpty() ? "" : "\n" + s.url),
                () -> select.accept(s.url));
            TextView star = new TextView(host);
            star.setText(starred ? "★" : "☆");
            star.setTextSize(26);
            star.setGravity(Gravity.CENTER);
            star.setTextColor(UiKit.color(host, R.color.gzh_primary));
            star.setContentDescription(host.getString(R.string.srv_stars) + " · " + title);
            star.setSelected(starred);
            star.setOnClickListener(v -> {
                toggle(FAVORITES, s.url);
                if (tab == FAVORITES) servers.remove(s.url);
                render();
            });
            int size = UiKit.dp(host, 48);
            row.root.addView(star, 0, new LinearLayout.LayoutParams(size, size));
        }
    }
}
