package com.generalsx.zerohour;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.net.URI;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/** Public listings only. A MOBSIK invitation is never a Rooms relay address. */
final class RoomDirectory {
    static final String SITE = "https://multiplayer.androidapplications.store/games/generals-zero-hour/";
    static final String DIRECTORY = "https://multiplayer.androidapplications.store/generals-api/v1/rooms";

    static String invitation(String raw) {
        String code = raw.trim();
        if (code.contains("://")) {
            try {
                URI uri = URI.create(code);
                if ("generalsmobsik".equalsIgnoreCase(uri.getScheme())
                        && "room".equalsIgnoreCase(uri.getHost()) && uri.getPath().startsWith("/")) {
                    code = uri.getPath().substring(1);
                } else if ("https".equalsIgnoreCase(uri.getScheme())
                        && "multiplayer.androidapplications.store".equalsIgnoreCase(uri.getHost())
                        && uri.getFragment() != null && uri.getFragment().startsWith("room=")) {
                    code = uri.getFragment().substring(5);
                } else return null;
            } catch (IllegalArgumentException e) {
                return null;
            }
        }
        code = code.replace(" ", "").replace("-", "").toUpperCase(Locale.ROOT);
        return code.matches("[A-F0-9]{16}") ? SITE + "#room=" + code : null;
    }

    final String code, title, detail;
    final boolean password;

    private RoomDirectory(JSONObject room, boolean web) throws JSONException {
        code = room.getString("code");
        if (!(web ? code.matches("[0-9a-fA-F]{16}") : code.matches("[A-Z2-9]{6}"))) {
            throw new JSONException("Invalid room code");
        }
        String label = room.optString("title", "").trim();
        title = label.isEmpty() ? code : label.substring(0, Math.min(80, label.length()));
        password = room.optBoolean(web ? "passwordRequired" : "password");
        int capacity = room.getInt("capacity");
        int count = web ? room.getJSONArray("members").length() : room.getInt("members");
        if (capacity < 2 || capacity > 8 || count < 0 || count > capacity) {
            throw new JSONException("Invalid room size");
        }
        JSONObject settings = room.optJSONObject("matchSettings");
        JSONObject map = settings == null ? null : settings.optJSONObject("map");
        String name = map == null ? "" : map.optString("title", "");
        detail = (password ? "🔒 " : "") + count + " / " + capacity
            + (name.isEmpty() ? "" : " · " + name.substring(0, Math.min(name.length(), 80)));
    }

    static List<RoomDirectory> parse(String json, String compat) throws JSONException {
        JSONArray rooms = new JSONObject(json).getJSONArray("rooms");
        List<RoomDirectory> result = new ArrayList<>();
        for (int i = 0; i < rooms.length() && result.size() < 80; i++) {
            JSONObject room = rooms.optJSONObject(i);
            if (room == null || room.optBoolean("locked")) continue;
            if (compat != null && !compat.equals(room.optString("compat"))) continue;
            try {
                result.add(new RoomDirectory(room, compat == null));
            } catch (JSONException ignored) {
                // A malformed listing should not hide the rest of the directory.
            }
        }
        return result;
    }
}
