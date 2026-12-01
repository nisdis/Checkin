/*
 * ─── EDIT THIS FILE TO CUSTOMISE YOUR HOME SCREEN ──────────────────────────────
 *
 * Each tile tries `packages` in order and launches the first one installed.
 * If none is installed it falls back to `web` (opened in the built-in browser),
 * or offers to install `install` from the Play Store.
 *
 *   ua:     "tv"      → TV user agent (needed for youtube.com/tv)
 *           "desktop" → desktop Chrome user agent
 *           "default" → normal Android WebView
 *   cursor: true  → D-pad moves a mouse pointer (for normal websites)
 *           false → D-pad goes straight to the page (for TV-style sites)
 *
 * Netflix / Prime Video have NO web fallback on purpose: their DRM blocks
 * playback inside an Android WebView, so only the native app can work.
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
      install: "com.netflix.ninja"
    },
    {
      id: "prime",
      name: "Prime Video",
      color: "#00A8E1",
      packages: ["com.amazon.amazonvideo.livingroom", "com.amazon.avod.thirdpartyclient"],
      install: "com.amazon.amazonvideo.livingroom"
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
      id: "browser",
      name: "Browser",
      color: "#7C5CFF",
      web: "https://www.google.com",
      ua: "default",
      cursor: true
    },
    {
      id: "settings",
      name: "Settings",
      color: "#3A3F55",
      action: "settings"
    }
  ],
  // Packages never shown in the "All apps" row (in addition to ones you hide with Menu).
  hiddenApps: [
    "com.android.vending.billing",
    "com.google.android.tvrecommendations"
  ]
};
