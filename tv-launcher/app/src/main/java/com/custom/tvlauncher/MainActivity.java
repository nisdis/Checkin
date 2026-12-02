package com.custom.tvlauncher;

import android.annotation.SuppressLint;
import android.app.Activity;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.drawable.Drawable;
import android.net.Uri;
import android.os.Bundle;
import android.provider.Settings;
import android.os.Build;
import android.util.LruCache;
import android.view.KeyEvent;
import android.view.View;
import android.webkit.JavascriptInterface;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.Toast;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.util.HashSet;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * The home screen. All visuals live in assets/home (HTML/CSS/JS); this class only
 * hosts the page and exposes a small "TV" bridge for launching things.
 *
 * The bridge is only reachable from the bundled page: any navigation away from
 * file:///android_asset/ is redirected to BrowserActivity, which has no bridge.
 */
public class MainActivity extends Activity {

    private static final String HOME_URL = "file:///android_asset/home/index.html";

    /**
     * App icons are served to the page as normal image URLs on this host, intercepted
     * natively. The WebView decodes them off the main thread and caches them, which is
     * far cheaper than passing base64 strings through the JS bridge. ".invalid" is a
     * reserved TLD, so nothing can ever reach the network.
     */
    static final String ICON_PREFIX = "https://icon.invalid/";
    private static final int ICON_MAX_W = 320, ICON_MAX_H = 180;

    private WebView web;
    /** Encoded WEBP bytes keyed by package; ~8 MB budget. */
    private final LruCache<String, byte[]> iconCache = new LruCache<String, byte[]>(8 * 1024 * 1024) {
        @Override
        protected int sizeOf(String key, byte[] value) { return value.length; }
    };

    @SuppressLint({"SetJavaScriptEnabled", "AddJavascriptInterface"})
    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        web = new WebView(this);
        web.setBackgroundColor(0xFF000000);
        web.setFocusable(true);
        web.setFocusableInTouchMode(true);

