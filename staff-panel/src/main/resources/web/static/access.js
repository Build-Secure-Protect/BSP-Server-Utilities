"use strict";
// The ACCESS page (SU-255; VA-SU1, D1066 to D1077, set CI layout A): network maintenance and the network whitelist on
// BSP-Velocity Additions, and its allow list. More › Access on computer and phone. Two switch cards (maintenance with its
// end and the alert-pause tick, CHANGE END; the whitelist), the allow list under them (search known players or type a
// name, REMOVE with two presses). Other ranks see it greyed with the rank it needs (D1067); the proxy not reporting
// greys every key under a red line (D1074). While maintenance or the whitelist is on, a gold line sits in the alert bar
// above every tab, for every rank (D1075); a tap opens ACCESS. The rules are the panel's (AccessDesk), not only these
// keys. Text from the network is set with textContent only.

const AccessView = (() => {
  const SURE_MS = 3000, ENDS = [[30, "30 min"], [60, "1 h"], [120, "2 h"], [360, "6 h"], [0, "No end"]];
  const st = { data: null, err: "", msg: "", msgCls: "", armed: null, busy: false, pick: 120, custom: "", tick: true,
    changeOpen: false, changePick: null, changeCustom: "", q: "", found: [], findTok: 0, hi: -1, focusK: null, bannerSig: "" };
  let host = null, parts = null, timer = 0, skew = 0, loadTok = 0, retry = 0;
  const now = () => Date.now() + skew; // the panel's clock, as near as the last answer says (the proxy's times are set by it)

  // ---------------------------------------------------------------- words
  const two = (n) => String(n).padStart(2, "0");
  const hm = (t) => { const d = new Date(t); return two(d.getHours()) + ":" + two(d.getMinutes()); };
  const hms = (t) => hm(t) + ":" + two(new Date(t).getSeconds());
  const day = (t) => new Date(t).toLocaleDateString("en-GB", { day: "numeric", month: "short" });
  const sameDay = (t) => new Date(t).toDateString() === new Date().toDateString();
  const when = (t) => sameDay(t) ? hm(t) : day(t) + " " + hm(t);
  const mmss = (ms) => { const s = Math.max(0, Math.ceil(ms / 1000)); return Math.floor(s / 60) + ":" + two(s % 60); };
  function left(ms) {
    const m = Math.max(0, Math.round(ms / 60000));
    if (m < 60) return m + " min left";
    const h = Math.floor(m / 60), r = m % 60;
    return h + " h " + (r ? r + " min " : "") + "left";
  }
  function forHow(min) {
    if (!min) return "with no end";
    const h = Math.floor(min / 60), m = min % 60;
    return "for " + (h === 0 ? m + " min" : m === 0 ? h + " h" : h + " h " + m + " min");
  }
  const state = () => st.data && st.data.state;
  const reporting = () => !!(st.data && st.data.reporting);
  const can = (what) => !!(st.data && st.data.can && st.data.can[what]);
  const warning = () => { const s = state(); return s && reporting() && s.maintenance.on && s.maintenance.warningEndsAt > now() ? s.maintenance.warningEndsAt : 0; };
  const since = (t) => t ? " since " + when(t) : "";
  const onlineAt = (name) => {
    if (typeof live === "undefined" || !live || !live.players) return "";
    const p = live.players.find((x) => String(x.name).toLowerCase() === String(name).toLowerCase());
    return p ? p.server || "" : "";
  };
  function key(text, cls, fn) {
    const b = el("button", "mdkey" + (cls ? " " + cls : ""), text); b.type = "button";
    if (fn) b.addEventListener("click", fn);
    return b;
  }
  const rank = (r) => el("span", "rk " + r.toUpperCase(), r);
  function say(text, cls) { st.msg = text || ""; st.msgCls = cls || ""; }
  // A key with two presses: SURE? while armed; plainCls is what it goes back to.
  function sureKey(armed, text, plainCls, fn) {
    const b = key(armed ? "SURE? " + text : text, armed ? plainCls.replace(/\b(pri|dg)\b/g, "") + " sure" : plainCls, fn);
    b.dataset.plain = "mdkey " + plainCls; b.dataset.text = text; b.classList.add("acsurekey");
    return b;
  }
  // The armed press is forgotten (another end, minutes typed): every SURE? key goes back to its words, with no redraw.
  function disarm() {
    if (!st.armed) return;
    st.armed = null;
    document.querySelectorAll(".acpage .acsurekey").forEach((b) => { b.className = b.dataset.plain + " acsurekey"; b.textContent = b.dataset.text; });
    document.querySelectorAll(".acpage .acpress").forEach((e) => e.remove());
    document.querySelectorAll(".acpage .acprow.armed").forEach((e) => e.classList.remove("armed"));
  }

  // ---------------------------------------------------------------- reading
  async function load() {
    const tok = ++loadTok;
    const r = await call("/api/access", {});
    if (tok !== loadTok) return; // a newer read went out meanwhile: its answer counts
    if (r.ok) { st.data = r; st.err = ""; if (typeof r.now === "number") skew = r.now - Date.now(); } else { st.err = r.message || "ACCESS could not be read."; }
    // the gold line on every tab (D1075), drawn again only when what it says changes (not for a player joining)
    const s = st.data && st.data.state, sig = JSON.stringify([reporting(), s && s.maintenance, s && s.whitelist, reporting() ? 0 : st.data && st.data.heardAt]);
    if (sig !== st.bannerSig && typeof AlertsView !== "undefined") { st.bannerSig = sig; AlertsView.banner(); }
    if (host) redraw();
    tickWarning();
  }
  // The warning's countdown, in the strip and the card, once a second while it runs; then ACCESS is read again.
  function tickWarning() {
    clearInterval(timer); timer = 0;
    if (!warning()) return;
    timer = setInterval(() => {
      document.querySelectorAll(".acwarnleft").forEach((e) => { e.textContent = mmss(warning() - now()); });
      if (!warning()) { clearInterval(timer); timer = 0; load(); }
    }, 1000);
  }

  // ---------------------------------------------------------------- sending
  // A press with two steps (D1068): the first arms on the panel and here; the second within 3 s goes. Keys by change.
  const armedNow = (k) => st.armed && st.armed.k === k && Date.now() - st.armed.at <= SURE_MS;
  async function send(path, body, k) {
    if (st.busy) { say("Wait for the last change to finish.", "acrefuse"); redraw(); return; }
    const second = !!(k && armedNow(k)), sent = Date.now();
    st.busy = true; say(""); redraw();
    const r = await call(path, Object.assign({}, body, { second }), true);
    st.busy = false;
    if (r.ok && r.armed) {
      st.armed = { k, at: sent }; // from the press, as the panel times it: the page never shows SURE? longer than the panel takes it
      setTimeout(() => { if (st.armed && st.armed.k === k && !armedNow(k)) { st.armed = null; redraw(); } }, SURE_MS + 30);
    } else {
      st.armed = null;
      say(r.message, r.ok ? "acok" : "acrefuse");
      if (r.ok) {
        st.changeOpen = false;
        const shown = r.message;
        setTimeout(() => { if (st.msg === shown) { say(""); redraw(); } }, 10000); // the proxy's reply, for 10 s
      }
    }
    redraw(); // SURE? at once, not after the next read
    await load();
  }
  function endMinutes(pick, custom) {
    if (pick === null) return null; // nothing chosen yet (CHANGE END opens with no choice)
    if (pick !== -1) return pick;
    const n = Number(custom);
    return Number.isInteger(n) && n >= 1 && n <= 10080 ? n : null;
  }

  // ---------------------------------------------------------------- drawing
  function ends(pick, custom, onPick, onCustom, off, fk) {
    const row = el("div", "acends"); row.setAttribute("role", "group"); row.setAttribute("aria-label", "End after");
    ENDS.forEach(([m, label]) => {
      const c = key(label, "sm acend" + (pick === m ? " on" : ""), () => onPick(m)); c.disabled = off;
      c.setAttribute("aria-pressed", String(pick === m)); c.dataset.k = fk + ":" + m; row.appendChild(c);
    });
    const inp = el("input", "acmin" + (pick === -1 ? " on" : "")); inp.type = "number"; inp.min = "1"; inp.max = "10080"; inp.placeholder = "… minutes";
    inp.setAttribute("aria-label", "End after, in minutes (1 to 10080)"); inp.dataset.k = fk + ":min";
    inp.value = custom; inp.disabled = off;
    const note = el("span", "acnote");
    const words = (v) => { const n = Number(v); return v === "" ? "" : Number.isInteger(n) && n >= 1 && n <= 10080 ? "= " + forHow(n).slice(4) + " · up to 7 days" : "1 to 10080 minutes (7 days)"; };
    if (pick === -1) note.textContent = words(custom);
    // typed in place, with no redraw: the key reads the minutes when pressed
    // typing picks the minutes too (focus alone is not always told, as in a window behind another): never an old chip's end
    // only typing picks the minutes (tabbing through the box leaves the chip lit)
    const mine = () => { onPick(-1); row.querySelectorAll(".acend").forEach((b) => { b.classList.remove("on"); b.setAttribute("aria-pressed", "false"); }); inp.classList.add("on"); };
    inp.addEventListener("input", () => { onCustom(inp.value); mine(); note.textContent = words(inp.value); disarm(); });
    row.appendChild(inp); row.appendChild(note);
    return row;
  }
  function tick(off) {
    const t = el("label", "actick" + (off ? " acgrey" : ""));
    const c = el("input"); c.type = "checkbox"; c.checked = st.tick; c.disabled = off; c.dataset.k = "tick";
    c.addEventListener("change", () => { st.tick = c.checked; st.armed = null; redraw(); });
    const g = el("span"); g.appendChild(el("b", null, "Also pause server alerts"));
    g.appendChild(el("span", "acnote", "The WORLDS switch's MAINTENANCE: 6 h, then on again by themselves. Turning network maintenance off ends it."));
    t.appendChild(c); t.appendChild(g);
    return t;
  }
  function maintCard() {
    const s = state(), m = s ? s.maintenance : null, on = !!(m && m.on), off = !can("maintenance") || !reporting() || st.busy;
    const c = el("div", "accard" + (on ? " on" : "") + (can("maintenance") ? "" : " acgrey"));
    const h = el("div", "acsect"); h.appendChild(el("span", null, "NETWORK MAINTENANCE")); h.appendChild(rank("Admin")); c.appendChild(h);
    const top = el("div", "acstaterow"); top.appendChild(el("span", "acstate" + (on ? " on" : ""), on ? "ON" : "OFF"));
    if (on) top.appendChild(el("span", "acleft", m.until ? left(m.until - now()) : "no end"));
    c.appendChild(top);
    if (!on) {
      c.appendChild(el("div", "acnote", "Players not on the allow list and without bypass get a 60 s warning, then are disconnected, and can't join until it ends."));
      const f = el("div", "acfield"); f.appendChild(el("span", "aclabel", "END AFTER"));
      f.appendChild(ends(st.pick, st.custom, (m2) => { if (m2 === st.pick) return; st.pick = m2; if (m2 === -1) disarm(); else { st.armed = null; redraw(); } }, (v) => { st.custom = v; }, off, "end"));
      c.appendChild(f);
      c.appendChild(tick(off));
      const row = el("div", "acrow"); row.appendChild(el("span", "grow"));
      const kNow = () => "on|" + endMinutes(st.pick, st.custom) + "|" + st.tick, k = kNow();
      if (armedNow(k)) row.appendChild(el("span", "acnote acpress", "Press again within 3 s"));
      const b = sureKey(armedNow(k), "TURN ON", "big", () => {
        const min = endMinutes(st.pick, st.custom);
        if (min === null) { say("Type the end in minutes, 1 to 10080 (7 days), or pick one.", "acrefuse"); redraw(); return; }
        send("/api/access/maintenance", { what: "on", minutes: min, pauseAlerts: st.tick }, kNow());
      });
      b.disabled = off; b.dataset.k = "mon"; row.appendChild(b); c.appendChild(row);
      return c;
    }
    const kv = el("div", "ackv");
    const pair = (a, b) => { kv.appendChild(el("span", null, a)); kv.appendChild(el("span", null, b)); };
    pair("Since", (m.since ? when(m.since) : "—") + (m.by ? " by " + m.by : ""));
    pair("Until", m.until ? when(m.until) : "no end");
    if (st.data.alertsLinked) pair("Alerts", "paused by this switch until it's turned off");
    c.appendChild(kv);
    const w = warning();
    if (w) {
      const strip = el("div", "acwarn"); const n = el("div", "account acwarnleft", mmss(w - now()));
      const g = el("div", "grow"); g.appendChild(el("div", "acnote", "Warning: then players not on the allow list and without bypass are disconnected."));
      strip.appendChild(n); strip.appendChild(g); c.appendChild(strip);
    }
    if (st.changeOpen) {
      const box = el("div", "acchange"); box.appendChild(el("div", "acsect gd", "CHANGE END"));
      box.appendChild(ends(st.changePick, st.changeCustom, (m2) => { if (m2 === st.changePick) return; st.changePick = m2; if (m2 === -1) { disarm(); redrawSoon(); } else { st.armed = null; redraw(); } },
        (v) => { st.changeCustom = v; }, off, "chg"));
      box.appendChild(el("div", "acgold", "This turns maintenance off and on again. Players not on the allow list who joined in between get the 60 s warning again."));
      c.appendChild(box);
    }
    const row = el("div", "acrow");
    const offKey = key("TURN OFF", "big", () => send("/api/access/maintenance", { what: "off" }, null)); offKey.disabled = off; offKey.dataset.k = "moff"; row.appendChild(offKey);
    row.appendChild(el("span", "grow"));
    if (st.changeOpen) {
      const cancel = key("CANCEL", "", () => { st.changeOpen = false; st.armed = null; st.focusK = "chgopen"; redraw(); }); cancel.dataset.k = "chgcancel"; row.appendChild(cancel);
      const k = "change|" + endMinutes(st.changePick, st.changeCustom);
      const go = sureKey(armedNow(k), "CHANGE END", "big pri", () => {
        const min = endMinutes(st.changePick, st.changeCustom);
        if (min === null) { say("Type the end in minutes, 1 to 10080 (7 days), or pick one.", "acrefuse"); redraw(); return; }
        send("/api/access/maintenance", { what: "change", minutes: min, pauseAlerts: false }, "change|" + min);
      });
      go.disabled = off || endMinutes(st.changePick, st.changeCustom) === null; go.dataset.k = "chggo"; row.appendChild(go);
    } else {
      // opens with nothing chosen: two presses without a choice must not turn a timed maintenance into one with no end
      const ch = key("CHANGE END", "big", () => { st.changeOpen = true; st.changePick = null; st.changeCustom = ""; st.focusK = "chg:30"; redraw(); }); ch.disabled = off; ch.dataset.k = "chgopen"; row.appendChild(ch);
    }
    c.appendChild(row);
    return c;
  }
  function whiteCard() {
    const s = state(), w = s ? s.whitelist : null, on = !!(w && w.on), off = !can("whitelist") || !reporting() || st.busy;
    const c = el("div", "accard" + (on ? " on" : "") + (can("whitelist") ? "" : " acgrey"));
    const h = el("div", "acsect"); h.appendChild(el("span", null, "NETWORK WHITELIST")); h.appendChild(rank("Owner")); c.appendChild(h);
    const top = el("div", "acstaterow"); top.appendChild(el("span", "acstate" + (on ? " on" : ""), on ? "ON" : "OFF"));
    if (on && w.since) top.appendChild(el("span", "acleft", "since " + when(w.since) + (w.by ? " by " + w.by : "")));
    c.appendChild(top);
    c.appendChild(el("div", "acnote", "Only players on the allow list, and staff with bypass, can join. Players already online stay."));
    if (!can("whitelist") && st.data) c.appendChild(el("div", "acnote", "Owners switch the whitelist."));
    c.appendChild(el("div", "grow"));
    const row = el("div", "acrow"); row.appendChild(el("span", "grow"));
    const k = "whitelist_on";
    const b = on ? key("TURN OFF", "big", () => send("/api/access/whitelist", { on: false }, null))
      : sureKey(armedNow(k), "TURN ON", "big", () => send("/api/access/whitelist", { on: true }, k));
    b.disabled = off; b.dataset.k = "wl"; row.appendChild(b); c.appendChild(row);
    return c;
  }
  function rows() {
    const box = el("div");
    const s = state(), list = s ? s.allowed : [];
    if (st.data && !s) box.appendChild(el("div", "acnote acpad", "The allow list isn't known until the proxy reports."));
    else if (!list.length) box.appendChild(el("div", "acnote acpad", st.data ? "Nobody is on the allow list." : ""));
    list.forEach((p) => {
      const k = "remove|" + p.name.toLowerCase();
      const r = el("div", "acprow" + (armedNow(k) ? " armed" : ""));
      r.appendChild(el("span", "acpn", p.name));
      if (p.uuid) r.appendChild(el("span", "acuu phonehide", p.uuid));
      else r.appendChild(el("span", "acnj", "not joined yet"));
      const at = onlineAt(p.name);
      if (at) r.appendChild(el("span", "aconl", "on " + at));
      r.appendChild(el("span", "grow"));
      if (can("allow")) {
        const b = sureKey(armedNow(k), "REMOVE", "sm dg", () => send("/api/access/allow", { add: false, name: p.name }, k));
        b.disabled = !reporting() || st.busy; b.dataset.k = "rm:" + p.name.toLowerCase(); b.setAttribute("aria-label", (armedNow(k) ? "Sure? Remove " : "Remove ") + p.name); r.appendChild(b);
      }
      box.appendChild(r);
    });
    return box;
  }

  // the add row is made once and kept, so typing in it never loses its place to a redraw
  function addRow() {
    const wrap = el("div", "acaddwrap");
    const row = el("div", "acadd");
    const inp = el("input", "acaddin"); inp.type = "text"; inp.maxLength = 16; inp.autocomplete = "off"; inp.spellcheck = false;
    inp.setAttribute("aria-label", "Add a player: a Minecraft name"); inp.setAttribute("role", "combobox"); inp.setAttribute("aria-autocomplete", "list");
    inp.setAttribute("aria-controls", "acdd"); inp.setAttribute("aria-expanded", "false");
    const add = key("ADD", "", () => addName(inp.value.trim()));
    row.appendChild(inp); row.appendChild(add); wrap.appendChild(row);
    const dd = el("div", "acdd hidden"); dd.id = "acdd"; dd.setAttribute("role", "listbox"); wrap.appendChild(dd);
    let t = 0;
    // the old suggestions go at once: they were for other letters
    inp.addEventListener("input", () => { st.q = inp.value.trim(); st.hi = -1; st.found = []; st.findTok++; drawDd(); clearTimeout(t); t = setTimeout(find, 250); });
    inp.addEventListener("keydown", (e) => {
      const opts = choices();
      if (e.key === "ArrowDown" || e.key === "ArrowUp") {
        e.preventDefault();
        if (opts.length) { st.hi = st.hi < 0 ? (e.key === "ArrowDown" ? 0 : opts.length - 1) : (st.hi + (e.key === "ArrowDown" ? 1 : opts.length - 1)) % opts.length; drawDd(); }
      } else if (e.key === "Enter") {
        e.preventDefault();
        // the name typed, exactly, unless the arrows chose a suggestion: never a player other than the one typed
        if (st.hi >= 0 && !dd.classList.contains("hidden") && opts.length) addName(opts[Math.min(st.hi, opts.length - 1)]);
        else addName(inp.value.trim());
      } else if (e.key === "Escape") { st.found = []; st.q = ""; st.hi = -1; inp.value = ""; drawDd(); }
    });
    inp.addEventListener("blur", () => setTimeout(() => { if (document.activeElement !== inp) { dd.classList.add("hidden"); } }, 200));
    inp.addEventListener("focus", () => drawDd());
    return { wrap, inp, add, dd };
  }
  async function find() {
    const q = st.q, tok = ++st.findTok;
    if (!/^[A-Za-z0-9_]{1,16}$/.test(q)) { st.found = []; drawDd(); return; }
    const r = await call("/api/players/find", { q });
    if (tok !== st.findTok) return;
    st.found = r.ok ? r.players : [];
    drawDd();
  }
  const listed = () => new Set(((state() && state().allowed) || []).map((p) => p.name.toLowerCase()));
  const typedOk = (q) => /^[A-Za-z0-9_]{1,16}$/.test(q) && !st.found.some((p) => String(p.name).toLowerCase() === q.toLowerCase()) && !listed().has(q.toLowerCase());
  /** The names the dropdown can add, in its order: known players not on the list, then the typed name. */
  function choices() {
    const on = listed(), out = st.found.slice(0, 6).filter((p) => !on.has(String(p.name).toLowerCase())).map((p) => p.name);
    if (st.q && typedOk(st.q)) out.push(st.q);
    return out;
  }
  function drawDd() {
    if (!parts) return;
    const dd = parts.add.dd; dd.textContent = "";
    const q = st.q;
    if (!q || !can("allow")) { dd.classList.add("hidden"); return; }
    const on = listed(), opts = choices(), lit = opts.length && st.hi >= 0 ? opts[Math.min(st.hi, opts.length - 1)] : null;
    let n = 0;
    const opt = (cls, isLit) => { const o = el("div", "acopt" + cls + (isLit ? " hi" : "")); o.id = "acopt-" + (n++); o.setAttribute("role", "option"); o.setAttribute("aria-selected", String(!!isLit)); return o; };
    st.found.slice(0, 6).forEach((p) => {
      const o = opt("", p.name === lit); o.appendChild(el("b", null, p.name));
      const already = on.has(String(p.name).toLowerCase());
      o.appendChild(el("span", "acnote", already ? "on the list already" : p.server ? "online on " + p.server : "has joined · offline"));
      o.appendChild(el("span", "grow"));
      if (!already) { const b = key("ADD", "sm pri", () => addName(p.name)); b.addEventListener("mousedown", (e) => e.preventDefault()); o.appendChild(b); }
      dd.appendChild(o);
    });
    if (typedOk(q)) {
      const o = opt("", q === lit && !st.found.some((p) => p.name === q)); const t = el("span"); t.appendChild(document.createTextNode("Add ")); t.appendChild(el("b", null, q)); t.appendChild(document.createTextNode(" as typed"));
      o.appendChild(t); o.appendChild(el("span", "acnj", "not joined yet")); o.appendChild(el("span", "grow"));
      const b = key("ADD", "sm", () => addName(q)); b.addEventListener("mousedown", (e) => e.preventDefault()); o.appendChild(b);
      dd.appendChild(o);
    }
    const shown = dd.children.length && document.activeElement === parts.add.inp;
    dd.classList.toggle("hidden", !shown);
    parts.add.inp.setAttribute("aria-expanded", String(!!shown));
    const litEl = dd.querySelector(".acopt.hi");
    if (litEl) parts.add.inp.setAttribute("aria-activedescendant", litEl.id); else parts.add.inp.removeAttribute("aria-activedescendant");
  }
  async function addName(name) {
    if (!name) return;
    if (!/^[A-Za-z0-9_]{1,16}$/.test(name)) { say("Not a Minecraft name: " + name + ".", "acrefuse"); redraw(); return; }
    await send("/api/access/allow", { add: true, name }, null);
    if (st.msgCls === "acok" && parts) { parts.add.inp.value = ""; st.q = ""; st.found = []; drawDd(); }
  }

  function redraw() {
    if (!host || !host.isConnected || !parts) return;
    // a minutes box being typed in, or a press under way, keeps its keys: drawn a moment later instead (a key drawn
    // again between mousedown and mouseup would lose the click)
    if (typingIn(parts.cards) || (typeof pressing !== "undefined" && pressing && Date.now() - pressing < 8000)) {
      clearTimeout(retry); retry = setTimeout(redraw, 700); return;
    }
    clearTimeout(retry);
    const d = st.data;
    // the key or box that has the keyboard keeps it through the redraw (read here too: focus events are not told to a window behind others)
    const act = document.activeElement;
    if (act && host.contains(act) && act.dataset && act.dataset.k) st.focusK = act.dataset.k;
    const fk = st.focusK;
    if (!(state() && state().maintenance.on)) st.changeOpen = false; // ended elsewhere (the console, the time limit)
    parts.status.textContent = "";
    if (d && d.reporting && d.state) {
      parts.status.className = "achchip";
      parts.status.appendChild(el("span", "acdot"));
      parts.status.appendChild(document.createTextNode("Proxy reporting · " + d.state.online + " online · " + d.state.lockedOut + " locked out"));
    } else if (d) {
      parts.status.className = "achchip red";
      parts.status.appendChild(el("span", "acdot"));
      parts.status.appendChild(document.createTextNode(d.heardAt ? "Proxy not reporting since " + hms(d.heardAt) : "Proxy not reporting"));
    }
    parts.red.textContent = "";
    if (st.err) parts.red.appendChild(el("div", "albanner", st.err));
    else if (d && !d.reporting) {
      const b = el("div", "albanner"); b.appendChild(el("span", "alchip alc-frozen", "PROXY"));
      const t = el("span", "grow"); t.appendChild(el("b", null, "The proxy isn't reporting."));
      t.appendChild(document.createTextNode(d.heardAt ? " Its last state was at " + hms(d.heardAt) + " and has expired. The keys come back when it reports again."
        : " BSP-Velocity Additions has not written its state since the panel started (or the panel's Redis login can't read it" + (d.keyError ? ": " + d.keyError : "") + ")."));
      b.appendChild(t); parts.red.appendChild(b);
      if (d.state) parts.red.appendChild(el("div", "acnote", "Last known, at " + hms(d.heardAt) + ":"));
    }
    parts.cards.textContent = "";
    parts.cards.classList.toggle("acfade", !!(d && !d.reporting));
    if (d) { parts.cards.appendChild(maintCard()); parts.cards.appendChild(whiteCard()); }
    parts.msg.textContent = "";
    if (st.msg) parts.msg.appendChild(el("div", st.msgCls || "acok", st.msg));
    const s = state();
    parts.count.textContent = "ALLOW LIST · " + (s ? s.allowed.length : "—");
    parts.list.classList.toggle("acfade", !!(d && !d.reporting));
    parts.add.wrap.classList.toggle("hidden", !can("allow") && !!d);
    parts.addNo.classList.toggle("hidden", can("allow") || !d);
    parts.add.inp.placeholder = "Add a player: search known players, or type a name";
    parts.add.inp.disabled = !reporting(); parts.add.add.disabled = !reporting();
    parts.rows.textContent = ""; parts.rows.appendChild(rows());
    drawDd();
    if (fk && (document.activeElement === document.body || !document.activeElement || !document.activeElement.isConnected)) {
      const back = host.querySelector('[data-k="' + CSS.escape(fk) + '"]');
      if (back && !back.disabled) back.focus({ preventScroll: true });
    }
  }
  let soon = 0;
  function redrawSoon() { clearTimeout(soon); soon = setTimeout(redraw, 50); }

  function view(main) {
    host = el("div", "acpage"); main.appendChild(host);
    const head = el("div", "achead"); head.appendChild(el("span", "actitle", "ACCESS")); head.appendChild(el("span", "acnote phonehide", "Who can join the network"));
    head.appendChild(el("span", "grow")); const status = el("span", "achchip"); head.appendChild(status); host.appendChild(head);
    const red = el("div", "acred"); host.appendChild(red);
    const cards = el("div", "accards"); host.appendChild(cards);
    const msg = el("div"); msg.setAttribute("aria-live", "polite"); host.appendChild(msg); // replies and refusals are read out
    const list = el("div", "acbox"); const bh = el("div", "acbh"); const count = el("span", "acsect", "ALLOW LIST");
    bh.appendChild(count); bh.appendChild(el("span", "grow")); bh.appendChild(el("span", "acnote phonehide", "let in during maintenance and while the whitelist is on"));
    list.appendChild(bh);
    const add = addRow(); list.appendChild(add.wrap);
    const addNo = el("div", "acnote acpad hidden", "Admins and Owners add and remove players."); list.appendChild(addNo);
    const rowsBox = el("div"); list.appendChild(rowsBox); host.appendChild(list);
    parts = { status, red, cards, msg, count, list, add, addNo, rows: rowsBox };
    // which key had the keyboard: kept through a redraw (focus leaves with the key drawn again), forgotten on a press elsewhere
    host.addEventListener("focusin", (e) => { if (e.target && e.target.dataset && e.target.dataset.k) st.focusK = e.target.dataset.k; });
    redraw();
    load();
  }

  /** The gold lines in the alert bar above every tab, for every rank (D1075). A tap opens ACCESS. */
  function bannerLines(bar) {
    const s = state();
    if (!s) return;
    // while the proxy is quiet, the last state it gave stays, said to be the last known (D1074: the keys grey on ACCESS)
    const quiet = !reporting() ? " (Last known at " + hms(st.data.heardAt) + ": the proxy isn't reporting.)" : "";
    const open = () => { if (typeof App !== "undefined" && App.openAccess) App.openAccess(); };
    if (s.maintenance.on) {
      const b = el("div", "albanner ab-gold acline" + (quiet ? " acstale" : "")); b.appendChild(el("span", "alchip alc-check", "NETWORK MAINTENANCE"));
      const t = el("span", "grow"); t.appendChild(el("b", null, "Network maintenance"));
      t.appendChild(document.createTextNode(since(s.maintenance.since) + (s.maintenance.by ? " by " + s.maintenance.by : "") + (s.maintenance.until ? ", until " + when(s.maintenance.until) + "." : ", no end.") + quiet));
      const w = warning();
      if (w) { t.appendChild(document.createTextNode(" Players not on the allow list are disconnected in ")); t.appendChild(el("b", "acwarnleft", mmss(w - now()))); t.appendChild(document.createTextNode(".")); }
      b.appendChild(t); const k = el("button", "alkey", "ACCESS ›"); k.type = "button"; k.addEventListener("click", open); b.appendChild(k);
      bar.appendChild(b);
    }
    if (s.whitelist.on) {
      const b = el("div", "albanner ab-gold acline" + (quiet ? " acstale" : "")); b.appendChild(el("span", "alchip alc-check", "WHITELIST"));
      const t = el("span", "grow"); t.appendChild(el("b", null, "Network whitelist"));
      t.appendChild(document.createTextNode(" on" + since(s.whitelist.since) + (s.whitelist.by ? " by " + s.whitelist.by : "") + ": only the allow list and staff with bypass can join." + quiet));
      b.appendChild(t); const k = el("button", "alkey", "ACCESS ›"); k.type = "button"; k.addEventListener("click", open); b.appendChild(k);
      bar.appendChild(b);
    }
  }

  setInterval(() => { if (host && !st.armed && !st.busy) redraw(); }, 30000); // the time left on the card
  setInterval(() => { if (host && !st.armed && !st.busy) load(); }, 60000); // the counts (a player joining sends no event)
  addEventListener("pointerdown", (e) => { if (!host || !host.contains(e.target)) st.focusK = null; }, true);

  function unmount() { host = null; parts = null; st.armed = null; st.changeOpen = false; st.q = ""; st.found = []; st.hi = -1; st.focusK = null; clearTimeout(retry); say(""); }
  function changed() { load(); }

  /** True while an alert pause this page started is on (the alerts' line says it ends with network maintenance). */
  const alertsLinked = () => !!(st.data && st.data.alertsLinked);

  return { load, view, unmount, changed, bannerLines, alertsLinked };
})();
