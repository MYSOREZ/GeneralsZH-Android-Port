package com.generalsx.zerohour;

import android.content.Context;

/** A snapshot of the trusted HTTPS endpoints for the shipped login protocol. */
final class LegacyOnlineEndpoints {
    static final String DEFAULT_API_HOST = "api.playgenerals.online";
    static final String MIRROR_API_HOST = "api-ru.playgenerals.online";
    static final String BROWSER_HOST = "www.playgenerals.online";
    static final String BROWSER_BASE = "https://" + BROWSER_HOST;
    private static final String LEGACY_PATH = "/env/prod/contract/1/";

    final String primaryHost;
    final String alternateHost;

    LegacyOnlineEndpoints(String preferredHost) {
        boolean preferMirror = MIRROR_API_HOST.equals(preferredHost);
        primaryHost = preferMirror ? MIRROR_API_HOST : DEFAULT_API_HOST;
        alternateHost = preferMirror ? DEFAULT_API_HOST : MIRROR_API_HOST;
    }

    static LegacyOnlineEndpoints load(Context ctx) {
        return new LegacyOnlineEndpoints(UpdateManager.signedConfig(ctx,
            "online_legacy_primary_host", DEFAULT_API_HOST));
    }

    String primaryBase() {
        return "https://" + primaryHost + LEGACY_PATH;
    }

    String alternateBase() {
        return "https://" + alternateHost + LEGACY_PATH;
    }

    LegacyOnlineEndpoints reversed() {
        return new LegacyOnlineEndpoints(alternateHost);
    }
}
