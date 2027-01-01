package com.generalsx.zerohour;

import android.content.Context;

/** Local identifiers are distinct from relay URLs, including in the shared favorites set. */
enum NetworkService {
    MOBSIK("service:mobsik", "MOBSIK Play", "platform_mobsik"),
    ONLINE("service:go", "Generals Online", "platform_go"),
    LAN("service:lan", "LAN", null);

    final String key, title;
    private final String flag;

    NetworkService(String key, String title, String flag) {
        this.key = key;
        this.title = title;
        this.flag = flag;
    }

    boolean available(Context context) {
        return flag == null || (!SetupActivity.isGeneralsSelected(context)
            && UpdateManager.featureEnabled(context, flag, true));
    }

    String detail(Context context) {
        if (this == MOBSIK) return context.getString(R.string.mob_web);
        if (this == LAN) return context.getString(R.string.rooms_launch_hint);
        String user = GeneralsOnlineActivity.getSignedInDisplayName(context);
        String status = user == null ? context.getString(R.string.setup_online_signed_out)
            : context.getString(R.string.setup_online_signed_in, user);
        if (UpdateManager.featureEnabled(context, "pc_crossplay", false)) {
            status += "\n" + context.getString(R.string.setup_online_anticheat_note);
        }
        return status;
    }
}
