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

// GeneralsX @feature Android port 04/10/2026 Rooms: which servers exist and how close they are.
//
// Probe only the configured registry and the last server selected by the player.
// A relay cannot add arbitrary hosts to this phone's discovery queue.

package com.generalsx.zerohour;

import android.content.Context;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URI;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

final class RoomServers {
    static final String DEFAULT_REGISTRY =
        "https://raw.githubusercontent.com/MYSOREZ/Generals-Servers/main/servers.json";
    private static final String PREFS = "rooms";

    private static final int MAX_CANDIDATES = 80;

    static final class Server {
        final String url;
        final boolean mine;
        String name = "";
        boolean alive;
        boolean incompatible;
        long pingMs;
        int rooms;
        int players;

        Server(String url, boolean mine) {
            this.url = url;
            this.mine = mine;
        }
    }

    private RoomServers() {
    }

    /** wss://host[:port]/ws in one spelling, or null. */
    static String normalize(String raw) {
        if (raw == null) {
            return null;
        }
        String s = raw.trim();
        if (s.isEmpty()) {
            return null;
        }
        if (!s.contains("://")) {
            s = "wss://" + s;
        }
        try {
            URI u = new URI(s);
            String scheme = u.getScheme() == null ? "" : u.getScheme().toLowerCase(Locale.ROOT);
            if (!scheme.equals("wss") || u.getHost() == null || u.getUserInfo() != null
                    || u.getQuery() != null || u.getFragment() != null || u.getPort() == 0
                    || u.getPort() > 65535 || !u.getRawPath().matches("/?|/ws/?")) {
                return null;
            }
            boolean defaultPort = u.getPort() == -1 || (scheme.equals("wss") && u.getPort() == 443);
            return scheme + "://" + u.getHost().toLowerCase(Locale.ROOT)
                + (defaultPort ? "" : ":" + u.getPort()) + "/ws";
        } catch (Exception e) {
            return null;
        }
    }

    static String httpBase(String wsUrl) {
        return wsUrl.replaceFirst("^ws", "http").replaceAll("/ws$", "");
    }

    /** Blocking: reads the list, asks the servers, and returns them, reachable ones first by ping. */
    static List<Server> load(Context ctx) {
        String last = normalize(ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString("server", ""));
        Set<String> candidates = new LinkedHashSet<>();
        if (last != null) candidates.add(last);
        String registry = UpdateManager.remoteConfig(ctx, "rooms_registry", DEFAULT_REGISTRY);
        try {
            JSONArray list = new JSONObject(get(registry, 10000)).optJSONArray("servers");
            for (int i = 0; list != null && i < list.length() && candidates.size() < MAX_CANDIDATES; i++) {
                String n = normalize(list.getJSONObject(i).optString("url"));
                if (n != null) {
                    candidates.add(n);
                }
            }
        } catch (Exception e) {
            // Offline or GitHub unreachable: the player's own servers are still worth showing.
        }

        ExecutorService pool = Executors.newFixedThreadPool(8);
        try {
            List<Server> servers = new ArrayList<>();
            List<Future<?>> checks = new ArrayList<>();
            for (String c : candidates) {
                final Server s = new Server(c, c.equals(last));
                servers.add(s);
                checks.add(pool.submit(() -> health(s)));
            }
            for (Future<?> f : checks) {
                try {
                    f.get(12, TimeUnit.SECONDS);
                } catch (Exception e) {
                    // Counted as not answering.
                }
            }
            List<Server> shown = new ArrayList<>();
            for (Server s : servers) {
                if (s.alive || s.mine) {
                    shown.add(s);
                }
            }
            Collections.sort(shown, (a, b) -> a.alive != b.alive ? (a.alive ? -1 : 1) : Long.compare(a.pingMs, b.pingMs));
            return shown;
        } finally {
            pool.shutdownNow();
        }
    }

    static void health(Server s) {
        long t0 = System.nanoTime();
        try {
            JSONObject h = new JSONObject(get(httpBase(s.url) + "/health", 6000));
            if (h.optInt("protocol") != RoomSession.PROTOCOL) {
                s.incompatible = true;
                return;
            }
            s.pingMs = (System.nanoTime() - t0) / 1_000_000;
            s.name = h.optString("name", "");
            s.rooms = h.optInt("rooms");
            s.players = h.optInt("players");
            s.alive = true;
        } catch (Exception e) {
            s.alive = false;
        }
    }

    static String get(String url, int timeoutMs) throws java.io.IOException {
        HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
        c.setConnectTimeout(timeoutMs);
        c.setReadTimeout(timeoutMs);
        c.setInstanceFollowRedirects(false);
        try (InputStream in = c.getInputStream()) {
            ByteArrayOutputStream body = new ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) > 0 && body.size() < (1 << 20)) {
                body.write(buf, 0, n);
            }
            return body.toString(StandardCharsets.UTF_8.name());
        } finally {
            c.disconnect();
        }
    }
}
