/*
 * ─── EDIT THIS FILE TO CUSTOMISE YOUR HOME SCREEN ──────────────────────────────
 *
 * The home screen shows only `tiles`. Every other app lives in the Apps panel.
 *
 * Each tile tries `packages` in order and launches the first one installed.
 * If none is installed it falls back to `web` (opened in the built-in browser),
 * or offers to install `install` from the Play Store.
 *
 *   ua:     "tv"      → TV user agent (needed for youtube.com/tv)
 *           "linux"   → desktop Chrome on Linux (UA string, Client Hints and
 *                       navigator.platform/userAgentData all agree)
 *           "desktop" → same, but Chrome on Windows
 *           "default" → normal Android WebView
 *   cursor: true  → D-pad moves a mouse pointer (for normal websites)
 *           false → D-pad goes straight to the page (for TV-style sites)
 *
 * webExperimental: the web fallback is a best effort. Netflix / Prime Video use
 * Widevine DRM; inside an Android WebView they may log in and browse but refuse
 * to play (or play in SD). The native app is the reliable path.
 */
window.LAUNCHER_CONFIG = {
  title: "Home",
  // Colour accents per tile; override freely.
  tiles: [
    {
      id: "netflix",
      name: "Netflix",
      color: "#E50914",
      packages: ["com.netflix.ninja", "com.netflix.mediaclient"],
      web: "https://www.netflix.com/browse",
      ua: "linux",
      cursor: true,
      webExperimental: true
    },
    {
      id: "prime",
      name: "Prime Video",
      color: "#00A8E1",
      packages: ["com.amazon.amazonvideo.livingroom", "com.amazon.avod.thirdpartyclient"],
      web: "https://www.primevideo.com",
      ua: "linux",
      cursor: true,
      webExperimental: true
    },
    {
      id: "hotstar",
      name: "JioHotstar",
      color: "#1F80E0",
      // Android TV app first, then the phone app; otherwise the website (Widevine DRM, best effort).
      packages: ["in.startv.hotstartvonly", "in.startv.hotstar"],
      web: "https://www.hotstar.com/in",
      ua: "linux",
      cursor: true,
      webExperimental: true
    },
    {
      id: "youtube",
      name: "YouTube",
      color: "#FF0033",
      // SmartTube (ad-free, sideloaded) first, then official apps, then the web TV UI.
      packages: [
        "com.liskovsoft.smarttubetv.beta",
        "com.liskovsoft.smarttubetv",
        "com.google.android.youtube.tv",
        "com.google.android.youtube"
      ],
      web: "https://www.youtube.com/tv",
      ua: "tv",
      cursor: false
    },
    {
      id: "jellyfin",
      name: "Jellyfin",
      color: "#AA5CC3",
      // Official Android TV client first (set the server inside the app once); otherwise the
      // server's own web UI, which needs no DRM.
      packages: ["org.jellyfin.androidtv", "org.jellyfin.mobile"],
      web: "https://mirage.nisdis.com",
      ua: "default",
      cursor: true
    },
    {
      id: "browser",
      name: "Browser",
      color: "#7C5CFF",
      web: "https://www.google.com",
      ua: "default",
      cursor: true
    },
    {
      id: "apps",
      name: "Apps",
      color: "#3A3F55",
      action: "apps"          // opens the Apps panel
    }
  ],
  // Fixed items at the top of the Apps panel. action: "settings" | "drm".
  panelItems: [
    { name: "Settings", action: "settings" },
    { name: "DRM check", action: "drm" },
    // A/B test: JioHotstar website WITHOUT the Linux-desktop disguise (plain Android WebView).
    // Remove once we know whether the disguise triggers Hotstar's ad-blocker detection.
    { id: "hotstar-plain", name: "JioHotstar (test: no disguise)", web: "https://www.hotstar.com/in",
      ua: "default", cursor: true }
  ],
  // Packages never shown in the Apps panel (in addition to ones you hide with Menu).
  hiddenApps: [
    "com.android.vending.billing",
    "com.google.android.tvrecommendations"
  ]
};
