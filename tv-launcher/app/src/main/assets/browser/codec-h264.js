/*
 * Codec steering (tiles with codecs: "h264"): tell the site that only H.264/AAC is supported,
 * so adaptive players pick H.264 streams instead of VP9 / AV1 / HEVC / Dolby Vision. On this
 * box H.264 is the lightest to decode and composite, which avoids choppy playback.
 * Injected into every frame (players often live in iframes). Chrome 83-safe.
 */
(function () {
  "use strict";
  if (window.__tvCodec) return;
  window.__tvCodec = true;
  var HEAVY = /(vp0?9|vp09|av01|av1|hev1|hvc1|hevc|dvh1|dvhe|dav1)/i;
  function heavy(t) { return HEAVY.test(String(t || "")); }

  if (window.MediaSource && MediaSource.isTypeSupported) {
    var mse = MediaSource.isTypeSupported.bind(MediaSource);
    MediaSource.isTypeSupported = function (t) { return heavy(t) ? false : mse(t); };
  }
  if (window.ManagedMediaSource && ManagedMediaSource.isTypeSupported) {
    var mmse = ManagedMediaSource.isTypeSupported.bind(ManagedMediaSource);
    ManagedMediaSource.isTypeSupported = function (t) { return heavy(t) ? false : mmse(t); };
  }
  var cpt = HTMLMediaElement.prototype.canPlayType;
  HTMLMediaElement.prototype.canPlayType = function (t) { return heavy(t) ? "" : cpt.call(this, t); };

  var mc = navigator.mediaCapabilities;
  if (mc && mc.decodingInfo) {
    var di = mc.decodingInfo.bind(mc);
    mc.decodingInfo = function (cfg) {
      var ct = cfg && cfg.video && cfg.video.contentType;
      if (heavy(ct)) return Promise.resolve({ supported: false, smooth: false, powerEfficient: false });
      return di(cfg);
    };
  }

  // DRM capability probes list codecs too: drop heavy ones so the DRM layer agrees with MSE.
  var rmksa = Navigator.prototype.requestMediaKeySystemAccess;
  if (rmksa) {
    Navigator.prototype.requestMediaKeySystemAccess = function (ks, cfgs) {
      var filtered = (cfgs || []).map(function (c) {
        var n = {}; for (var k in c) n[k] = c[k];
        if (c.videoCapabilities) n.videoCapabilities = c.videoCapabilities.filter(function (v) { return !heavy(v.contentType); });
        return n;
      }).filter(function (c) { return !c.videoCapabilities || c.videoCapabilities.length; });
      return rmksa.call(this, ks, filtered.length ? filtered : cfgs);
    };
  }
})();
