/*
 * D-pad navigation for ordinary websites (injected by BrowserActivity for tiles with nav: "dpad").
 *
 * Arrow keys move a highlight between clickable things; Enter (remote OK) clicks.
 * "Clickable" = links, buttons, form fields, ARIA buttons/links, tabindex, and elements
 * styled cursor:pointer (sites like Hotstar render tiles as plain divs with click handlers).
 *
 * The highlight is our own overlay, so the site's CSS is never modified.
 * Must run on the box's fallback WebView (Chrome 83): ES2017 only, no ?. or ??.
 */
(function () {
  "use strict";
  // Only the top page: the injection reaches every frame, and highlights inside ad iframes
  // would be confusing (iframes also don't get the remote's key events).
  if (window.top !== window || window.__tvNav) return;

  var SELECTOR = 'a[href], button, input:not([type="hidden"]), select, textarea, summary, ' +
    '[role="button"], [role="link"], [role="tab"], [role="menuitem"], [role="option"], ' +
    '[role="checkbox"], [role="switch"], [tabindex]:not([tabindex="-1"]), [onclick], [contenteditable="true"]';
  // Containers commonly used as clickable tiles when they have cursor:pointer.
  var POINTER_TAGS = 'div, span, li, img, picture, article, figure, section, header, footer, p, h1, h2, h3, h4, label, svg';

  var active = true;
  var current = null;
  var lastRect = null;
  var ring = null;

  function ensureRing() {
    if (ring && ring.isConnected) return ring;
    ring = document.createElement("div");
    ring.setAttribute("aria-hidden", "true");
    ring.style.cssText = "position:fixed;z-index:2147483647;pointer-events:none;border-radius:10px;" +
      "box-shadow:0 0 0 3px #fff,0 0 0 6px rgba(255,106,61,.9),0 8px 24px rgba(0,0,0,.6);" +
      "transition:top .08s,left .08s,width .08s,height .08s;display:none";
    (document.body || document.documentElement).appendChild(ring);
    return ring;
  }

  // A playing video covering most of the screen = player view: no highlight drawn over it
  // (overlays above video cost GPU time) and arrow keys go to the site's player.
  function playerView() {
    var vids = document.getElementsByTagName("video");
    for (var i = 0; i < vids.length; i++) {
      var v = vids[i];
      if (v.paused || v.ended) continue;
      var b = v.getBoundingClientRect();
      if (b.width * b.height > 0.5 * window.innerWidth * window.innerHeight) return true;
    }
    return false;
  }

  function placeRing() {
    var r = ensureRing();
    if (!active || !current || !current.isConnected || playerView()) { r.style.display = "none"; return; }
    var b = current.getBoundingClientRect();
    if (b.width === 0 && b.height === 0) { r.style.display = "none"; return; }
    r.style.display = "block";
    r.style.top = (b.top - 2) + "px";
    r.style.left = (b.left - 2) + "px";
    r.style.width = (b.width + 4) + "px";
    r.style.height = (b.height + 4) + "px";
  }

  function visibleRect(el) {
    var r = el.getBoundingClientRect();
    if (r.width < 4 || r.height < 4) return null;
    var vh = window.innerHeight, vw = window.innerWidth;
    // Consider a margin of one screen above/below so we can move off-screen and scroll.
    if (r.bottom < -vh || r.top > vh * 2 || r.right < -vw || r.left > vw * 2) return null;
    return r;
  }

  function isShown(el) {
    var s = window.getComputedStyle(el);
    return s.visibility !== "hidden" && s.display !== "none" && parseFloat(s.opacity) > 0.05;
  }

  function hasPointer(el) {
    return window.getComputedStyle(el).cursor === "pointer";
  }

  function candidates() {
    var out = [];
    var seen = new Set();
    function add(el) {
      if (seen.has(el) || el === ring || el.disabled) return;
      var r = visibleRect(el);
      if (!r || !isShown(el)) return;
      seen.add(el);
      out.push(el);
    }
    var i, list = document.querySelectorAll(SELECTOR);
    for (i = 0; i < list.length; i++) add(list[i]);
    // cursor:pointer tiles: only the outermost element of a pointer subtree counts
    // (children inherit cursor:pointer, and we want the whole tile, not its caption).
    list = document.querySelectorAll(POINTER_TAGS);
    for (i = 0; i < list.length; i++) {
      var el = list[i];
      if (seen.has(el) || !visibleRect(el) || !hasPointer(el)) continue;
      var p = el.parentElement;
      if (p && p !== document.body && hasPointer(p)) continue;
      add(el);
    }
    // Drop elements nested inside another candidate that covers almost the same box
    // (e.g. <a><div role=button>…</div></a>): keep the outer one.
    return out.filter(function (el) {
      for (var a = el.parentElement; a && a !== document.body; a = a.parentElement) {
        if (seen.has(a)) {
          var ra = a.getBoundingClientRect(), re = el.getBoundingClientRect();
          if (re.width * re.height > 0.6 * ra.width * ra.height) return false;
        }
      }
      return true;
    });
  }

  function center(r) { return { x: r.left + r.width / 2, y: r.top + r.height / 2 }; }

  function pickStart(all) {
    // First visible candidate nearest the top-left of the viewport.
    var best = null, bestScore = Infinity;
    all.forEach(function (el) {
      var r = el.getBoundingClientRect();
      if (r.bottom < 0 || r.top > window.innerHeight) return;
      var score = r.top * 2 + r.left;
      if (score < bestScore) { bestScore = score; best = el; }
    });
    return best;
  }

  // Gap between two intervals along one axis (0 when they overlap).
  function gap(a1, a2, b1, b2) { return Math.max(0, b1 - a2, a1 - b2); }

  function nearest(all, from, dir) {
    var c = center(from), best = null, bestScore = Infinity;
    all.forEach(function (el) {
      if (el === current) return;
      var r = el.getBoundingClientRect(), p = center(r), primary, cross;
      // Edge-based: candidate must lie beyond the current element's edge (small overlap allowed).
      // Distances are edge gaps, so wide items (banners) count as aligned when they overlap.
      if (dir === "left")  { if (r.right > from.left + 8)  return; primary = from.left - r.right; cross = gap(from.top, from.bottom, r.top, r.bottom); }
      if (dir === "right") { if (r.left < from.right - 8)  return; primary = r.left - from.right; cross = gap(from.top, from.bottom, r.top, r.bottom); }
      if (dir === "up")    { if (r.bottom > from.top + 8)  return; primary = from.top - r.bottom;  cross = gap(from.left, from.right, r.left, r.right); }
      if (dir === "down")  { if (r.top < from.bottom - 8)  return; primary = r.top - from.bottom;  cross = gap(from.left, from.right, r.left, r.right); }
      // Small centre-distance tie-break keeps movement straight within rows/columns.
      var tie = (dir === "left" || dir === "right") ? Math.abs(p.y - c.y) : Math.abs(p.x - c.x);
      var score = Math.max(0, primary) + cross * 3 + tie * 0.1;
      if (score < bestScore) { bestScore = score; best = el; }
    });
    return best;
  }

  function select(el) {
    current = el;
    lastRect = el.getBoundingClientRect();
    try { el.focus({ preventScroll: true }); } catch (e) {}
    // Instant scroll: smooth scrolling lags badly on the box's GPU.
    el.scrollIntoView({ block: "nearest", inline: "nearest" });
    var r = el.getBoundingClientRect();
    // Keep a little breathing room from the top/bottom edges.
    if (r.top < 60) window.scrollBy(0, r.top - 60);
    else if (r.bottom > window.innerHeight - 60) window.scrollBy(0, r.bottom - window.innerHeight + 60);
    lastRect = el.getBoundingClientRect();
    placeRing();
  }

  function move(dir) {
    var all = candidates();
    if (!all.length) return false;
    if (!current || !current.isConnected || all.indexOf(current) === -1) {
      var start = null;
      if (lastRect) {
        // The page changed under us (e.g. a single-page app navigation): resume near the old spot.
        var c = center(lastRect), bestD = Infinity;
        all.forEach(function (el) {
          var p = center(el.getBoundingClientRect()), d = Math.abs(p.x - c.x) + Math.abs(p.y - c.y);
          if (d < bestD) { bestD = d; start = el; }
        });
      }
      select(start || pickStart(all) || all[0]);
      return true;
    }
    var next = nearest(all, current.getBoundingClientRect(), dir);
    if (next) { select(next); return true; }
    // Nothing further that way on screen: scroll the page so more content appears.
    if (dir === "down") window.scrollBy(0, window.innerHeight * 0.6);
    else if (dir === "up") window.scrollBy(0, -window.innerHeight * 0.6);
    else return false;
    placeRing();
    return true;
  }

  function activate() {
    var el = current;
    if (!el || !el.isConnected) return false;
    var tag = el.tagName;
    if (tag === "INPUT" || tag === "TEXTAREA" || tag === "SELECT" || el.isContentEditable) {
      el.focus();
      if (tag !== "SELECT") { try { el.click(); } catch (e) {} }
      return true;
    }
    var r = el.getBoundingClientRect();
    var x = r.left + r.width / 2, y = r.top + r.height / 2;
    // Click what a real mouse would hit: the deepest element at the tile's centre. Sites like
    // Jellyfin listen higher up and look for the inner button ([data-action]) in the click's
    // target, so clicking the outer tile box does nothing.
    var target = el;
    var hit = document.elementFromPoint(x, y);
    if (hit && hit !== ring && el.contains(hit)) target = hit;
    var opts = { bubbles: true, cancelable: true, view: window, clientX: x, clientY: y, button: 0 };
    // Some sites listen for pointer/mouse down instead of click.
    try { target.dispatchEvent(new PointerEvent("pointerdown", opts)); } catch (e) {}
    target.dispatchEvent(new MouseEvent("mousedown", opts));
    try { target.dispatchEvent(new PointerEvent("pointerup", opts)); } catch (e) {}
    target.dispatchEvent(new MouseEvent("mouseup", opts));
    if (typeof target.click === "function") target.click();
    else target.dispatchEvent(new MouseEvent("click", opts));   // e.g. SVG elements
    return true;
  }

  function typing() {
    var a = document.activeElement;
    if (!a) return false;
    var t = a.tagName;
    return t === "TEXTAREA" || a.isContentEditable ||
      (t === "INPUT" && !/^(button|submit|reset|checkbox|radio|range|color|file|image)$/i.test(a.type || ""));
  }

  window.addEventListener("keydown", function (e) {
    if (!active || e.defaultPrevented || e.altKey || e.ctrlKey || e.metaKey) return;
    // Let full-screen video players handle their own keys (seek, volume, play/pause).
    if (document.fullscreenElement || document.webkitFullscreenElement || playerView()) return;
    var key = e.key, dir = null;
    if (key === "ArrowLeft") dir = "left";
    else if (key === "ArrowRight") dir = "right";
    else if (key === "ArrowUp") dir = "up";
    else if (key === "ArrowDown") dir = "down";

    if (typing()) {
      // While typing, Left/Right move the text caret; Up/Down leave the field.
      if (dir !== "up" && dir !== "down") return;
      document.activeElement.blur();
    }
    if (dir) {
      if (move(dir)) { e.preventDefault(); e.stopPropagation(); }
    } else if (key === "Enter" && current && current.isConnected) {
      if (activate()) { e.preventDefault(); e.stopPropagation(); }
    }
  }, true);

  window.addEventListener("scroll", placeRing, true);
  // Hide/show the highlight as videos start and stop.
  document.addEventListener("play", placeRing, true);
  document.addEventListener("pause", placeRing, true);
  window.addEventListener("resize", placeRing);

  window.__tvNav = {
    // Called by BrowserActivity when the pointer mode is toggled.
    setActive: function (on) { active = !!on; placeRing(); },
    // For tests.
    current: function () { return current; }
  };
})();