        WebSettings s = web.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);          // localStorage keeps hidden apps / order
        s.setAllowContentAccess(false);
        s.setMediaPlaybackRequiresUserGesture(false);

        web.addJavascriptInterface(new Bridge(), "TV");
        web.setWebViewClient(new WebViewClient() {
            @Override
            public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest req) {
                return redirectExternal(req.getUrl().toString());
            }

            @SuppressWarnings("deprecation")
            @Override
            public boolean shouldOverrideUrlLoading(WebView view, String url) {
                return redirectExternal(url);
            }

            @Override
            public WebResourceResponse shouldInterceptRequest(WebView view, WebResourceRequest req) {
                String url = req.getUrl().toString();
                if (!url.startsWith(ICON_PREFIX)) return null;
                String pkg = url.substring(ICON_PREFIX.length());
                byte[] data = pkg.matches("[A-Za-z0-9_.]+") ? iconBytes(pkg) : null;
                if (data == null) {
                    return new WebResourceResponse("image/webp", null, 404, "Not Found",
                            Collections.<String, String>emptyMap(), new ByteArrayInputStream(new byte[0]));
                }
                Map<String, String> headers = new HashMap<>();
                headers.put("Cache-Control", "max-age=86400");
                headers.put("Access-Control-Allow-Origin", "*");
                return new WebResourceResponse("image/webp", null, 200, "OK", headers,
                        new ByteArrayInputStream(data));
            }
        });

        setContentView(web);
        web.loadUrl(HOME_URL);
        web.requestFocus();
        hideSystemUi();
    }

    private boolean redirectExternal(String url) {
        if (url.startsWith("file:///android_asset/")) return false;
        openBrowser(url, "default", true);
        return true;
    }

    @Override
    protected void onResume() {
        super.onResume();
        hideSystemUi();
        if (web != null) {
            web.requestFocus();
            web.evaluateJavascript("window.onLauncherResume && window.onLauncherResume()", null);
        }
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        // Home pressed while already home: jump back to the first tile.
        if (web != null) web.evaluateJavascript("window.onHomePressed && window.onHomePressed()", null);
    }

    @Override
    public boolean dispatchKeyEvent(KeyEvent event) {
        // A launcher must never close itself on Back. Let the page decide (e.g. close a dialog).
        if (event.getKeyCode() == KeyEvent.KEYCODE_BACK) {
            if (event.getAction() == KeyEvent.ACTION_UP) {
                web.evaluateJavascript("window.onBackPressed && window.onBackPressed()", null);
            }
            return true;
        }
        // Map the remote's Menu key to a key the page can see.
        if (event.getKeyCode() == KeyEvent.KEYCODE_MENU) {
            if (event.getAction() == KeyEvent.ACTION_UP) {
                web.evaluateJavascript("window.onMenuPressed && window.onMenuPressed()", null);
            }
            return true;
        }
        return super.dispatchKeyEvent(event);
    }

    private void hideSystemUi() {
        getWindow().getDecorView().setSystemUiVisibility(
                View.SYSTEM_UI_FLAG_FULLSCREEN
                        | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                        | View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
                        | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                        | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION);
    }

    private void toast(String msg) {
        runOnUiThread(() -> Toast.makeText(this, msg, Toast.LENGTH_LONG).show());
    }

    void openBrowser(String url, String uaMode, boolean cursor) {
        openBrowser(null, url, uaMode, cursor, true, null, null);
    }

    /**
     * key != null: the site runs in its own task, keyed by the intent data ("tvweb://<key>").
     * Pressing Home leaves it running in the background, and opening the same tile again
     * brings back the existing page (still signed in, same place) instead of starting over.
     */
    void openBrowser(String key, String url, String uaMode, boolean cursor, boolean emeShim, String nav, String codecs) {
        Intent i = new Intent(this, BrowserActivity.class);
        i.putExtra(BrowserActivity.EXTRA_URL, url);
        i.putExtra(BrowserActivity.EXTRA_UA, uaMode);
        i.putExtra(BrowserActivity.EXTRA_CURSOR, cursor);
        i.putExtra(BrowserActivity.EXTRA_EME_SHIM, emeShim);
        if ("dpad".equals(nav)) i.putExtra(BrowserActivity.EXTRA_NAV, "dpad");
        if ("h264".equals(codecs)) i.putExtra(BrowserActivity.EXTRA_CODECS, "h264");
        if (key != null && key.matches("[a-z0-9_-]+")) {
            i.setData(Uri.parse("tvweb://" + key));
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_DOCUMENT);
        }
        startActivity(i);
    }

    private Intent launchIntentFor(String pkg) {
        PackageManager pm = getPackageManager();
        Intent i = null;
        try {
            i = pm.getLeanbackLaunchIntentForPackage(pkg);
        } catch (Exception ignored) {
        }
        if (i == null) i = pm.getLaunchIntentForPackage(pkg);
        if (i != null) i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED);
        return i;
    }

    /** Banner (or icon) for a package, scaled to at most 320x180 and encoded as WEBP. */
    @SuppressWarnings("deprecation")
    private byte[] iconBytes(String pkg) {
        byte[] cached = iconCache.get(pkg);
        if (cached != null) return cached;
        PackageManager pm = getPackageManager();
        Drawable d;
        try {
            d = pm.getApplicationBanner(pkg);
            if (d == null) d = pm.getApplicationIcon(pkg);
        } catch (PackageManager.NameNotFoundException e) {
            return null;
        }
        int iw = d.getIntrinsicWidth() > 0 ? d.getIntrinsicWidth() : 192;
        int ih = d.getIntrinsicHeight() > 0 ? d.getIntrinsicHeight() : 192;
        float scale = Math.min(1f, Math.min((float) ICON_MAX_W / iw, (float) ICON_MAX_H / ih));
        int w = Math.max(1, Math.round(iw * scale));
        int h = Math.max(1, Math.round(ih * scale));

        Bitmap bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(bmp);
        d.setBounds(0, 0, w, h);
        d.draw(c);

        ByteArrayOutputStream out = new ByteArrayOutputStream();
        Bitmap.CompressFormat fmt = Build.VERSION.SDK_INT >= 30
                ? Bitmap.CompressFormat.WEBP_LOSSY : Bitmap.CompressFormat.WEBP;
        bmp.compress(fmt, 85, out);
        bmp.recycle();
        byte[] bytes = out.toByteArray();
        iconCache.put(pkg, bytes);
        return bytes;
    }

    /** Everything the HTML page is allowed to ask for. Called on a WebView background thread. */
    class Bridge {

        /** Returns the first installed package from a JSON array of candidates, or "". */
        @JavascriptInterface
        public String firstInstalled(String jsonCandidates) {
            try {
                JSONArray arr = new JSONArray(jsonCandidates);
                for (int i = 0; i < arr.length(); i++) {
                    String pkg = arr.getString(i);
                    if (launchIntentFor(pkg) != null) return pkg;
                }
            } catch (Exception ignored) {
            }
            return "";
        }

        @JavascriptInterface
        public boolean launchApp(String pkg) {
            Intent i = launchIntentFor(pkg);
            if (i == null) return false;
            try {
                startActivity(i);
                return true;
            } catch (ActivityNotFoundException e) {
                return false;
            }
        }

        /** A web tile that keeps its own running page (see openBrowser(key, ...)). */
        @JavascriptInterface
        public void openWebApp(String key, String url, String uaMode, boolean cursor, boolean emeShim,
                               String nav, String codecs) {
            if (url == null || !(url.startsWith("https://") || url.startsWith("http://"))) return;
            runOnUiThread(() -> openBrowser(key, url, uaMode, cursor, emeShim, nav, codecs));
        }

        /** uaMode: "tv" (YouTube TV style), "desktop", or "default". */
        @JavascriptInterface
        public void openWeb(String url, String uaMode, boolean cursor) {
            if (url == null || !(url.startsWith("https://") || url.startsWith("http://"))) return;
            runOnUiThread(() -> openBrowser(url, uaMode, cursor));
        }

        @JavascriptInterface
        public void openPlayStore(String pkg) {
            runOnUiThread(() -> {
                try {
                    startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse("market://details?id=" + pkg))
                            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
                } catch (ActivityNotFoundException e) {
                    toast("Play Store not available on this box");
                }
            });
        }

        @JavascriptInterface
        public void openSettings() {
            runOnUiThread(() -> {
                try {
                    startActivity(new Intent(Settings.ACTION_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
                } catch (ActivityNotFoundException e) {
                    toast("Settings app not found");
                }
            });
        }

        @JavascriptInterface
        public void openDrmCheck() {
            runOnUiThread(() -> startActivity(new Intent(MainActivity.this, DrmInfoActivity.class)));
        }

        @JavascriptInterface
        public void openAppInfo(String pkg) {
            runOnUiThread(() -> {
                try {
                    startActivity(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                            Uri.parse("package:" + pkg)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
                } catch (ActivityNotFoundException e) {
                    toast("App info not available");
                }
            });
        }

        /** JSON array of {pkg, label} for every launchable app, ours excluded. */
        @JavascriptInterface
        public String listApps() {
            PackageManager pm = getPackageManager();
            Set<String> seen = new HashSet<>();
            JSONArray out = new JSONArray();
            String[] cats = {Intent.CATEGORY_LEANBACK_LAUNCHER, Intent.CATEGORY_LAUNCHER};
            for (String cat : cats) {
                Intent q = new Intent(Intent.ACTION_MAIN).addCategory(cat);
                List<ResolveInfo> list = pm.queryIntentActivities(q, 0);
                for (ResolveInfo ri : list) {
                    String pkg = ri.activityInfo.packageName;
                    if (pkg.equals(getPackageName()) || !seen.add(pkg)) continue;
                    try {
                        JSONObject o = new JSONObject();
                        o.put("pkg", pkg);
                        o.put("label", String.valueOf(ri.loadLabel(pm)));
                        out.put(o);
                    } catch (Exception ignored) {
                    }
                }
            }
            return out.toString();
        }

        /** URL the page can use as an <img src>; served by shouldInterceptRequest. */
        @JavascriptInterface
        public String appIcon(String pkg) {
            return ICON_PREFIX + pkg;
        }

        @JavascriptInterface
        public void toast(String msg) {
            MainActivity.this.toast(msg);
        }
    }
}
