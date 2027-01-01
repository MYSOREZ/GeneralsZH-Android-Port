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
import java.util.Locale;

/** Server bookmarks stay on the device. Only the Internet tab downloads the registry. */
final class RoomBrowser {
    private static final int INTERNET = 0, PRIVATE = 1, FAVORITES = 2;
    private static final String[] KEYS = {"public_cache", "private_servers", "favorites"};
    private final MultiplayerActivity host;
    private final SharedPreferences prefs;
    private final boolean relays;
    private final EditText search;
    private final LinearLayout rows;
    private final TextView status;
    private final Map<String, RoomServers.Server> servers = new LinkedHashMap<>();
    private final ExecutorService workers = Executors.newFixedThreadPool(8);
    private final Runnable redraw = this::render;
    private volatile int generation;
    private boolean loading, failed;
    private int tab;

    RoomBrowser(MultiplayerActivity host, LinearLayout page, SharedPreferences prefs) {
        this.host = host;
        this.prefs = prefs;
        relays = UpdateManager.featureEnabled(host, "platform_rooms", true);
        tab = Math.max(0, Math.min(2, prefs.getInt("catalog_tab", INTERNET)));
        LinearLayout card = UiKit.card(page);
        UiKit.sectionHeader(card, R.drawable.ic_gzh_globe, host.getString(R.string.rooms_card_list), false);
        search = new EditText(host);
        UiKit.segmented(card, new String[]{host.getString(R.string.srv_public),
            host.getString(R.string.srv_private), host.getString(R.string.srv_stars)}, tab, i -> {
            if (tab == i) return;
            tab = i;
            prefs.edit().putInt("catalog_tab", i).apply();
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
        if (relays) {
            UiKit.button(card, UiKit.BTN_OUTLINE, R.drawable.ic_gzh_globe,
                host.getString(R.string.srv_manual) + " · Rooms", () -> host.openRelay(null));
        }
        status = UiKit.supporting(card, "");
        rows = new LinearLayout(host);
        rows.setOrientation(LinearLayout.VERTICAL);
        card.addView(rows);
    }


    void close() {
        generation++;
        rows.removeCallbacks(redraw);
        workers.shutdownNow();
    }

    private Set<String> entries(int category) {
        return new LinkedHashSet<>(prefs.getStringSet(KEYS[category], Collections.emptySet()));
    }

    static boolean saved(SharedPreferences prefs, String url) {
        return prefs.getStringSet(KEYS[PRIVATE], Collections.emptySet()).contains(url);
    }

    static void togglePrivate(SharedPreferences prefs, String url) {
        toggle(prefs, PRIVATE, url);
    }

    private static void toggle(SharedPreferences prefs, int category, String url) {
        Set<String> urls = new LinkedHashSet<>(prefs.getStringSet(KEYS[category], Collections.emptySet()));
        if (!urls.remove(url)) urls.add(url);
        prefs.edit().putStringSet(KEYS[category], urls).apply();
    }

    void refresh() {
        int request = ++generation;
        failed = false;
        loading = relays && tab == INTERNET;
        servers.clear();
        if (loading) fetchRegistry(request);
        if (relays) for (String url : entries(tab)) add(url, request);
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
        String query = search.getText().toString().trim().toLowerCase(Locale.ROOT);
        int total = servers.size();
        if (tab != PRIVATE) {
            for (NetworkService service : NetworkService.values()) {
                if (tab == FAVORITES && !stars.contains(service.key)) continue;
                if (!service.available(host)) continue;
                total++;
                if (service.title.toLowerCase(Locale.ROOT).contains(query)
                        || service.key.substring("service:".length()).contains(query)) {
                    addRow(service.key, service.title, service.detail(host), stars.contains(service.key),
                        () -> host.openService(service));
                }
            }
        }
        for (RoomServers.Server s : RoomServers.filter(servers.values(), query)) {
            String title = s.name.isEmpty() ? s.url : s.name;
            String detail = s.alive ? host.getString(R.string.rooms_list_detail, s.pingMs, s.rooms, s.players)
                : host.getString(!s.checked ? R.string.rooms_connecting :
                    s.incompatible ? R.string.rooms_error_version : R.string.rooms_list_down);
            addRow(s.url, title, "Rooms · " + detail + (s.name.isEmpty() ? "" : "\n" + s.url),
                stars.contains(s.url), () -> host.openRelay(s.url));
        }
        String summary = rows.getChildCount() + " / " + total;
        if (failed) summary = host.getString(R.string.srv_offline);
        else if (loading) summary = host.getString(R.string.rooms_list_loading);
        else if (rows.getChildCount() == 0) summary = host.getString(total == 0 && tab == PRIVATE && relays
            ? R.string.srv_empty : R.string.srv_no_matches);
        status.setText(summary);
    }

    private void addRow(String id, String title, String detail, boolean starred, Runnable open) {
        UiKit.Row row = UiKit.listRow(rows, 0, title, detail, open);
        TextView star = new TextView(host);
        star.setText(starred ? "★" : "☆");
        star.setTextSize(26);
        star.setGravity(Gravity.CENTER);
        star.setTextColor(UiKit.color(host, R.color.gzh_primary));
        star.setContentDescription(host.getString(R.string.srv_stars) + " · " + title);
        star.setSelected(starred);
        star.setOnClickListener(v -> {
            toggle(prefs, FAVORITES, id);
            if (tab == FAVORITES) servers.remove(id);
            render();
        });
        int size = UiKit.dp(host, 48);
        row.root.addView(star, 0, new LinearLayout.LayoutParams(size, size));
    }
}
