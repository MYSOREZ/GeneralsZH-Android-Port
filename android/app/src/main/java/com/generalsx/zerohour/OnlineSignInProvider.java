package com.generalsx.zerohour;

import android.content.Context;
import android.net.Uri;

import org.json.JSONException;
import org.json.JSONObject;

/** The account screen opens a browser and polls an opaque sign-in attempt. */
interface OnlineSignInProvider {
    Attempt begin(Context ctx);

    interface Attempt {
        Uri browserUri();
        GeneralsOnlineSession.AuthResult poll(Context ctx);
    }
}

final class LegacyOnlineSignIn implements OnlineSignInProvider {
    @Override public Attempt begin(Context ctx) {
        LegacyOnlineEndpoints endpoints = LegacyOnlineEndpoints.load(ctx);
        StringBuilder errors = new StringBuilder();
        String code = GeneralsOnlineSession.fetchLoginCode(ctx, endpoints.primaryBase(), errors);
        if (code == null) {
            errors.append("; ");
            endpoints = endpoints.reversed();
            code = GeneralsOnlineSession.fetchLoginCode(ctx, endpoints.primaryBase(), errors);
        }
        GeneralsOnlineSession.lastNetworkErrorDetail = code == null ? errors.toString() : "";
        return code == null ? null : new LegacyAttempt(code, endpoints);
    }

    private static final class LegacyAttempt implements Attempt {
        private final String code;
        private final LegacyOnlineEndpoints endpoints;

        LegacyAttempt(String code, LegacyOnlineEndpoints endpoints) {
            this.code = code;
            this.endpoints = endpoints;
        }

        @Override public Uri browserUri() {
            return Uri.parse(LegacyOnlineEndpoints.BROWSER_BASE + "/login/").buildUpon()
                .appendQueryParameter("gamecode", code).build();
        }

        @Override public GeneralsOnlineSession.AuthResult poll(Context ctx) {
            JSONObject body = new JSONObject();
            try {
                body.put("code", code);
                body.put("client_id", GeneralsOnlineSession.clientId(ctx));
                body.put("machine_guid", NetworkDiagnostics.installId(ctx));
                body.put("mac_addr", NetworkDiagnostics.syntheticMac(ctx));
                body.put("vol_serial", NetworkDiagnostics.syntheticVolumeSerial(ctx));
                // The engine supplies the real executable and INI checksums at launch.
                body.put("exe_crc", 0);
                body.put("ini_crc", 0);
            } catch (JSONException e) {
                return null;
            }
            return GeneralsOnlineSession.postJson(ctx, endpoints, "CheckLogin", body, null);
        }
    }
}
