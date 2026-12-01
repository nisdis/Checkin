package com.custom.tvlauncher;

import android.graphics.Bitmap;
import android.webkit.WebSettings;
import android.webkit.WebView;

import androidx.webkit.UserAgentMetadata;
import androidx.webkit.WebSettingsCompat;
import androidx.webkit.WebViewCompat;
import androidx.webkit.WebViewFeature;

import java.util.Arrays;
import java.util.Collections;

/**
 * Makes the browser present itself as desktop Chrome on Linux (or Windows), consistently.
 *
 * Changing only the User-Agent string isn't enough: Chromium also exposes the real
 * platform through User-Agent Client Hints (Sec-CH-UA-* request headers and
 * navigator.userAgentData) and navigator.platform / maxTouchPoints. Sites that
 * compare these see "Android" and serve the mobile/unsupported page.
 *
 * This does NOT change DRM: Widevine in a WebView is still Android's MediaDrm, and a
 * license server can see that regardless of what the page is told.
 */
final class DesktopSpoof {

    static final String CHROME_MAJOR = "131";
    static final String CHROME_FULL = "131.0.6778.200";

    static final String UA_LINUX =
            "Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/"
                    + CHROME_MAJOR + ".0.0.0 Safari/537.36";
    static final String UA_WINDOWS =
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/"
                    + CHROME_MAJOR + ".0.0.0 Safari/537.36";

    private final String navPlatform;   // navigator.platform
    private final String chPlatform;    // Client Hints platform
    private final String chPlatformVersion;
    private final String script;
    private final boolean docStartSupported;

    private DesktopSpoof(boolean linux) {
        navPlatform = linux ? "Linux x86_64" : "Win32";
        chPlatform = linux ? "Linux" : "Windows";
        chPlatformVersion = linux ? "6.8.0" : "15.0.0";
        script = buildScript();
        docStartSupported = WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT);
    }

    /** Applies the spoof to a WebView before its first load. mode: "linux" or "desktop". */
    static DesktopSpoof apply(WebView web, String mode) {
        boolean linux = "linux".equals(mode);
        DesktopSpoof d = new DesktopSpoof(linux);
        WebSettings s = web.getSettings();
        s.setUserAgentString(linux ? UA_LINUX : UA_WINDOWS);
        d.applyClientHints(s);
        if (d.docStartSupported) {
            // Runs in every frame before any page script, so detection code sees the spoofed values.
            WebViewCompat.addDocumentStartJavaScript(web, d.script, Collections.singleton("*"));
        }
        return d;
    }

    /** Fallback for WebViews without document-start scripts (e.g. stock Chrome 83): best effort. */
    void onPageStarted(WebView view, String url, Bitmap favicon) {
        if (!docStartSupported) view.evaluateJavascript(script, null);
    }

    /** Sec-CH-UA-* headers. Supported on newer WebViews only; silently skipped otherwise. */
    private void applyClientHints(WebSettings s) {
        if (!WebViewFeature.isFeatureSupported(WebViewFeature.USER_AGENT_METADATA)) return;
        try {
            UserAgentMetadata meta = new UserAgentMetadata.Builder()
                    .setBrandVersionList(Arrays.asList(
                            brand("Chromium"), brand("Google Chrome"),
                            new UserAgentMetadata.BrandVersion.Builder()
                                    .setBrand("Not_A Brand").setMajorVersion("24").setFullVersion("24.0.0.0").build()))
                    .setFullVersion(CHROME_FULL)
                    .setPlatform(chPlatform)
                    .setPlatformVersion(chPlatformVersion)
                    .setArchitecture("x86")
                    .setModel("")
                    .setMobile(false)
                    .setBitness(64)
                    .setWow64(false)
                    .build();
            WebSettingsCompat.setUserAgentMetadata(s, meta);
        } catch (RuntimeException ignored) {
            // A WebView that rejects the metadata still gets the UA string + JS overrides.
        }
    }

    private static UserAgentMetadata.BrandVersion brand(String name) {
        return new UserAgentMetadata.BrandVersion.Builder()
                .setBrand(name).setMajorVersion(CHROME_MAJOR).setFullVersion(CHROME_FULL).build();
    }

    private String buildScript() {
        return "(function(){try{"
                + "var P='" + navPlatform + "',CH='" + chPlatform + "',PV='" + chPlatformVersion + "',"
                + "V='" + CHROME_MAJOR + "',FV='" + CHROME_FULL + "';"
                + "function def(o,k,v){try{Object.defineProperty(o,k,{get:function(){return v},configurable:true});}catch(e){}}"
                + "var N=Navigator.prototype;"
                + "def(N,'platform',P);def(N,'maxTouchPoints',0);def(N,'vendor','Google Inc.');"
                + "var brands=[{brand:'Chromium',version:V},{brand:'Google Chrome',version:V},{brand:'Not_A Brand',version:'24'}];"
                + "var full=[{brand:'Chromium',version:FV},{brand:'Google Chrome',version:FV},{brand:'Not_A Brand',version:'24.0.0.0'}];"
                + "var uad={brands:brands,mobile:false,platform:CH,"
                + "getHighEntropyValues:function(){return Promise.resolve({brands:brands,mobile:false,platform:CH,"
                + "platformVersion:PV,architecture:'x86',bitness:'64',model:'',uaFullVersion:FV,fullVersionList:full,wow64:false});},"
                + "toJSON:function(){return {brands:brands,mobile:false,platform:CH};}};"
                + "def(N,'userAgentData',uad);"
                + "}catch(e){}})();";
    }
}
