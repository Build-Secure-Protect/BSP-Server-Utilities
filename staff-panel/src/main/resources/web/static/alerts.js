"use strict";
// Server alerts on the panel (SU-168, look BL A confirmed in D835: R4 and R5 of tools/preview/alerts_refined.html).
// A strip above every tab while an alert is open (red; blue for planned restarts in their 5 minutes; gold for a server
// being checked, on WORLDS only), the state on each WORLDS tile, and RECENT ALERTS under the WORLDS grid. Read from
// /api/alerts at the start, on the live feed's "alerts" event, after a gap, and every minute.
// Times without alerts (SU-180, look BO A confirmed in D892: tools/preview/alertwindows_refined.html): the switch in the
// WORLDS header (ON, MAINTENANCE for 6 hours, PAUSED after a confirm), its strip on every tab, and RESTART WINDOWS
// with its form; Admins and Owners change them, Moderators see them greyed (D880).
const AlertsView = (() => {
  let data = null, loading = false, again = false, testMsg = "", testOk = false, showAll = false;
  let form = null, menuFor = null, modeMsg = "", modeOk = true, modeBusy = false, armed = null;
  const listeners = [];
  const RED = ["FROZEN", "CRASHED", "NO_ANSWER", "SILENT", "NOT_BACK", "PANEL"];
  const LABEL = { FROZEN: "FROZEN", CRASHED: "CRASHED", NO_ANSWER: "NO ANSWER", SILENT: "NOT SENDING", NOT_BACK: "NOT BACK", SLOW: "SLOW", PANEL: "PANEL",
    RESTARTING: "RESTARTING", CHECKING: "CHECKING", WINDOW: "WINDOW", MODS: "MODS", MAINTENANCE: "MAINTENANCE", PAUSED: "PAUSED" };
  const CHIP = { FROZEN: "alc-frozen", CRASHED: "alc-crashed", NO_ANSWER: "alc-crashed", SILENT: "alc-check", NOT_BACK: "alc-late", SLOW: "alc-slow", PANEL: "alc-frozen",
    RESTARTING: "alc-restart", CHECKING: "alc-check", WINDOW: "alc-restart", MODS: "alc-restart", MAINTENANCE: "alc-check", PAUSED: "alc-pause" };

  const two = (n) => String(n).padStart(2, "0");
  function time(ms) { const d = new Date(ms); return two(d.getHours()) + ":" + two(d.getMinutes()) + ":" + two(d.getSeconds()); }
  function hm(ms) { const d = new Date(ms); return two(d.getHours()) + ":" + two(d.getMinutes()); }
  function day(ms) {
    const d = new Date(ms), now = new Date(), start = new Date(now.getFullYear(), now.getMonth(), now.getDate()).getTime();
    if (ms >= start) return "today " + hm(ms);
    if (ms >= start - 86400000) return "yesterday " + hm(ms);
    if (ms >= start - 6 * 86400000) return d.toLocaleDateString("en-GB", { weekday: "short" }) + " " + hm(ms);
    return d.toLocaleDateString("en-GB", { day: "numeric", month: "short" }) + " " + hm(ms);
  }
  function length(ms) {
    const s = Math.max(0, Math.round(ms / 1000));
    if (s < 60) return s + " s";
    if (s < 3600) return Math.floor(s / 60) + " min";
    return Math.floor(s / 3600) + " h" + (Math.floor(s % 3600 / 60) ? " " + Math.floor(s % 3600 / 60) + " min" : "");
  }
  function chip(kind, extra) {
    const c = el("span", "alchip " + (CHIP[kind] || "alc-check"), LABEL[kind] || kind);
    if (extra) c.appendChild(extra);
    return c;
  }
  function dots(n, of) { const d = el("span", "aldots"); for (let i = 0; i < of; i++) d.appendChild(el("i", i < n ? "on" : "")); return d; }
  const portWords = { OPEN: "port open", CLOSED: "port closed", NO_ANSWER: "no answer", UNKNOWN: "no address" };

  async function load() {
    if (loading) { again = true; return; }
    loading = true;
    const r = await call("/api/alerts", {});
    loading = false;
    if (r && r.ok) { data = r; changed(); }
    if (again) { again = false; load(); }
  }
  function changed() { banner(); listeners.forEach((f) => { try { f(); } catch (e) { /* one view's trouble is its own */ } }); }

  // ------------------------------------------------------------------ the strip above every tab (R4)
  function banner() {
    const bar = $("alertbar"); if (!bar) return;
    bar.textContent = "";
    if (typeof AccessView !== "undefined") AccessView.bannerLines(bar); // network maintenance and the whitelist, first (D1075)
    const onWorlds = typeof tab !== "undefined" && tab === "Worlds";
    if (data) {
      const q = data.quiet;
      if (q && q.mode !== "ON") bar.appendChild(modeLine(q)); // maintenance or paused: on every tab (R3)
      (data.open || []).forEach((a) => bar.appendChild(alertLine(a, onWorlds)));
      const quiet = q && q.mode !== "ON"; // alerts off: no line promises an alert that will not come
      const states = quiet ? {} : data.servers || {}, names = Object.keys(states);
      const restarting = names.filter((n) => states[n].state === "RESTARTING");
      if (restarting.length) {
        const b = el("div", "albanner ab-blue"); b.appendChild(chip("RESTARTING"));
        const t = el("span", "grow");
        if (restarting.length === 1) {
          const s = states[restarting[0]];
          t.appendChild(el("b", null, restarting[0]));
          t.appendChild(document.createTextNode(" said it was stopping at " + time(s.since) + " (planned). An alert if it is not back by " + time(s.until) + "."));
        } else {
          t.appendChild(el("b", null, restarting.length + " servers"));
          t.appendChild(document.createTextNode(" are restarting (planned): " + restarting.join(", ") + ". An alert for any not back within 5 minutes."));
        }
        b.appendChild(t); bar.appendChild(b);
      }
      const inWindow = names.filter((n) => states[n].state === "WINDOW");
      if (onWorlds && inWindow.length) { // R1: servers in their restart window, on WORLDS
        const b = el("div", "albanner ab-blue"); b.appendChild(chip("WINDOW"));
        const t = el("span", "grow");
        inWindow.forEach((n, i) => { if (i) t.appendChild(document.createTextNode(i === inWindow.length - 1 ? " and " : ", ")); t.appendChild(el("b", null, n)); });
        const until = Math.max(...inWindow.map((n) => states[n].until || 0));
        t.appendChild(document.createTextNode((inWindow.length === 1 ? " is" : " are") + " in " + (inWindow.length === 1 ? "its" : "their") + " restart window until " + hm(until) + ": no alerts for "
          + (inWindow.length === 1 ? "it" : "them") + " until then."));
        b.appendChild(t); bar.appendChild(b);
      }
      const checking = names.filter((n) => states[n].state === "CHECKING");
      if (onWorlds && checking.length) {
        const b = el("div", "albanner ab-gold"); b.appendChild(chip("CHECKING"));
        const t = el("span", "grow");
        checking.forEach((n, i) => {
          if (i) t.appendChild(document.createTextNode("; "));
          t.appendChild(el("b", null, n));
          t.appendChild(document.createTextNode(" quiet since " + time(states[n].since) + ", check " + states[n].checks + " of " + states[n].of));
        });
        t.appendChild(document.createTextNode("."));
        b.appendChild(t); bar.appendChild(b);
      }
    }
    bar.classList.toggle("hidden", !bar.children.length);
    document.documentElement.style.setProperty("--alerth", bar.children.length ? bar.offsetHeight + "px" : "0px");
  }
  function modeLine(q) {
    const paused = q.mode === "PAUSED";
    const b = el("div", "albanner " + (paused ? "ab-pause" : "ab-gold")); b.appendChild(chip(q.mode));
    const t = el("span", "grow");
    t.appendChild(el("b", null, paused ? "Alerts are paused" : "Alerts are off"));
    t.appendChild(document.createTextNode(paused
      ? " since " + day(q.since) + " (" + q.by + "), " + length(Date.now() - q.since) + ": no alerts and no emails until someone resumes them."
      : " for maintenance since " + hm(q.since) + " (" + q.by + "). On again by themselves at " + hm(q.until)
        + (typeof AccessView !== "undefined" && AccessView.alertsLinked() ? ", or when network maintenance ends." : ".")));
    b.appendChild(t);
    if (data.canEdit) {
      const k = el("button", "alkey", paused ? "RESUME ALERTS" : "ALERTS ON"); k.type = "button"; k.dataset.keep = "al:modeon";
      k.addEventListener("click", () => setMode("ON", false));
      b.appendChild(k);
    }
    return b;
  }
  async function setMode(mode, sure) {
    if (modeBusy) return;
    modeBusy = true;
    const r = await call("/api/alerts/mode", { mode, sure }, true);
    modeBusy = false;
    modeOk = !!r.ok; modeMsg = r.message || "";
    setTimeout(() => { modeMsg = ""; changed(); }, 6000);
    await load();
    changed();
  }
  function alertLine(a, onWorlds) {
    const b = el("div", "albanner" + (a.kind === "SLOW" ? " ab-gold" : "")); b.appendChild(chip(a.kind));
    const t = el("span", "grow");
    if (a.kind === "PANEL") {
      t.appendChild(el("b", null, "The panel"));
      t.appendChild(document.createTextNode(" has heard no game server since " + time(a.since) + " (" + length(Date.now() - a.since) + "). Its own Redis or database link is the likely cause; server alerts wait until it hears one."));
    } else {
      t.appendChild(el("b", null, a.server));
      const said = {
        FROZEN: " stopped sending at " + time(a.since) + " (" + length(Date.now() - a.since) + " ago); its port still answers. Restart it in Pterodactyl.",
        CRASHED: " stopped sending at " + time(a.since) + " (" + length(Date.now() - a.since) + " ago); its port is closed: crashed, or killed.",
        NO_ANSWER: " stopped sending at " + time(a.since) + " (" + length(Date.now() - a.since) + " ago); its address does not answer.",
        SILENT: " stopped sending at " + time(a.since) + " (" + length(Date.now() - a.since) + " ago); the panel has no address to check it.",
        NOT_BACK: " said it was stopping at " + time(a.since) + " and has not come back (" + length(Date.now() - a.since) + ").",
        SLOW: " has been very slow since " + time(a.since) + ".",
      }[a.kind] || " is out since " + time(a.since) + ".";
      t.appendChild(document.createTextNode(said));
    }
    t.appendChild(document.createTextNode(" " + emailWords(a, true)));
    b.appendChild(t);
    if (!onWorlds) {
      const k = el("button", "alkey", "WORLDS"); k.type = "button";
      k.addEventListener("click", () => { if (typeof Worlds !== "undefined") Worlds.home(); tab = "Worlds"; render(); });
      b.appendChild(k);
    }
    return b;
  }
  function emailWords(a, sentence) {
    if (a.emailed > 0) return sentence ? "Emailed " + hm(a.emailed) + "." : "emailed " + hm(a.emailed);
    if (a.mailing) return sentence ? "Emailing…" : "emailing…";
    if ((a.emailNote || "").startsWith("email failed")) return sentence ? "The email failed." : "email failed";
    if ((a.emailNote || "").startsWith("no email")) return sentence ? "No email." : "no email";
    if (a.emailNote) return sentence ? "Not emailed." : "not emailed";
    return "";
  }

  // ------------------------------------------------------------------ a WORLDS tile's state (R4)
  /** {cls, dot, chip, line} for a server's tile, or null when it is plainly fine. */
  function tileOf(server) {
    const s = data && data.servers ? data.servers[server] : null;
    if (!s) return null;
    if (data.quiet && data.quiet.mode !== "ON" && (s.state === "RESTARTING" || s.state === "WINDOW" || s.state === "CHECKING")) {
      return { cls: "", dot: "", chip: chip(data.quiet.mode), line: (s.state === "RESTARTING" ? "Planned stop " + hm(s.since) + " · " : "") + "not checked while alerts are off", lineCls: "mu" };
    }
    if (s.state === "MODS") return { cls: "al-blue", dot: "ad-blue", chip: chip("MODS"),
      line: "In maintenance (MODS) since " + hm(s.since) + (s.down ? " · down" : "") + " · no alerts until the MODS tab is done", lineCls: "al-blue" };
    if (s.state === "WINDOW") return { cls: "al-blue", dot: "ad-blue", chip: chip("WINDOW"),
      line: (s.down ? "Down since " + hm(s.since) + " · restart window until " : "Restart window until ") + hm(s.until) + " · no alerts until then", lineCls: "al-blue" };
    if (s.state === "RESTARTING") return { cls: "al-blue", dot: "ad-blue", chip: chip("RESTARTING"), line: "Planned stop " + time(s.since) + " · an alert if not back by " + time(s.until), lineCls: "al-blue" };
    if (s.state === "CHECKING") return { cls: "al-gold", dot: "ad-gold", chip: chip("CHECKING", dots(s.checks, s.of)), line: "Quiet since " + time(s.since) + " · check " + s.checks + " of " + s.of, lineCls: "al-gold" };
    if (s.state === "SLOW") return { cls: "al-gold", dot: "ad-gold", chip: chip("SLOW"), line: "Very slow since " + time(s.since), lineCls: "al-gold" };
    if (s.state === "NOT_BACK") return { cls: "al-red", dot: "ad-red", chip: chip("NOT_BACK"), line: "Stopped " + time(s.since) + ", not back · " + portWords[s.port], lineCls: "al-red" };
    return { cls: "al-red", dot: "ad-red", chip: chip(s.state), line: "Silent since " + time(s.since) + " · " + (portWords[s.port] || "no address"), lineCls: "al-red" };
  }

  // ------------------------------------------------------------------ RECENT ALERTS under the WORLDS grid (R4, R5)
  function recentBox(who) {
    const box = el("div", "alhist");
    const head = el("div", "alhh");
    head.appendChild(el("span", "wdtitle alhtitle", "RECENT ALERTS"));
    head.appendChild(el("span", "mu wdsmall", "the last 7 days"));
    head.appendChild(el("span", "grow"));
    const owner = who && who.rank === "OWNER";
    if (owner && data && data.email) {
      head.appendChild(el("span", "mu wdsmall" + (data.email.on ? "" : " alwarn"), data.email.on
        ? "Email on · to " + data.email.to + (data.email.to === 1 ? " address" : " addresses") : "Email off: " + data.email.why));
      const k = el("button", "wdkey ghost", "SEND TEST EMAIL"); k.type = "button"; k.dataset.keep = "al:test";
      k.disabled = !data.email.on;
      k.addEventListener("click", async () => {
        k.disabled = true; k.textContent = "SENDING…";
        const r = await call("/api/alerts/test", {}, true);
        testOk = !!r.ok; testMsg = r.message || (r.ok ? "Test email sent." : "The test email did not go.");
        changed();
      });
      head.appendChild(k);
    }
    box.appendChild(head);
    if (testMsg) { const m = el("div", testOk ? "okm" : "err", testMsg); m.classList.add("almsg"); box.appendChild(m); }
    if (!data) { box.appendChild(el("div", "note alrow", "Reading the alerts…")); return box; }
    const rows = data.recent || [];
    if (!rows.length) box.appendChild(el("div", "note alrow", "No alerts in the last 7 days."));
    rows.slice(0, showAll ? 50 : 8).forEach((a) => box.appendChild(row(a, owner)));
    if (rows.length > 8) {
      const k = el("button", "wdkey link alall", showAll ? "FEWER" : "ALL " + rows.length); k.type = "button";
      k.addEventListener("click", () => { showAll = !showAll; changed(); });
      box.appendChild(k);
    }
    return box;
  }
  function row(a, owner) {
    const r = el("div", "alrow");
    r.appendChild(el("span", "alt", day(a.since)));
    r.appendChild(el("span", "als", a.kind === "PANEL" ? "(the panel)" : a.server));
    const what = el("span", "alw"); what.appendChild(chip(a.kind));
    const len = (a.back || a.ended || Date.now()) - a.since;
    const words = a.kind === "WINDOW" ? (a.back > 0 ? "down " + hm(a.since) + " to " + hm(a.back) + ", inside its window" : a.ended === 0 ? "down since " + hm(a.since) + ", inside its window" : (a.note || "ended"))
      : a.ended === 0 ? "still out · " + length(Date.now() - a.since)
      : a.back > 0 ? ({ FROZEN: "port open", CRASHED: "port closed", NO_ANSWER: "no answer", SILENT: "no address", NOT_BACK: "planned stop", SLOW: "slow", PANEL: "heard no server" }[a.kind] || "") + " · " + length(len)
      : (a.note || "ended");
    what.appendChild(el("span", "mu wdsmall", " " + words)); r.appendChild(what);
    const mail = el("span", "alm" + ((a.emailNote || "").startsWith("email failed") ? " alwarn" : ""), emailWords(a, false));
    if (owner && a.emailNote) mail.title = a.emailNote; // the mail server's reason, for Owners (R4)
    r.appendChild(mail);
    r.appendChild(el("span", "alm", a.back > 0 ? "back " + hm(a.back) : ""));
    return r;
  }

  // ------------------------------------------------------------------ the switch in the WORLDS header (R1, R3, R4)
  function modeSwitch() {
    const wrap = el("span", "almode");
    if (!data || !data.quiet) return wrap;
    const q = data.quiet, can = !!data.canEdit;
    wrap.appendChild(el("span", "mu wdsmall", "Alerts"));
    const seg = el("span", "alseg" + (can ? "" : " dim"));
    const left = q.mode === "MAINTENANCE" ? Math.max(0, q.until - Date.now()) : 0;
    const items = [["ON", "ON"], ["MAINTENANCE", q.mode === "MAINTENANCE" ? "MAINTENANCE · " + Math.floor(left / 3600000) + " H " + two(Math.floor(left % 3600000 / 60000)) : "MAINTENANCE"], ["PAUSED", "PAUSED"]];
    items.forEach(([m, label]) => {
      const b = el("button", q.mode === m ? "on m-" + m.toLowerCase() : "", label); b.type = "button"; b.dataset.keep = "al:mode:" + m;
      b.disabled = !can || modeBusy;
      if (m === "MAINTENANCE") b.title = q.mode === "MAINTENANCE" ? "6 more hours from now" : "No alerts for 6 hours, then on again by themselves";
      if (m === "PAUSED") b.title = "No alerts until someone resumes them (asks first)";
      b.addEventListener("click", () => {
        if (m === "PAUSED") { if (q.mode !== "PAUSED") confirmPause(); return; }
        if (m === "ON" && q.mode === "ON") return;
        setMode(m, false);
      });
      seg.appendChild(b);
    });
    wrap.appendChild(seg);
    if (!can) wrap.appendChild(el("span", "wdkey ghost dimkey", "Admin"));
    if (modeMsg) wrap.appendChild(el("span", "wdsmall " + (modeOk ? "almsgok" : "alwarn"), modeMsg));
    return wrap;
  }
  // the confirm before pausing (R3)
  function confirmPause() {
    const bg = el("div", "almodalbg"), m = el("div", "almodal");
    m.setAttribute("role", "dialog"); m.setAttribute("aria-modal", "true");
    m.appendChild(el("h4", null, "Pause every server alert?"));
    const p1 = el("p"); p1.appendChild(document.createTextNode("No server is checked and no alert email goes until someone presses "));
    p1.appendChild(el("b", null, "RESUME ALERTS")); p1.appendChild(document.createTextNode(", however long that is. An email says you paused them."));
    m.appendChild(p1);
    m.appendChild(el("p", "mu", "For a few hours of work, use MAINTENANCE instead: it turns itself off after 6 hours."));
    const row = el("div", "almodalkeys");
    const no = el("button", "wdkey ghost", "CANCEL"); no.type = "button";
    const yes = el("button", "wdkey alpausekey", "PAUSE ALERTS"); yes.type = "button";
    const close = () => { bg.remove(); removeEventListener("keydown", esc, true); };
    const esc = (e) => { if (e.key === "Escape") { e.stopPropagation(); close(); } };
    no.addEventListener("click", close);
    bg.addEventListener("click", (e) => { if (e.target === bg) close(); });
    yes.addEventListener("click", () => { close(); setMode("PAUSED", true); });
    addEventListener("keydown", esc, true);
    row.appendChild(no); row.appendChild(yes); m.appendChild(row); bg.appendChild(m);
    document.body.appendChild(bg);
    no.focus();
  }

  // ------------------------------------------------------------------ RESTART WINDOWS under the tiles (R1, R2, R4, R5)
  const DAYS = ["Mon", "Tue", "Wed", "Thu", "Fri", "Sat", "Sun"];
  const mins = (t) => { const m = /^(\d{1,2}):(\d{2})$/.exec(t || ""); return m ? +m[1] * 60 + +m[2] : -1; };
  function daysText(w) {
    if (w.date) { const d = new Date(w.date + "T12:00:00"); return d.toLocaleDateString("en-GB", { weekday: "short", day: "numeric", month: "short", year: "numeric" }); }
    if ((w.days || []).length === 7) return "Every day";
    return (w.days || []).join(" ");
  }
  function windowsBox(who, names) {
    const can = data && data.canEdit;
    const box = el("div", "alwin");
    const head = el("div", "alhh");
    head.appendChild(el("span", "wdtitle alhtitle", "RESTART WINDOWS"));
    head.appendChild(el("span", "mu wdsmall", "UK time · no alerts for these servers inside these times"));
    head.appendChild(el("span", "grow"));
    const add = el("button", "wdkey pri", can ? "+ ADD WINDOW" : "+ ADD WINDOW · Admin"); add.type = "button"; add.dataset.keep = "al:addwin";
    add.disabled = !can || !!form;
    add.addEventListener("click", () => { form = { id: "", all: false, servers: [], every: true, days: [], one: false, date: "", from: "06:00", to: "06:10", note: "", msg: "" }; menuFor = null; changed(); });
    head.appendChild(add);
    box.appendChild(head);
    if (!data) { box.appendChild(el("div", "note alwrow", "Reading…")); return box; }
    const list = data.windows || [];
    if (!list.length && !form) box.appendChild(el("div", "note alwrow", "No restart windows. A server that says it is stopping still has 5 minutes to come back."));
    list.forEach((w) => {
      if (form && form.id === w.id) { box.appendChild(formBox(names)); return; }
      const r = el("div", "alwrow");
      const pills = el("span", "alpills");
      if (!(w.servers || []).length) pills.appendChild(el("span", "alpill", "All servers"));
      (w.servers || []).forEach((n) => pills.appendChild(el("span", "alpill", n)));
      r.appendChild(pills);
      r.appendChild(el("span", "mu wdsmall aldays", daysText(w)));
      r.appendChild(el("span", "altm", w.from + " – " + w.to));
      const by = el("span", "mu wdsmall alby", (w.by || "") + (w.note ? " · " + w.note : ""));
      if (w.openUntil) by.appendChild(el("span", "alnow", " · now"));
      r.appendChild(by);
      const keys = el("span", "alwkeys");
      if (can) {
        if (menuFor === w.id) {
          const ch = el("button", "wdkey ghost", "CHANGE"); ch.type = "button";
          ch.addEventListener("click", () => {
            form = { id: w.id, all: !(w.servers || []).length, servers: [...(w.servers || [])], every: !w.date && (w.days || []).length === 7, days: w.date ? [] : [...(w.days || [])],
              one: !!w.date, date: w.date || "", from: w.from, to: w.to, note: w.note || "", msg: "" };
            menuFor = null; changed();
          });
          const rm = el("button", "wdkey ghost aldanger", armed === w.id ? "SURE?" : "REMOVE"); rm.type = "button"; rm.dataset.keep = "al:rm:" + w.id;
          rm.addEventListener("click", async () => {
            if (armed !== w.id) { armed = w.id; changed(); setTimeout(() => { if (armed === w.id) { armed = null; changed(); } }, 3000); return; }
            armed = null; menuFor = null;
            const res = await call("/api/alerts/window/remove", { id: w.id }, true);
            modeOk = !!res.ok; modeMsg = res.ok ? "" : res.message; await load();
          });
          keys.appendChild(ch); keys.appendChild(rm);
        } else {
          const more = el("button", "wdkey ghost", "⋯"); more.type = "button"; more.title = "Change or remove"; more.dataset.keep = "al:menu:" + w.id;
          more.disabled = !!form;
          more.addEventListener("click", () => { menuFor = w.id; armed = null; changed(); });
          keys.appendChild(more);
        }
      }
      r.appendChild(keys);
      box.appendChild(r);
    });
    if (form && !form.id) box.appendChild(formBox(names));
    return box;
  }
  function why(f) {
    if (!f.all && !f.servers.length) return "Choose All servers or at least one server.";
    if (!f.one && !f.every && !f.days.length) return "Choose Every day, some days, or One date.";
    if (f.one && !f.date) return "Choose the date.";
    const a = mins(f.from), b = mins(f.to);
    if (a < 0 || b < 0) return "Choose from and to.";
    if (a === b) return "From and to are the same time.";
    return "";
  }
  function lengthText(f) {
    const a = mins(f.from), b = mins(f.to);
    if (a < 0 || b < 0 || a === b) return "";
    const m = (b - a + 1440) % 1440;
    const len = m < 60 ? m + (m === 1 ? " minute" : " minutes") : Math.floor(m / 60) + " h" + (m % 60 ? " " + (m % 60) + " min" : "");
    return len + (b < a ? ", past midnight into the next day" : "");
  }
  function formBox(names) {
    const f = form, box = el("div", "awform");
    const shown = [...new Set([...names, ...f.servers])];
    const pill = (label, on, fn, key) => { const b = el("button", "alpill alpb" + (on ? " on" : ""), label); b.type = "button"; b.dataset.keep = key; b.addEventListener("click", fn); return b; };
    const r1 = el("div", "alfrow"); r1.appendChild(el("b", null, "Servers"));
    const p1 = el("span", "alpills");
    p1.appendChild(pill("All servers", f.all, () => { f.all = !f.all; if (f.all) f.servers = []; changed(); }, "al:f:all"));
    shown.forEach((n) => p1.appendChild(pill(n, !f.all && f.servers.includes(n), () => { f.all = false; f.servers = f.servers.includes(n) ? f.servers.filter((x) => x !== n) : [...f.servers, n]; changed(); }, "al:f:s:" + n)));
    r1.appendChild(p1); box.appendChild(r1);
    const r2 = el("div", "alfrow"); r2.appendChild(el("b", null, "Days"));
    const p2 = el("span", "alpills");
    p2.appendChild(pill("Every day", f.every && !f.one, () => { f.every = true; f.one = false; f.days = []; changed(); }, "al:f:every"));
    DAYS.forEach((d) => p2.appendChild(pill(d, !f.every && !f.one && f.days.includes(d), () => { f.every = false; f.one = false; f.days = f.days.includes(d) ? f.days.filter((x) => x !== d) : [...f.days, d]; changed(); }, "al:f:d:" + d)));
    p2.appendChild(pill("One date", f.one, () => { f.one = true; f.every = false; f.days = []; changed(); }, "al:f:one"));
    r2.appendChild(p2);
    if (f.one) {
      const d = el("input", "altime"); d.type = "date"; d.value = f.date; d.dataset.keep = "al:f:date";
      d.addEventListener("input", () => { f.date = d.value; say(); });
      r2.appendChild(d);
    }
    box.appendChild(r2);
    const r3 = el("div", "alfrow"); r3.appendChild(el("b", null, "From"));
    const from = el("input", "altime"); from.type = "time"; from.step = 60; from.value = f.from; from.dataset.keep = "al:f:from";
    const to = el("input", "altime"); to.type = "time"; to.step = 60; to.value = f.to; to.dataset.keep = "al:f:to";
    r3.appendChild(from); r3.appendChild(el("b", "alto", "to")); r3.appendChild(to);
    const len = el("span", "mu wdsmall", lengthText(f)); r3.appendChild(len);
    box.appendChild(r3);
    const r4 = el("div", "alfrow"); r4.appendChild(el("b", null, "Note"));
    const note = el("input", "alnote"); note.type = "text"; note.maxLength = 80; note.placeholder = "Daily restart (optional)"; note.value = f.note; note.dataset.keep = "al:f:note";
    note.addEventListener("input", () => { f.note = note.value; });
    r4.appendChild(note); box.appendChild(r4);
    const r5 = el("div", "alfrow");
    const msg = el("span", "wdsmall " + (f.msg ? "alwarn" : "mu"), f.msg || why(f) || "Not saved yet");
    r5.appendChild(msg); r5.appendChild(el("span", "grow"));
    const cancel = el("button", "wdkey ghost", "CANCEL"); cancel.type = "button"; cancel.addEventListener("click", () => { form = null; changed(); });
    const save = el("button", "wdkey pri", f.busy ? "SAVING…" : "SAVE WINDOW"); save.type = "button"; save.dataset.keep = "al:f:save";
    save.disabled = !!why(f) || f.busy;
    save.addEventListener("click", async () => {
      f.busy = true; f.msg = ""; changed();
      const body = { id: f.id || undefined, all: f.all, servers: f.servers, days: f.one ? [] : f.every ? DAYS : f.days, date: f.one ? f.date : "", from: f.from, to: f.to, note: f.note };
      const r = await call("/api/alerts/window/save", body, true);
      f.busy = false;
      if (r.ok) { form = null; await load(); } else { f.msg = r.message || "Not saved."; changed(); }
    });
    r5.appendChild(cancel); r5.appendChild(save); box.appendChild(r5);
    const say = () => { len.textContent = lengthText(f); const w = why(f); msg.textContent = f.msg || w || "Not saved yet"; msg.className = "wdsmall " + (f.msg ? "alwarn" : "mu"); save.disabled = !!w || f.busy; };
    from.addEventListener("input", () => { f.from = from.value; f.msg = ""; say(); });
    to.addEventListener("input", () => { f.to = to.value; f.msg = ""; say(); });
    return box;
  }
  function editing() { return !!form; }

  function start() {
    load();
    setInterval(load, 60000); // in case an event was missed
    setInterval(() => { if (data && ((data.open || []).length || data.quiet && data.quiet.mode !== "ON")) changed(); }, 30000); // "4 min ago" and maintenance's time left move on
    addEventListener("resize", () => { const bar = $("alertbar"); if (bar) document.documentElement.style.setProperty("--alerth", bar.children.length ? bar.offsetHeight + "px" : "0px"); });
  }
  function onChange(f) { listeners.push(f); }
  return { start, load, banner, tileOf, recentBox, onChange, modeSwitch, windowsBox, editing };
})();
