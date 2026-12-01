/* Home screen logic. Talks to the native side through window.TV (see MainActivity.Bridge).
 * When opened in a desktop browser (no window.TV) it uses a mock so you can design the UI on a PC. */
(function () {
  "use strict";

  var cfg = window.LAUNCHER_CONFIG;
  var TV = window.TV || makeMock();
  var HIDDEN_KEY = "hiddenApps";

  var tilesEl = document.getElementById("tiles");
  var appsEl = document.getElementById("apps");
  var dialog = document.getElementById("dialog");
  var showHidden = false;

  document.getElementById("brand").textContent = cfg.title || "Home";
  document.title = cfg.title || "Home";

  // ── storage (wrapped: storage can be unavailable) ────────────────────────────
  function loadHidden() {
    try { return JSON.parse(localStorage.getItem(HIDDEN_KEY) || "[]"); } catch (e) { return []; }
  }
  function saveHidden(list) {
    try { localStorage.setItem(HIDDEN_KEY, JSON.stringify(list)); } catch (e) {}
  }

  // ── clock ────────────────────────────────────────────────────────────────────
  function tick() {
    var d = new Date();
    document.getElementById("time").textContent =
      d.toLocaleTimeString([], { hour: "2-digit", minute: "2-digit" });
    document.getElementById("date").textContent =
      d.toLocaleDateString([], { weekday: "long", day: "numeric", month: "long" });
  }
  tick();
  setInterval(tick, 15000);

  // ── main tiles ───────────────────────────────────────────────────────────────
  function renderTiles() {
    tilesEl.innerHTML = "";
    cfg.tiles.forEach(function (t) {
      var el = document.createElement("div");
      el.className = "tile";
      el.tabIndex = 0;
      el.style.setProperty("--c", t.color || "#333");

      var installed = t.packages ? TV.firstInstalled(JSON.stringify(t.packages)) : "";
      var sub = "";
      if (t.packages && installed) sub = "App";
      else if (t.web) sub = t.webExperimental ? "Web (beta)" : "Web";
      else if (t.action) sub = "";
      else { sub = "Not installed"; el.classList.add("missing"); }

      el.innerHTML = '<span class="sub"></span><span class="name"></span>';
      el.querySelector(".sub").textContent = sub;
      el.querySelector(".name").textContent = t.name;
      el.onclick = function () { activateTile(t); };
      tilesEl.appendChild(el);
    });
  }

  function activateTile(t) {
    if (t.action === "settings") { TV.openSettings(); return; }
    if (t.packages) {
      var pkg = TV.firstInstalled(JSON.stringify(t.packages));
      if (pkg && TV.launchApp(pkg)) return;
    }
    if (t.web) {
      if (t.webExperimental) TV.toast(t.name + " app not installed. Opening the website; playback may be blocked by DRM.");
      TV.openWeb(t.web, t.ua || "default", t.cursor !== false);
      return;
    }
    if (t.install) {
      ask(t.name + " isn't installed. It can't run as a web page because of its DRM, so the official app is needed.",
        [["Open Play Store", function () { TV.openPlayStore(t.install); }], ["Cancel", null]]);
      return;
    }
    TV.toast(t.name + " is not installed");
  }

  // ── all apps ─────────────────────────────────────────────────────────────────
  var lastAppsSignature = "";

  // force=false: skip the DOM rebuild when the installed apps haven't changed (cheap resume).
  function renderApps(force) {
    var hidden = loadHidden().concat(cfg.hiddenApps || []);
    var apps = [];
    try { apps = JSON.parse(TV.listApps()); } catch (e) {}
    apps.sort(function (a, b) { return a.label.localeCompare(b.label); });

    var signature = JSON.stringify(apps) + "|" + hidden.join(",") + "|" + showHidden;
    if (!force && signature === lastAppsSignature) return false;
    lastAppsSignature = signature;

    var frag = document.createDocumentFragment();
    apps.forEach(function (a) {
      var isHidden = hidden.indexOf(a.pkg) !== -1;
      if (isHidden && !showHidden) return;
      var el = document.createElement("div");
      el.className = "tile" + (isHidden ? " hidden-app" : "");
      el.tabIndex = 0;
      el.dataset.pkg = a.pkg;
      // Icons are real image URLs served natively: decoded off-thread and cached by the WebView.
      var img = document.createElement("img");
      img.alt = "";
      img.loading = "lazy";
      img.decoding = "async";
      img.onerror = function () { img.style.visibility = "hidden"; };
      var src = TV.appIcon(a.pkg);
      if (src) img.src = src;
      var label = document.createElement("div");
      label.className = "label";
      label.textContent = a.label;
      el.appendChild(img);
      el.appendChild(label);
      el.onclick = function () { if (!TV.launchApp(a.pkg)) TV.toast("Can't open " + a.label); };
      frag.appendChild(el);
    });
    appsEl.innerHTML = "";
    appsEl.appendChild(frag);
    return true;
  }

  function toggleHide(pkg) {
    var list = loadHidden();
    var i = list.indexOf(pkg);
    if (i === -1) list.push(pkg); else list.splice(i, 1);
    saveHidden(list);
    renderApps(true);
    focusFirst(appsEl);
  }

  // ── dialog ───────────────────────────────────────────────────────────────────
  var dialogReturnFocus = null;
  function ask(text, buttons) {
    dialogReturnFocus = document.activeElement;
    document.getElementById("dialog-text").textContent = text;
    var box = document.getElementById("dialog-actions");
    box.innerHTML = "";
    buttons.forEach(function (b) {
      var el = document.createElement("div");
      el.className = "tile";
      el.tabIndex = 0;
      el.textContent = b[0];
      el.onclick = function () { closeDialog(); if (b[1]) b[1](); };
      box.appendChild(el);
    });
    dialog.hidden = false;
    focusFirst(box);
  }
  function closeDialog() {
    dialog.hidden = true;
    if (dialogReturnFocus) dialogReturnFocus.focus();
  }

  // ── spatial D-pad navigation ─────────────────────────────────────────────────
  function focusables() {
    var scope = dialog.hidden ? document : dialog;
    return Array.prototype.slice.call(scope.querySelectorAll(".tile"));
  }
  function focusFirst(container) {
    var el = container.querySelector(".tile");
    if (el) el.focus();
  }
  function center(r) { return { x: r.left + r.width / 2, y: r.top + r.height / 2 }; }

  function move(dir) {
    var cur = document.activeElement;
    var all = focusables();
    if (!cur || all.indexOf(cur) === -1) { if (all[0]) all[0].focus(); return; }
    var cr = cur.getBoundingClientRect(), c = center(cr);
    var best = null, bestScore = Infinity;
    all.forEach(function (el) {
      if (el === cur) return;
      var r = el.getBoundingClientRect(), p = center(r);
      var dx = p.x - c.x, dy = p.y - c.y;
      var primary, cross;
      // Edge-based test: a candidate must lie fully beyond the current tile's edge.
      if (dir === "left")  { if (r.right > cr.left + 2)   return; primary = -dx; cross = Math.abs(dy); }
      if (dir === "right") { if (r.left < cr.right - 2)   return; primary = dx;  cross = Math.abs(dy); }
      if (dir === "up")    { if (r.bottom > cr.top + 2)   return; primary = -dy; cross = Math.abs(dx); }
      if (dir === "down")  { if (r.top < cr.bottom - 2)   return; primary = dy;  cross = Math.abs(dx); }
      var score = primary + cross * 2.5;   // prefer staying in the same row/column
      if (score < bestScore) { bestScore = score; best = el; }
    });
    if (best) {
      best.focus();
      best.scrollIntoView({ block: "nearest", inline: "nearest" });
    }
  }

  document.addEventListener("keydown", function (e) {
    switch (e.key) {
      case "ArrowLeft":  move("left");  break;
      case "ArrowRight": move("right"); break;
      case "ArrowUp":    move("up");    break;
      case "ArrowDown":  move("down");  break;
      case "Enter":
        if (document.activeElement && document.activeElement.onclick) document.activeElement.onclick();
        break;
      case "Escape": window.onBackPressed(); break;   // desktop preview
      case "ContextMenu": window.onMenuPressed(); break;
      default: return;
    }
    e.preventDefault();
  });

  // ── hooks called from MainActivity ───────────────────────────────────────────
  window.onBackPressed = function () {
    if (!dialog.hidden) { closeDialog(); return; }
    if (showHidden) { showHidden = false; renderApps(true); }
    focusFirst(tilesEl);
  };
  window.onMenuPressed = function () {
    var el = document.activeElement;
    if (el && el.dataset && el.dataset.pkg) {
      var pkg = el.dataset.pkg;
      var label = el.querySelector(".label").textContent;
      var hidden = loadHidden().indexOf(pkg) !== -1;
      ask(label, [
        [hidden ? "Unhide" : "Hide from home", function () { toggleHide(pkg); }],
        ["App info", function () { TV.openAppInfo(pkg); }],
        [showHidden ? "Hide hidden apps" : "Show hidden apps", function () { showHidden = !showHidden; renderApps(true); focusFirst(appsEl); }],
        ["Cancel", null]
      ]);
    }
  };
  window.onHomePressed = function () {
    if (!dialog.hidden) closeDialog();
    focusFirst(tilesEl);
  };
  window.onLauncherResume = function () {
    // Apps may have been installed/removed while we were away. Rebuild only if something changed,
    // so coming back home is instant on a slow box.
    var focusedPkg = document.activeElement && document.activeElement.dataset && document.activeElement.dataset.pkg;
    var tileIndex = Array.prototype.indexOf.call(tilesEl.children, document.activeElement);
    renderTiles();
    var rebuilt = renderApps(false);
    if (tileIndex >= 0 && tilesEl.children[tileIndex]) tilesEl.children[tileIndex].focus();
    else if (focusedPkg && appsEl.querySelector('[data-pkg="' + focusedPkg + '"]'))
      appsEl.querySelector('[data-pkg="' + focusedPkg + '"]').focus();
    else if (rebuilt || !document.activeElement || document.activeElement === document.body) focusFirst(tilesEl);
  };

  renderTiles();
  renderApps(true);
  focusFirst(tilesEl);

  // ── desktop preview mock ─────────────────────────────────────────────────────
  function makeMock() {
    var fake = [
      { pkg: "com.netflix.ninja", label: "Netflix" },
      { pkg: "com.liskovsoft.smarttubetv.beta", label: "SmartTube" },
      { pkg: "com.android.vending", label: "Play Store" },
      { pkg: "com.example.bloat1", label: "Weather Pro" },
      { pkg: "com.example.bloat2", label: "Game Center" }
    ];
    var installed = fake.map(function (a) { return a.pkg; });
    return {
      firstInstalled: function (j) { var l = JSON.parse(j); for (var i = 0; i < l.length; i++) if (installed.indexOf(l[i]) !== -1) return l[i]; return ""; },
      launchApp: function (p) { console.log("launch", p); return installed.indexOf(p) !== -1; },
      openWeb: function (u, ua, c) { console.log("web", u, ua, c); },
      openPlayStore: function (p) { console.log("store", p); },
      openSettings: function () { console.log("settings"); },
      openAppInfo: function (p) { console.log("info", p); },
      listApps: function () { return JSON.stringify(fake); },
      appIcon: function () { return ""; },
      toast: function (m) { console.log("toast", m); }
    };
  }
})();
