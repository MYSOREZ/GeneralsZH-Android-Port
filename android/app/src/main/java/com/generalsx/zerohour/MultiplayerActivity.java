package com.generalsx.zerohour;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.os.Bundle;
import android.widget.LinearLayout;

/** One catalog. Each service owns its connection UI and protocol. */
public final class MultiplayerActivity extends Activity {
    static final int LOCAL_GAME = RESULT_FIRST_USER;
    private static final int RELAY = 1;
    private RoomBrowser browser;

    @Override protected void attachBaseContext(Context base) {
        super.attachBaseContext(LocaleHelper.wrap(base));
    }

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        setTitle(R.string.setup_card_online);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(UiKit.color(this, R.color.gzh_background));
        UiKit.appBar(root, getString(R.string.setup_window_title), getTitle().toString(), 0, null, null);
        LinearLayout host = new LinearLayout(this);
        root.addView(host, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f));
        LinearLayout page = UiKit.scrollingPage(host);
        setContentView(root);
        InsetUtil.applySafeInsets(root);
        browser = new RoomBrowser(this, page, getSharedPreferences("rooms", MODE_PRIVATE));
    }

    void openRelay(String url) {
        Intent intent = new Intent(this, RoomActivity.class);
        if (url != null) intent.putExtra(RoomActivity.SERVER, url);
        startActivityForResult(intent, RELAY);
    }

    void openService(NetworkService service) {
        switch (service) {
            case ONLINE:
                startActivity(new Intent(this, GeneralsOnlineActivity.class));
                break;
            case MOBSIK:
                startActivity(new Intent(this, RoomActivity.class).putExtra(RoomActivity.WEB, true));
                break;
            case LAN:
                setResult(LOCAL_GAME);
                finish();
                break;
        }
    }

    @Override protected void onActivityResult(int request, int result, Intent data) {
        super.onActivityResult(request, result, data);
        if (request == RELAY && result == RESULT_OK) {
            setResult(RESULT_OK);
            finish();
        }
    }

    @Override protected void onResume() {
        super.onResume();
        if (!isFinishing()) browser.refresh();
    }

    @Override protected void onDestroy() {
        if (browser != null) browser.close();
        super.onDestroy();
    }
}
