package cc.catsuki.nekoplay.lite;

import android.app.Activity;
import android.content.*;
import android.content.pm.PackageManager;
import android.os.*;
import android.webkit.*;
import org.json.JSONObject;

public final class Main extends Activity implements ServiceConnection {
    private WebView web;
    private Playback player;
    private boolean ready, visible;
    private String pendingLyric;
    private final Handler main = new Handler(Looper.getMainLooper());

    @Override
    public void onCreate(Bundle state) {
        super.onCreate(state);
        if (state != null) pendingLyric = state.getString("pendingLyric");
        web = new WebView(this);
        applyTheme(false, "dark");
        web.setFitsSystemWindows(true);
        if (Build.VERSION.SDK_INT >= 35) {
            web.setOnApplyWindowInsetsListener((v, insets) -> {
                android.graphics.Insets i = insets.getInsets(android.view.WindowInsets.Type.systemBars() |
                                                             android.view.WindowInsets.Type.displayCutout() |
                                                             android.view.WindowInsets.Type.ime());
                v.setPadding(i.left, i.top, i.right, i.bottom);
                return insets;
            });
        }
        WebSettings settings = web.getSettings();
        settings.setJavaScriptEnabled(true);
        settings.setAllowFileAccess(false); // android_asset remains available
        settings.setAllowContentAccess(false);
        settings.setBlockNetworkLoads(true);
        web.setWebViewClient(new WebViewClient() {
            @Override
            public boolean shouldOverrideUrlLoading(WebView v, String url) {
                return true;
            }
            @Override
            public boolean shouldOverrideUrlLoading(WebView v, WebResourceRequest req) {
                return true;
            }
        });
        web.addJavascriptInterface(new Bridge(), "Neko");
        setContentView(web);
        bindService(new Intent(this, Playback.class), this, BIND_AUTO_CREATE);
        web.loadUrl("file:///android_asset/index.html");
    }
    public final class Bridge {
        @JavascriptInterface
        public void post(String json) {
            main.post(() -> {
                if (web == null) return;
                try {
                    JSONObject cmd = new JSONObject(json);
                    String a = cmd.getString("action");
                    if ("ready".equals(a)) {
                        ready = true;
                        attach();
                    } else if ("scan".equals(a))
                        scan(true);
                    else if ("importLyrics".equals(a) && player != null) {
                        pendingLyric = cmd.optString("id");
                        Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT)
                                            .setType("*/*")
                                            .addCategory(Intent.CATEGORY_OPENABLE);
                        try {
                            startActivityForResult(intent, 21);
                        } catch (ActivityNotFoundException ex) {
                            player.message("找不到系统文件选择器");
                        }
                    } else if ("minimize".equals(a))
                        moveTaskToBack(true);
                    else if ("theme".equals(a))
                        applyTheme(cmd.optBoolean("light"), cmd.optString("theme", "dark"));
                    else if (player != null)
                        player.handle(a, cmd);
                } catch (Exception e) {
                    android.util.Log.w("Lite", "Command failed", e);
                }
            });
        }
    }
    private void applyTheme(boolean light, String theme) {
        boolean ytm = "ytm".equals(theme);
        if (web != null) web.setBackgroundColor(light ? 0xffe1edf0 : ytm ? 0xff0f0f0f : 0xff1b1d21);
        getWindow().setStatusBarColor(light ? 0xffccdfe6 : ytm ? 0xff181818 : 0xff25282e);
        if (Build.VERSION.SDK_INT >= 30) {
            android.view.WindowInsetsController ctrl = getWindow().getInsetsController();
            if (ctrl != null) {
                int mask = android.view.WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS;
                ctrl.setSystemBarsAppearance(light ? mask : 0, mask);
            }
        } else if (Build.VERSION.SDK_INT >= 23) {
            android.view.View decor = getWindow().getDecorView();
            int flags = decor.getSystemUiVisibility();
            if (light)
                flags |= android.view.View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR;
            else
                flags &= ~android.view.View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR;
            decor.setSystemUiVisibility(flags);
        }
    }
    @Override
    protected void onSaveInstanceState(Bundle state) {
        super.onSaveInstanceState(state);
        state.putString("pendingLyric", pendingLyric);
    }
    @Override
    protected void onActivityResult(int request, int result, Intent data) {
        super.onActivityResult(request, result, data);
        if (request == 21 && result == RESULT_OK && data != null && data.getData() != null &&
            pendingLyric != null) {
            if (player != null) player.importLyrics(pendingLyric, data.getData());
            pendingLyric = null;
        }
    }
    private void attach() {
        if (player == null || !ready) return;
        player.ui = this;
        if (player.loaded)
            player.publish();
        else
            scan(false);
    }
    private void scan(boolean prompt) {
        if (player == null) return;
        String permission = Build.VERSION.SDK_INT >= 33 ? "android.permission.READ_MEDIA_AUDIO"
                                                        : "android.permission.READ_EXTERNAL_STORAGE";
        if (Build.VERSION.SDK_INT >= 23 && checkSelfPermission(permission) != PackageManager.PERMISSION_GRANTED) {
            player.publish();
            if (prompt) requestPermissions(new String[] {permission}, 1);
        } else
            player.scan();
    }
    @Override
    public void onRequestPermissionsResult(int request, String[] names, int[] grants) {
        if (grants.length > 0 && grants[0] == PackageManager.PERMISSION_GRANTED)
            scan(false);
        else if (player != null)
            player.message("请在应用权限中允许读取音乐");
    }
    @Override
    public void onServiceConnected(ComponentName name, IBinder binder) {
        player = ((Playback.Local)binder).service();
        attach();
    }
    @Override
    public void onServiceDisconnected(ComponentName name) {
        player = null;
    }
    void emit(JSONObject msg) {
        if (web == null || !ready) return;
        String arg = JSONObject.quote(msg.toString()).replace("\u2028", "\\u2028").replace("\u2029", "\\u2029");
        web.evaluateJavascript("window.Lite && Lite.receive(JSON.parse(" + arg + "))", null);
    }
    @Override
    public void onBackPressed() {
        emit(Playback.obj("type", "back"));
    }
    @Override
    protected void onResume() {
        super.onResume();
        visible = true;
        if (player != null && ready) {
            player.tick();
            player.refreshDetail();
        }
    }
    @Override
    protected void onPause() {
        visible = false;
        if (player != null) player.remember();
        super.onPause();
    }
    boolean visible() { return visible; }
    @Override
    protected void onDestroy() {
        if (player != null && player.ui == this) player.ui = null;
        unbindService(this);
        main.removeCallbacksAndMessages(null);
        web.removeJavascriptInterface("Neko");
        web.destroy();
        web = null;
        super.onDestroy();
    }
}
