package com.custom.tvlauncher;

import android.annotation.SuppressLint;
import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.graphics.Color;
import android.os.Bundle;
import android.os.SystemClock;
import android.text.InputType;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.webkit.CookieManager;
import android.webkit.PermissionRequest;
import android.webkit.WebChromeClient;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.EditText;
import android.widget.FrameLayout;

/**
 * Full-screen browser for TV.
 *
 * Cursor mode (default): D-pad moves an on-screen pointer, OK clicks, pointer at the
 * screen edge scrolls. Menu key opens the address bar. Back goes back / exits.
 * Cursor off: keys go straight to the page (for D-pad-native sites like youtube.com/tv).
 */
public class BrowserActivity extends Activity {

    public static final String EXTRA_URL = "url";
    public static final String EXTRA_UA = "ua";
    public static final String EXTRA_CURSOR = "cursor";
    public static final String EXTRA_EME_SHIM = "emeShim";
    /** "dpad": arrow keys jump between clickable items (assets/browser/dpad-nav.js). */
    public static final String EXTRA_NAV = "nav";
    /** "h264": steer sites to H.264 streams (assets/browser/codec-h264.js). */
    public static final String EXTRA_CODECS = "codecs";

    // YouTube only serves its 10-foot UI (youtube.com/tv) to TV-like user agents.
    private static final String UA_TV =
            "Mozilla/5.0 (Linux; Tizen 2.3) AppleWebKit/538.1 (KHTML, like Gecko) Version/2.3 TV Safari/538.1";

    private WebView web;
    private CursorView cursor;
    private EditText urlBar;
    private FrameLayout root;
    private View fullscreenView;
    private WebChromeClient.CustomViewCallback fullscreenCallback;
    private boolean cursorEnabled;
    private DesktopSpoof spoof;   // non-null for "desktop" / "linux" UA modes
    private String dpadNavScript; // non-null when D-pad navigation is enabled for this page
    private boolean dpadNavAtDocStart;
    private String codecScript;   // non-null when codec steering is enabled
    private boolean codecAtDocStart;

    @SuppressLint("SetJavaScriptEnabled")
    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        String url = getIntent().getStringExtra(EXTRA_URL);
        String ua = getIntent().getStringExtra(EXTRA_UA);
        cursorEnabled = getIntent().getBooleanExtra(EXTRA_CURSOR, true);
        if (url == null) url = "https://www.google.com";

        // Lets a laptop inspect pages via chrome://inspect over ADB (console/network errors).
        // Only reachable through ADB, which already has full control of the box.
        WebView.setWebContentsDebuggingEnabled(true);

        root = new FrameLayout(this);
        root.setBackgroundColor(Color.BLACK);

        web = new WebView(this);
        WebSettings s = web.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        s.setDatabaseEnabled(true);
        s.setMediaPlaybackRequiresUserGesture(false);
        s.setLoadWithOverviewMode(true);
        s.setUseWideViewPort(true);
        s.setBuiltInZoomControls(false);
        s.setAllowFileAccess(false);
        s.setAllowContentAccess(false);
        // No offscreen pre-raster: it adds GPU work every frame and made video playback choppy.
        // ua: "tv" (youtube.com/tv), "linux" (desktop Chrome on Linux), "desktop" (Chrome on Windows).
        if ("tv".equals(ua)) s.setUserAgentString(UA_TV);
        else if ("linux".equals(ua) || "desktop".equals(ua)) spoof = DesktopSpoof.apply(web, ua, getIntent().getBooleanExtra(EXTRA_EME_SHIM, true));
        if ("h264".equals(getIntent().getStringExtra(EXTRA_CODECS))) {
            codecScript = readAsset("browser/codec-h264.js");
            if (codecScript != null
                    && androidx.webkit.WebViewFeature.isFeatureSupported(androidx.webkit.WebViewFeature.DOCUMENT_START_SCRIPT)) {
                androidx.webkit.WebViewCompat.addDocumentStartJavaScript(web, codecScript,
                        java.util.Collections.singleton("*"));
                codecAtDocStart = true;
            }
        }
        if ("dpad".equals(getIntent().getStringExtra(EXTRA_NAV))) {
            dpadNavScript = readAsset("browser/dpad-nav.js");
            if (dpadNavScript != null
                    && androidx.webkit.WebViewFeature.isFeatureSupported(androidx.webkit.WebViewFeature.DOCUMENT_START_SCRIPT)) {
                // Injected into every frame before page scripts; the script itself skips iframes.
                androidx.webkit.WebViewCompat.addDocumentStartJavaScript(web, dpadNavScript,
                        java.util.Collections.singleton("*"));
                dpadNavAtDocStart = true;
            }
        }
        CookieManager.getInstance().setAcceptCookie(true);
        CookieManager.getInstance().setAcceptThirdPartyCookies(web, true);

