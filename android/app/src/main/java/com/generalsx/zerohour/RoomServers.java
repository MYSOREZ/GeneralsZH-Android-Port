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
// The public registry receives no private addresses. Each list probes its own entries.

package com.generalsx.zerohour;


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

final class RoomServers {
    static final String DEFAULT_REGISTRY =
        "https://raw.githubusercontent.com/MYSOREZ/Generals-Servers/main/servers.json";
    static final int MAX_CANDIDATES = 80;

    static final class Server {
        final String url;
        boolean checked;
        String name = "";
        boolean alive;
        boolean incompatible;
        long pingMs;
        int rooms;
        int players;

        Server(String url) {
            this.url = url;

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

    static Set<String> registry(String json) throws org.json.JSONException {
        JSONArray list = new JSONObject(json).getJSONArray("servers");
        Set<String> urls = new LinkedHashSet<>();
        for (int i = 0; i < list.length() && urls.size() < MAX_CANDIDATES; i++) {
            JSONObject item = list.optJSONObject(i);
            String url = normalize(item == null ? list.optString(i) : item.optString("url"));
            if (url != null) urls.add(url);
        }
        return urls;
    }

    static List<Server> filter(Iterable<Server> servers, String query) {
        String q = query.trim().toLowerCase(Locale.ROOT);
        List<Server> result = new ArrayList<>();
        for (Server server : servers) {
            if (server.url.contains(q) || server.name.toLowerCase(Locale.ROOT).contains(q)) {
                result.add(server);
            }
        }
        Collections.sort(result, (a, b) -> {
            if (a.alive != b.alive) return a.alive ? -1 : 1;
            if (a.checked != b.checked) return a.checked ? 1 : -1;
            int byPing = Long.compare(a.pingMs, b.pingMs);
            return byPing != 0 ? byPing : a.url.compareTo(b.url);
        });
        return result;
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
        } finally {
            s.checked = true;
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
