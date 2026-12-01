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

    private DesktopSpoof(boolean linux, boolean emeShim) {
        navPlatform = linux ? "Linux x86_64" : "Win32";
        chPlatform = linux ? "Linux" : "Windows";
        chPlatformVersion = linux ? "6.8.0" : "15.0.0";
        script = buildScript() + (emeShim ? EME_ROBUSTNESS_SHIM : "");
        docStartSupported = WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT);
    }

    /**
     * Applies the spoof to a WebView before its first load. mode: "linux" or "desktop".
     * emeShim: include EME_ROBUSTNESS_SHIM (on by default; a tile can turn it off for A/B tests).
     */
    static DesktopSpoof apply(WebView web, String mode, boolean emeShim) {
        boolean linux = "linux".equals(mode);
        DesktopSpoof d = new DesktopSpoof(linux, emeShim);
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

    /**
     * This box's WebView grants Widevine only when no robustness is requested (Shaka's
     * support page reports videoRobustnessLevels: []). Desktop players such as Netflix's
     * always request one (e.g. SW_SECURE_DECODE), get refused and show error E100 / 1044.
     *
     * The shim retries a refused Widevine request without the robustness fields and makes
     * getConfiguration() echo back the robustness the page asked for. Whether the licence
     * server then accepts this box's CDM is outside our control.
     */
    static final String EME_ROBUSTNESS_SHIM = """
            (function(){try{
              var N=Navigator.prototype, orig=N.requestMediaKeySystemAccess;
              if(!orig||orig.__tvShim) return;
              var KINDS=['videoCapabilities','audioCapabilities'];
              function copy(o){var n={};for(var k in o)n[k]=o[k];return n;}
              function strip(cfgs){return cfgs.map(function(c){var n=copy(c);
                KINDS.forEach(function(t){if(c[t])n[t]=c[t].map(function(cap){var m=copy(cap);delete m.robustness;return m;});});
                return n;});}
              function wanted(cfgs,t,ct){for(var i=0;i<cfgs.length;i++){var l=cfgs[i][t]||[];
                for(var j=0;j<l.length;j++){if(l[j].robustness&&(!ct||l[j].contentType===ct))return l[j].robustness;}}return '';}
              var shim=function(ks,cfgs){var self=this;
                return orig.call(self,ks,cfgs).catch(function(err){
                  if(String(ks).indexOf('widevine')<0||!cfgs||!cfgs.length) throw err;
                  return orig.call(self,ks,strip(cfgs)).then(function(acc){
                    var gc=acc.getConfiguration.bind(acc);
                    try{Object.defineProperty(acc,'getConfiguration',{configurable:true,value:function(){
                      var c=gc();KINDS.forEach(function(t){if(c[t])c[t]=c[t].map(function(cap){
                        var r=wanted(cfgs,t,cap.contentType)||wanted(cfgs,t,null);if(r){var m=copy(cap);m.robustness=r;return m;}return cap;});});
                      return c;}});}catch(e){}
                    return acc;});});};
              shim.__tvShim=true;
              N.requestMediaKeySystemAccess=shim;
            }catch(e){}})();
            """;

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