        web.setWebViewClient(new WebViewClient() {
            @Override
            public void onPageFinished(WebView view, String pageUrl) {
                // Fallback for WebViews without document-start scripts (stock Chrome 83).
                if (dpadNavScript != null && !dpadNavAtDocStart) view.evaluateJavascript(dpadNavScript, null);
                if (dpadNavScript != null) syncDpadNav();
                // Diagnostic for "signed out every time": how many cookies the site has (no values).
                String c = CookieManager.getInstance().getCookie(pageUrl);
                int n = (c == null || c.isEmpty()) ? 0 : c.split(";").length;
                android.util.Log.i("TvBrowser", "loaded " + android.net.Uri.parse(pageUrl).getHost() + ", cookies: " + n);
            }

            @Override
            public void onPageStarted(WebView view, String pageUrl, android.graphics.Bitmap favicon) {
                if (codecScript != null && !codecAtDocStart) view.evaluateJavascript(codecScript, null);
                if (spoof != null) spoof.onPageStarted(view, pageUrl, favicon);
            }
        });
        web.setWebChromeClient(new WebChromeClient() {
            @Override
            public void onPermissionRequest(PermissionRequest request) {
                // Only grant DRM (EME) so sites that support Widevine-in-WebView can try.
                for (String r : request.getResources()) {
                    if (PermissionRequest.RESOURCE_PROTECTED_MEDIA_ID.equals(r)) {
                        request.grant(new String[]{PermissionRequest.RESOURCE_PROTECTED_MEDIA_ID});
                        return;
                    }
                }
                request.deny();
            }

            @Override
            public void onShowCustomView(View view, CustomViewCallback callback) {
                if (fullscreenView != null) { callback.onCustomViewHidden(); return; }
                fullscreenView = view;
                fullscreenCallback = callback;
                root.addView(view, new FrameLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
                cursor.bringToFront();
            }

            @Override
            public void onHideCustomView() {
                exitFullscreen();
            }
        });
        root.addView(web, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        urlBar = new EditText(this);
        urlBar.setSingleLine(true);
        urlBar.setInputType(InputType.TYPE_TEXT_VARIATION_URI);
        urlBar.setImeOptions(EditorInfo.IME_ACTION_GO);
        urlBar.setTextColor(Color.WHITE);
        urlBar.setHintTextColor(0x99FFFFFF);
        urlBar.setHint("Search or type a web address");
        urlBar.setBackgroundColor(0xE0101018);
        urlBar.setPadding(32, 20, 32, 20);
        urlBar.setVisibility(View.GONE);
        urlBar.setOnEditorActionListener((v, actionId, ev) -> {
            navigate(urlBar.getText().toString());
            hideUrlBar();
            return true;
        });
        FrameLayout.LayoutParams barLp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.TOP);
        root.addView(urlBar, barLp);

        cursor = new CursorView(this);
        cursor.setVisibility(cursorEnabled ? View.VISIBLE : View.GONE);
        root.addView(cursor, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        setContentView(root);
        getWindow().getDecorView().setSystemUiVisibility(
                View.SYSTEM_UI_FLAG_FULLSCREEN | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                        | View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY);

        web.loadUrl(url);
        web.requestFocus();
    }

    /** D-pad navigation is active whenever the mouse pointer isn't. */
    private void syncDpadNav() {
        if (dpadNavScript == null) return;
        web.evaluateJavascript("window.__tvNav && window.__tvNav.setActive(" + !cursorEnabled + ")", null);
    }

    private String readAsset(String path) {
        try (java.io.InputStream in = getAssets().open(path)) {
            java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
            return out.toString("UTF-8");
        } catch (java.io.IOException e) {
            android.util.Log.w("TvBrowser", "missing asset " + path, e);
            return null;
        }
    }

    private void navigate(String input) {
        String t = input.trim();
        if (t.isEmpty()) return;
        String url;
        if (t.startsWith("http://") || t.startsWith("https://")) url = t;
        else if (t.contains(".") && !t.contains(" ")) url = "https://" + t;
        else url = "https://www.google.com/search?q=" + android.net.Uri.encode(t);
        web.loadUrl(url);
    }

    private void showUrlBar() {
        urlBar.setText(web.getUrl());
        urlBar.setVisibility(View.VISIBLE);
        urlBar.requestFocus();
        urlBar.selectAll();
        InputMethodManager imm = (InputMethodManager) getSystemService(Context.INPUT_METHOD_SERVICE);
        if (imm != null) imm.showSoftInput(urlBar, InputMethodManager.SHOW_IMPLICIT);
    }

    private void hideUrlBar() {
        urlBar.setVisibility(View.GONE);
        InputMethodManager imm = (InputMethodManager) getSystemService(Context.INPUT_METHOD_SERVICE);
        if (imm != null) imm.hideSoftInputFromWindow(urlBar.getWindowToken(), 0);
        web.requestFocus();
    }

    private void exitFullscreen() {
        if (fullscreenView == null) return;
        root.removeView(fullscreenView);
        fullscreenView = null;
        if (fullscreenCallback != null) fullscreenCallback.onCustomViewHidden();
        fullscreenCallback = null;
    }

    @Override
    public boolean dispatchKeyEvent(KeyEvent e) {
        int code = e.getKeyCode();
        boolean down = e.getAction() == KeyEvent.ACTION_DOWN;

        if (urlBar.getVisibility() == View.VISIBLE) {
            if (code == KeyEvent.KEYCODE_BACK) {
                if (!down) hideUrlBar();
                return true;
            }
            return super.dispatchKeyEvent(e);
        }

        if (code == KeyEvent.KEYCODE_BACK) {
            if (!down) {
                if (fullscreenView != null) exitFullscreen();
                else if (web.canGoBack()) web.goBack();
                // A site tile (own task): keep it alive in the background like an app, so the
                // next visit resumes signed in, at the same place. Plain links still close.
                else if (getIntent().getData() != null) moveTaskToBack(true);
                else finish();
            }
            return true;
        }
        if (code == KeyEvent.KEYCODE_MENU) {
            if (!down) showUrlBar();
            return true;
        }
        // Long-press-free toggle: the remote's "Info"/"Guide"/"Settings" style keys flip cursor mode.
        if (code == KeyEvent.KEYCODE_INFO || code == KeyEvent.KEYCODE_GUIDE
                || code == KeyEvent.KEYCODE_PROG_RED) {
            if (!down) {
                cursorEnabled = !cursorEnabled;
                cursor.setVisibility(cursorEnabled ? View.VISIBLE : View.GONE);
                syncDpadNav();
            }
            return true;
        }

        if (!cursorEnabled) return super.dispatchKeyEvent(e);

        switch (code) {
            case KeyEvent.KEYCODE_DPAD_UP:
            case KeyEvent.KEYCODE_DPAD_DOWN:
            case KeyEvent.KEYCODE_DPAD_LEFT:
            case KeyEvent.KEYCODE_DPAD_RIGHT:
                if (down) moveCursor(code, e.getRepeatCount());
                return true;
            case KeyEvent.KEYCODE_DPAD_CENTER:
            case KeyEvent.KEYCODE_ENTER:
            case KeyEvent.KEYCODE_NUMPAD_ENTER:
                if (down && e.getRepeatCount() == 0) click();
                return true;
            default:
                return super.dispatchKeyEvent(e);
        }
    }

    private void moveCursor(int code, int repeat) {
        float step = Math.min(12f + repeat * 6f, 60f) * getResources().getDisplayMetrics().density / 1.5f;
        float dx = 0, dy = 0;
        if (code == KeyEvent.KEYCODE_DPAD_UP) dy = -step;
        if (code == KeyEvent.KEYCODE_DPAD_DOWN) dy = step;
        if (code == KeyEvent.KEYCODE_DPAD_LEFT) dx = -step;
        if (code == KeyEvent.KEYCODE_DPAD_RIGHT) dx = step;

        float w = root.getWidth(), h = root.getHeight();
        float nx = cursor.x + dx, ny = cursor.y + dy;
        float edge = 4f;

        // Pushing against an edge scrolls the page instead of moving the pointer.
        if (ny < edge) { web.scrollBy(0, (int) -step * 3); ny = edge; }
        if (ny > h - edge) { web.scrollBy(0, (int) step * 3); ny = h - edge; }
        if (nx < edge) { web.scrollBy((int) -step * 3, 0); nx = edge; }
        if (nx > w - edge) { web.scrollBy((int) step * 3, 0); nx = w - edge; }

        cursor.moveTo(nx, ny);
    }

    private void click() {
        View target = fullscreenView != null ? fullscreenView : web;
        long t = SystemClock.uptimeMillis();
        float x = cursor.x, y = cursor.y;
        MotionEvent downEv = MotionEvent.obtain(t, t, MotionEvent.ACTION_DOWN, x, y, 0);
        MotionEvent upEv = MotionEvent.obtain(t, t + 60, MotionEvent.ACTION_UP, x, y, 0);
        downEv.setSource(android.view.InputDevice.SOURCE_TOUCHSCREEN);
        upEv.setSource(android.view.InputDevice.SOURCE_TOUCHSCREEN);
        target.dispatchTouchEvent(downEv);
        target.dispatchTouchEvent(upEv);
        downEv.recycle();
        upEv.recycle();
        cursor.pulse();
    }

    @Override
    protected void onPause() {
        super.onPause();
        web.onPause();
        // Persist the sign-in right away rather than on WebView's periodic write.
        CookieManager.getInstance().flush();
    }

    @Override
    protected void onStop() {
        super.onStop();
        // Leaving the page running in the background must not leave video/audio playing.
        web.evaluateJavascript(
                "document.querySelectorAll('video,audio').forEach(function(m){try{m.pause()}catch(e){}})", null);
        CookieManager.getInstance().flush();
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        // Same tile opened again: keep the existing page (and sign-in) instead of reloading.
        // A page started by an older build may lack H.264 steering: it must run before the page's
        // player starts, so register it and reload once.
        if (codecScript == null && "h264".equals(intent.getStringExtra(EXTRA_CODECS))) {
            setIntent(intent);
            codecScript = readAsset("browser/codec-h264.js");
            if (codecScript != null) {
                if (androidx.webkit.WebViewFeature.isFeatureSupported(androidx.webkit.WebViewFeature.DOCUMENT_START_SCRIPT)) {
                    androidx.webkit.WebViewCompat.addDocumentStartJavaScript(web, codecScript,
                            java.util.Collections.singleton("*"));
                    codecAtDocStart = true;
                }
                web.reload();
            }
        }
        // A page started by an older build may lack D-pad mode: turn it on now if the tile asks.
        if (dpadNavScript == null && "dpad".equals(intent.getStringExtra(EXTRA_NAV))) {
            setIntent(intent);
            dpadNavScript = readAsset("browser/dpad-nav.js");
            if (dpadNavScript != null) {
                cursorEnabled = false;
                cursor.setVisibility(View.GONE);
                web.evaluateJavascript(dpadNavScript, null);   // later pages: onPageFinished
                syncDpadNav();
            }
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        web.onResume();
    }

    @Override
    protected void onDestroy() {
        if (web != null) {
            root.removeView(web);
            web.destroy();
        }
        super.onDestroy();
    }
}
