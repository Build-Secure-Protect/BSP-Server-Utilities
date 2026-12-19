"use strict";
// The MODS tab (SU-251; D1043 to D1065, set CG layout C, R1 to R10). Owners only. The staged jars in a strip (+ JARS
// uploads, a chip opens its drawer); one tile per server with its changes, + ADD where a mod is not installed, the age of
// an offline server's mod list; the APPLY bar (MAINTENANCE NOW or NEXT RESTART, a fresh code, SURE? within 3 s). While a
// batch runs: the countdown with CANCEL, each tile's steps with KILL and WAIT 5 MORE, END MAINTENANCE. After it: the
// result and UNDO. Drawers from the right: a jar, CHECK, MAINTENANCE on its own, UNDO. Text from the network is set with
// textContent only.

const ModsTab = (() => {
  const MAX_JAR = 95000000, SURE_MS = 3000;
  const st = { staged: null, stagedErr: "", refused: [], uploading: null, plan: null, planErr: "", planning: false, planTok: 0, adds: new Set(),
    mode: "now", code: "", busy: false, armed: null, down: false, dirty: false, check: null, checking: false, batches: null, drawer: null, msg: "", msgCls: "", undo: null, pick: new Set() };
  let host = null, clock = 0, poll = 0, progEl = null;

  // ---------------------------------------------------------------- words
  const two = (n) => String(n).padStart(2, "0");
  const hm = (t) => { const d = new Date(t); return two(d.getHours()) + ":" + two(d.getMinutes()); };
  const hms = (t) => { const d = new Date(t); return hm(t) + ":" + two(d.getSeconds()); };
  const day = (t) => new Date(t).toLocaleDateString("en-GB", { day: "numeric", month: "short" });
  const when = (t) => day(t) + " " + hm(t);
  const mb = (b) => b >= 1e6 ? (b / 1e6).toFixed(1) + " MB" : Math.max(1, Math.round(b / 1e3)) + " kB";
  const mmss = (ms) => { const s = Math.max(0, Math.ceil(ms / 1000)); return Math.floor(s / 60) + ":" + two(s % 60); };
  function age(ms) {
    const m = Math.max(0, Math.round(ms / 60000));
    return m < 60 ? m + " min old" : m < 2880 ? Math.round(m / 60) + " h old" : Math.round(m / 1440) + " days old";
  }
  const desk = () => matchMedia("(min-width: 900px)").matches;
  function key(text, cls, fn, keep) {
    const b = el("button", "mdkey" + (cls ? " " + cls : ""), text); b.type = "button";
    if (keep) b.dataset.keep = keep;
    if (fn) b.addEventListener("click", fn);
    return b;
  }
  function chip(text, cls) { return el("span", "mdkt " + (cls || ""), text); }
  const liveOf = (bsp) => typeof live !== "undefined" && live.servers ? live.servers.find((s) => s.server.toLowerCase() === String(bsp).toLowerCase()) : null;
  const stagedById = (id) => (st.staged || []).find((j) => j.id === id);
  const running = () => !!(st.batches && st.batches.running > 0);
  const maint = () => st.batches && st.batches.maintenance && st.batches.maintenance.running ? st.batches.maintenance : null;
  const lastBatch = () => st.batches && st.batches.batches && st.batches.batches.length ? st.batches.batches[0] : null;
  const undoable = () => { const b = [...((st.batches && st.batches.batches) || [])].find((x) => x.state !== "cancelled" && x.kind !== "maintenance"); return !running() && b && b.kind === "apply" && ["done", "failed", "interrupted", "partly done"].includes(b.state) ? b : null; };
  function say(text, cls) { st.msg = text || ""; st.msgCls = cls || ""; }

  // ---------------------------------------------------------------- reading
  async function loadStaged() {
    const r = await call("/api/mods/staged", {});
    if (!r.ok) { st.stagedErr = r.message; return; }
    st.stagedErr = ""; st.staged = r.jars;
    const ids = new Set(st.staged.map((j) => j.id)); // an add for a jar no longer staged goes with it
    [...st.adds].forEach((a) => { if (!ids.has(a.split("|")[1])) st.adds.delete(a); });
  }
  async function loadBatches() { const r = await call("/api/mods/batches", {}); if (r.ok) st.batches = r; }
  async function loadCheck(fresh) {
    st.checking = true; if (host) draw();
    const r = await call("/api/mods/check", { fresh: !!fresh });
    st.checking = false; st.check = r; if (host) draw();
  }
  async function loadPlan() {
    if (!st.staged || !st.staged.length || running()) { st.planTok++; st.plan = null; st.planErr = ""; st.planning = false; return; }
    const tok = ++st.planTok; st.planning = true; if (host) draw();
    const r = await call("/api/mods/plan", { adds: [...st.adds] });
    if (tok !== st.planTok) return;
    st.planning = false;
    // a plan that could not be made comes back with no id: its message, never a plan of nothing (audit)
    if (r && typeof r.id === "string" && r.id) { st.plan = r; st.planErr = ""; } else { st.plan = null; st.planErr = (r && r.message) || "The plan could not be made."; }
    if (host) draw();
  }
  async function reload(withPlan) {
    const was = running();
    await Promise.all([loadStaged(), loadBatches()]);
    if (was && !running()) { say(""); withPlan = true; } // a batch just ended, by the poll or a live event: the plan again
    if (host) draw();
    if (withPlan) await loadPlan();
    timers();
  }

  // ---------------------------------------------------------------- uploading (one at a time, D1043; over 95 MB refused here and on the panel)
  function sendJar(file) {
    return new Promise((done) => {
      const x = new XMLHttpRequest();
      x.open("POST", "/api/mods/upload");
      x.setRequestHeader("X-BSP", "1"); x.setRequestHeader("Content-Type", "application/java-archive"); x.setRequestHeader("X-BSP-File", encodeURIComponent(file.name));
      x.timeout = 15 * 60 * 1000;
      x.upload.onprogress = (e) => { if (e.lengthComputable && progEl && progEl.isConnected) progEl.textContent = "Uploading " + file.name + " · " + Math.round(100 * e.loaded / e.total) + "%"; };
      x.onload = () => {
        if (x.status === 401) { location.href = "/login"; return; }
        try { done(JSON.parse(x.responseText)); } catch (e) {
          done({ ok: false, message: x.status === 413 ? file.name + " is over 95 MB, Cloudflare's limit for one upload. Put it on the servers by SFTP instead."
            : file.name + ": the panel did not answer the upload (" + x.status + ")." });
        }
      };
      x.onerror = () => done({ ok: false, message: file.name + ": the upload broke off. Send it again." });
      x.ontimeout = () => done({ ok: false, message: file.name + ": the upload took too long. Send it again, or by SFTP." });
      x.send(file);
    });
  }
  async function upload(files) {
    for (const f of files) {
      if (!/\.jar$/i.test(f.name)) { st.refused.push({ name: f.name, message: f.name + " is not a .jar." }); continue; }
      if (f.size > MAX_JAR) { st.refused.push({ name: f.name, message: f.name + " is over 95 MB, Cloudflare's limit for one upload. Put it on the servers by SFTP instead." }); continue; }
      st.uploading = f.name; draw();
      const r = await sendJar(f);
      st.uploading = null;
      if (!r.ok) st.refused.push({ name: f.name, message: r.message });
    }
    await reload(true);
  }

  // ---------------------------------------------------------------- the page
  function draw() {
    if (!host) return;
    if (st.down) { st.dirty = true; return; } // never under a press: the tap would land on a new button; drawn on release
    const h = hold();
    host.textContent = "";
    const page = el("div", "mdpage"); host.appendChild(page);
    head(page);
    if (st.msg) page.appendChild(el("div", st.msgCls || "note", st.msg));
    if (running()) runView(page); else planView(page);
    drawer();
    give(h);
  }

  function head(page) {
    const hd = el("div", "mdhead");
    hd.appendChild(el("span", "mdtitle", "MODS"));
    hd.appendChild(el("span", "mu mdsmall phonehide", "Update mods on the game servers"));
    hd.appendChild(el("span", "grow"));
    const c = st.check, hc = el("span", "mdhchip");
    const dot = el("i", "mddot " + (!c ? "off" : !c.ok ? "red" : c.ready ? "" : "amber")); hc.appendChild(dot);
    if (st.checking && !c) hc.appendChild(document.createTextNode("Asking Pterodactyl…"));
    else if (!c) hc.appendChild(document.createTextNode("Pterodactyl"));
    else if (!c.ok) { hc.appendChild(document.createTextNode("Pterodactyl: not reached")); hc.title = c.message || ""; }
    else {
      const n = (c.nodes || []).length, r = (c.nodes || []).filter((x) => x.reached).length;
      hc.appendChild(document.createTextNode("Pterodactyl · " + (c.servers || []).length + " servers · Wings " + r + " of " + n)); hc.title = c.message || "";
    }
    hc.classList.add("phonehide"); hd.appendChild(hc);
    hd.appendChild(key("CHECK", "sm", () => openDrawer({ kind: "check" }), "md:check"));
    const mt = key(desk() ? "MAINTENANCE" : "MAINT.", desk() ? "" : "sm", () => openDrawer({ kind: "maint" }), "md:maint"); mt.disabled = running(); hd.appendChild(mt);
    const u = undoable();
    if (u && !(resultShown() && lastBatch().id === u.id)) hd.appendChild(key(desk() ? "UNDO " + day(u.at).toUpperCase() : "UNDO", desk() ? "dg" : "dg sm", () => openDrawer({ kind: "undo" }), "md:undo")); // the result's own bar has it
    page.appendChild(hd);
  }

  // the staged jars (R1): + JARS, a chip per jar (tap: its drawer), refused ones in red until dismissed
  function strip(page, locked) {
    const s = el("div", "mdstrip");
    if (!locked) {
      const inp = el("input"); inp.type = "file"; inp.accept = ".jar"; inp.multiple = true; inp.className = "hidden";
      inp.addEventListener("change", () => { const f = [...inp.files]; inp.value = ""; if (f.length) upload(f); });
      const add = key("+ JARS", "pri", () => inp.click(), "md:jars"); add.disabled = !!st.uploading;
      s.appendChild(add); s.appendChild(inp);
    }
    const client = new Map(); ((st.plan && st.plan.clientSide) || []).forEach((c) => client.set(c.staged, c));
    (st.staged || []).forEach((j) => {
      const c = el("span", "mdjchip"); c.tabIndex = 0; c.setAttribute("role", "button"); c.dataset.keep = "md:jar:" + j.id;
      const m = j.mods[0] || { id: "?", version: "" };
      c.appendChild(document.createTextNode(m.id + (j.mods.length > 1 ? " +" + (j.mods.length - 1) : "") + " "));
      c.appendChild(el("span", "v", m.version));
      const cs = client.get(j.id);
      // "?" when the trusted setup could not be told (no TRUST MY SETUP yet, or it cannot be read), never "server" (audit)
      if (cs) c.appendChild(chip("CLIENT", "mdcl"));
      else if (st.plan && st.plan.clientUnknown) { const q = chip("?", "so"); q.title = st.plan.clientUnknown; c.appendChild(q); }
      else if (st.plan) c.appendChild(chip("server", "so"));
      const open = () => openDrawer({ kind: "jar", id: j.id });
      c.addEventListener("click", (ev) => { if (ev.target.classList.contains("x")) return; open(); });
      c.addEventListener("keydown", (ev) => { if (ev.key === "Enter") open(); });
      if (!locked) {
        const x = el("button", "x", "✕"); x.type = "button"; x.title = "Take it out of the batch";
        x.addEventListener("click", async () => { x.disabled = true; const r = await call("/api/mods/unstage", { id: j.id }, true); if (!r.ok) say(r.message, "err"); await reload(true); });
        c.appendChild(x);
      }
      s.appendChild(c);
    });
    (locked ? [] : st.refused).forEach((f, i) => {
      const c = el("span", "mdjchip bad"); c.title = f.message;
      c.appendChild(document.createTextNode(f.name + " · refused"));
      const x = el("button", "x", "✕"); x.type = "button"; x.title = "Dismiss"; x.addEventListener("click", () => { st.refused.splice(i, 1); draw(); });
      c.appendChild(x); s.appendChild(c);
    });
    if (st.uploading) { progEl = el("span", "mdjchip up", "Uploading " + st.uploading + "…"); s.appendChild(progEl); }
    page.appendChild(s);
    if (!locked) st.refused.forEach((f) => page.appendChild(el("div", "mdrefuse", f.message)));
  }

  /** Whether every staged jar is one of this batch's (a new jar staged since: the result has had its time). */
  function ownJars(b) {
    if (!st.staged || !st.staged.length) return false;
    const ids = new Set(); ((b.journal && b.journal.servers) || []).forEach((s) => (s.steps || []).forEach((x) => { if (x.staged) ids.add(x.staged); }));
    return st.staged.every((j) => ids.has(j.id));
  }
  const resultShown = () => { const b = lastBatch(); if (!b || !b.journal || running()) return false; return (!st.staged || !st.staged.length) ? !!(b.journal.servers && b.journal.servers.length) : ["failed", "interrupted", "partly done"].includes(b.state) && ownJars(b); };

  function planView(page) {
    const lb = lastBatch();
    if (lb && lb.journal && ["failed", "interrupted", "partly done"].includes(lb.state) && ownJars(lb)) resultView(page, lb); // its own jars still staged: the result stays above the plan
    strip(page, false);
    if (st.stagedErr) page.appendChild(el("div", "err", st.stagedErr));
    if (!st.staged) { page.appendChild(el("div", "note", "Reading the batch…")); return; }
    if (!st.staged.length) {
      const b = lastBatch();
      if (b && b.journal && b.journal.servers && b.journal.servers.length) { resultView(page, b); return; }
      page.appendChild(el("div", "note", "Stage jars with + JARS (each up to 95 MB; bigger ones by SFTP). Each is read for its mod ids, then the plan shows, server by server, which old jar goes out and what goes in."));
      return;
    }
    if (st.planErr) page.appendChild(el("div", "err", st.planErr));
    const p = st.plan;
    if (!p) { page.appendChild(el("div", "note", st.planning ? "Reading the servers' /mods…" : "")); return; }
    const tiles = el("div", "mdtiles");
    p.servers.forEach((s) => tiles.appendChild(planTile(s)));
    const sum = el("div", "mdtile sum");
    sum.appendChild(el("div", p.ok ? "note" : "mdrefuse", p.message));
    const gold = goldLine(p); if (gold) sum.appendChild(gold);
    if (st.planning) sum.appendChild(el("div", "note", "Reading again…"));
    tiles.appendChild(sum);
    page.appendChild(tiles);
    if (p.ok) applyBar(page);
  }

  function goldLine(p) {
    const diff = (p.clientSide || []).filter((c) => !c.sameFile);
    if (!diff.length) return null;
    const ids = [...new Set(diff.map((c) => c.id))];
    return el("div", "mdgold", ids.join(" and ") + (ids.length === 1 ? " is" : " are") + " in players' games: update the modpack to the same file" + (ids.length === 1 ? "" : "s") + ", then press TRUST MY SETUP in game.");
  }

  function stateBit(s) {
    const lv = liveOf(s.bsp), box = el("span", "mdstate");
    if (s.state === "offline") { box.appendChild(el("i", "mddot off")); box.appendChild(el("span", "mu", "off")); return box; }
    if (lv) { box.appendChild(el("i", "mddot")); box.appendChild(el("span", "mu", lv.count + " on")); return box; }
    box.appendChild(el("i", "mddot " + (s.state === "running" ? "" : "off"))); box.appendChild(el("span", "mu", s.state || "?")); return box;
  }

  function changeLine(c) {
    const line = el("div", "mdchg"), j = stagedById(c.staged), nv = j && j.mods[0] ? j.mods[0].version : c.file;
    line.appendChild(el("span", "idc", c.ids[0] + (c.ids.length > 1 ? " +" + (c.ids.length - 1) : "")));
    if (c.added) { line.appendChild(el("span", "ar", "+ " + nv + " (added)")); return line; }
    const olds = c.replaces.map((o) => o.version || o.file);
    line.appendChild(el("s", "mu", olds.join(", "))); line.appendChild(el("span", "ar", "→ " + nv));
    line.title = c.replaces.map((o) => o.file + (o.readNow ? " (read now: newer than the mod list)" : "")).join(", ") + " → " + c.file;
    return line;
  }

  function planTile(s) {
    const t = el("div", "mdtile" + (s.status === "LEFT_OUT" ? " grey" : s.status === "REFUSED" ? " bad" : s.status === "NOTHING" ? " quiet" : ""));
    const top = el("div", "mdtrow"); top.appendChild(el("span", "mdname", s.bsp || s.name)); top.appendChild(el("span", "grow"));
    if (s.status !== "LEFT_OUT" || s.bsp) top.appendChild(stateBit(s));
    t.appendChild(top);
    s.changes.forEach((c) => {
      const line = changeLine(c);
      if (c.added) { const u = el("button", "mdadd on", "✓ ADDED"); u.type = "button"; u.title = "Skip it here again"; u.addEventListener("click", () => toggleAdd(s.bsp, c.staged)); line.appendChild(u); }
      t.appendChild(line);
    });
    if (s.status === "LEFT_OUT") t.appendChild(el("div", "mdchg wrap mdwhy", s.message)); // the reason at full strength: it is what to act on
    if (s.status === "REFUSED") t.appendChild(el("div", "mdrefuse sm", s.message));
    if (s.status === "NOTHING" && !s.offers.length) t.appendChild(el("div", "dim mdsmall", "Nothing in the batch is installed here."));
    if (s.offers.length) {
      const o = el("div", "mdoffers");
      s.offers.forEach((f) => { const b = el("button", "mdadd", "+ ADD " + f.ids[0]); b.type = "button"; b.dataset.keep = "md:add:" + s.bsp + ":" + f.staged; b.title = f.file + " is not installed here: + ADD puts it on"; b.addEventListener("click", () => toggleAdd(s.bsp, f.staged)); o.appendChild(b); });
      t.appendChild(o);
    }
    s.notes.forEach((n) => t.appendChild(el("div", "note mdsmall", n)));
    if (s.bsp && s.state !== "running" && s.modListAt && s.status !== "LEFT_OUT") { // an offline server's list and its age (the brief)
      t.appendChild(el("div", "mdgoldt", "Mod list from " + when(s.modListAt) + " (" + age(Date.now() - s.modListAt) + ")" + (s.state === "offline" ? " · stays off" : "")));
    }
    return t;
  }

  function toggleAdd(bsp, staged) {
    const k = bsp + "|" + staged;
    if (st.adds.has(k)) st.adds.delete(k); else st.adds.add(k);
    st.armed = null;
    loadPlan();
  }

  // the APPLY bar (R1, R9): MAINTENANCE NOW or NEXT RESTART, the code, APPLY then SURE? APPLY within 3 s (D1054)
  function codeInput(keep) {
    const c = el("input", "mdcode"); c.type = "text"; c.inputMode = "numeric"; c.autocomplete = "one-time-code"; c.maxLength = 6; c.placeholder = "······"; c.value = st.code; c.dataset.keep = keep;
    c.addEventListener("input", () => { st.code = c.value.replace(/\D/g, "").slice(0, 6); if (c.value !== st.code) c.value = st.code; });
    return c;
  }
  function choices(box) {
    [["now", "MAINTENANCE NOW", "Titles at 60, 30, 5 to 1 s, stop, files, start"], ["next", "NEXT RESTART", "Files now, no stop: the new jars load at the next restart"]].forEach(([v, b, s]) => {
      const c = el("button", "mdchoice" + (st.mode === v ? " on" : "")); c.type = "button"; c.dataset.keep = "md:mode:" + v;
      c.appendChild(el("i", "radio")); const g = el("div"); g.appendChild(el("b", null, b)); g.appendChild(el("span", null, s)); c.appendChild(g);
      c.addEventListener("click", () => { st.mode = v; st.armed = null; draw(); });
      box.appendChild(c);
    });
  }
  /** A key pressed twice: the first asks the panel (SURE?), the second, within 3 s, sends the code. */
  // The armed key lives in st (by the key's data-keep), not in the button: the page is drawn again every second while a
  // batch runs, and a fresh button must still be the SURE? one (KILL in R3).
  const armedNow = (k) => st.armed && st.armed.k === k && Date.now() - st.armed.at <= SURE_MS;
  function twoStep(b, plain, first, second) {
    const k = b.dataset.keep;
    if (armedNow(k)) { b.textContent = "SURE? " + plain; b.classList.add("sure"); }
    b.addEventListener("click", async () => {
      if (b.disabled || st.busy) return;
      st.busy = true;
      try {
        if (!armedNow(k)) {
          const r = await first();
          if (!r.ok || !r.sure) { st.armed = null; say(r.message, "mdrefuse"); draw(); return; }
          say("");
          const a = st.armed = { k, at: Date.now() };
          setTimeout(() => { if (st.armed === a) { st.armed = null; if (host) draw(); } }, SURE_MS + 30);
          draw();
          return;
        }
        st.armed = null;
        const r = await second();
        st.code = "";
        if (!r.ok) { say(r.message, "mdrefuse"); } else say(r.message, "mdok");
        await reload(true);
        if (r.ok && !running() && /^(Applying|Undoing)/.test(r.message || "")) { say(""); draw(); } // over already: the result says it
      } finally { st.busy = false; }
    });
  }
  /** A plain key's action, once at a time (CANCEL, WAIT 5 MORE, END MAINTENANCE): a double tap sends once. */
  const once = (fn) => async () => { if (st.busy) return; st.busy = true; try { await fn(); } finally { st.busy = false; if (host) draw(); } };
  function applyBar(page) {
    const bar = el("div", "mdbar");
    const ch = el("div", "mdchoices"); choices(ch); bar.appendChild(ch);
    bar.appendChild(el("span", "grow phonehide"));
    const row = el("div", "mdcoderow"); row.appendChild(el("span", "note phonehide", "Code")); row.appendChild(codeInput("md:code"));
    const n = st.plan.servers.filter((s) => s.status === "CHANGES").length;
    const go = key("APPLY · " + n, "big pri", null, "md:apply"); go.disabled = st.planning; row.appendChild(go); bar.appendChild(row);
    twoStep(go, "APPLY · " + n,
      () => call("/api/mods/apply", { plan: st.plan.id, adds: [...st.adds], mode: st.mode }, true),
      () => call("/api/mods/apply", { plan: st.plan.id, adds: [...st.adds], mode: st.mode, second: true, code: st.code }, true));
    page.appendChild(bar);
  }

  // ---------------------------------------------------------------- a batch running (R2, R3) and its result (R4)
  const PIPS = ["WARNING", "STOP", "FILES", "START", "LIVE"];
  function pips(vals) {
    const p = el("div", "mdpips");
    PIPS.forEach((n, i) => { const v = vals[i] || ""; const [c, ...l] = v.split(" "); p.appendChild(el("span", "mdpip " + c, l.length ? l.join(" ") : n)); });
    return p;
  }
  function filesCount(s) { const steps = (s.steps || []).filter((x) => x.kind !== "folder"); return [steps.filter((x) => x.done).length, steps.length]; }
  /** A server's pips and state chip from its journal entry and, in maintenance, its phase. */
  function progress(s, ph, now) {
    const [d, n] = filesCount(s), f = n ? "FILES " + d + "/" + n : "FILES";
    const fl = s.status === "done" ? "done" : s.status === "put_back" || s.status === "stuck" ? "bad" : s.status === "not_started" ? "skip" : s.status === "running" ? "now " + f : "";
    if (!ph) return { pips: pips(["skip", "skip", fl, "skip", "skip"]), chip: s.status === "done" ? chip("FILES DONE", "ok") : s.status === "running" ? chip(f, "wait") : s.status === "pending" ? chip("WAITING", "off") : chip(String(s.status || "?").toUpperCase().replace("_", " "), "badk") };
    const p = ph.phase, ends = (st.batches && st.batches.maintenance && st.batches.maintenance.countdownEnds) || now;
    switch (p) {
      case "warning": return { pips: pips(["now " + mmss(ends - now)]), chip: chip("ALERTS PAUSED", "off") };
      case "stopping": return { pips: pips(["done", "now " + (ph.deadline ? "STOP " + mmss(ph.deadline - now) : "STOP")]), chip: chip("STOPPING", "wait") };
      case "stuck": return { pips: pips(["done", "bad NOT STOPPED"]), chip: chip("NOT STOPPED", "badk") };
      case "stopped": case "files": case "ready": return { pips: pips(["done", "done", p === "ready" ? "done" : "now " + f]), chip: chip(p === "ready" ? "STARTING" : f, "wait") };
      case "held": return { pips: pips(["done", "done", "skip", "now HELD", ""]), chip: chip("HELD · STOPPED", "wait") };
      case "starting": return { pips: pips(["done", "done", s.steps && s.steps.length ? "done" : "skip", "now START " + mmss((ph.deadline || now) - now)]), chip: chip("STARTING", "wait") };
      case "live": return { pips: pips(["done", "done", "done", "done", "done"]), chip: chip("LIVE · alerts on", "ok") };
      case "not_heard": return { pips: pips(["done", "done", "done", "done", "bad NOT HEARD"]), chip: chip("NOT HEARD · alerts on", "badk") };
      case "start_failed": return { pips: pips(["done", "done", "done", "bad START"]), chip: chip("START FAILED", "badk") };
      case "left_stopped": return { pips: pips(["done", "done", "bad PUT BACK", "skip", "skip"]), chip: chip("LEFT STOPPED · check /mods", "badk") };
      case "off": return { pips: pips(["skip", "skip", "now " + f, "skip", "skip"]), chip: chip("OFF · files only", "off") };
      case "off_done": case "off_kept": return { pips: pips(["skip", "skip", fl || "done", "skip", "skip"]), chip: chip("OFF · stays off", "off") };
      case "interrupted": return { pips: pips([]), chip: chip("INTERRUPTED", "badk") };
      case "cancelled": return { pips: pips(["skip", "skip", "skip", "skip", "skip"]), chip: chip("CANCELLED", "off") };
      default: return { pips: pips([]), chip: chip(p.toUpperCase(), "off") };
    }
  }

  /** Each jar going out with the one coming in for it (paired by the staged jar), "+ " for an added mod. */
  function changeLines(t, olds, news) {
    const line = (o, n) => { const l = el("div", "mdchg"); if (o) l.appendChild(el("s", "mu", o.file)); if (n) l.appendChild(el("span", "ar", (o ? "→ " : "+ ") + n.file)); t.appendChild(l); };
    if (!olds.some((o) => o.staged)) { // a journal from before the pairing
      olds.forEach((o, i) => line(o, news[i])); news.slice(olds.length).forEach((n) => line(null, n)); return;
    }
    news.forEach((n) => { const os = olds.filter((o) => o.staged === n.staged); if (!os.length) line(null, n); else os.forEach((o, i) => line(o, i === 0 ? n : null)); });
    olds.filter((o) => !news.some((n) => n.staged === o.staged)).forEach((o) => line(o, null));
  }

  function runTile(s, ph, now, locked, undo) {
    const prog = progress(s, ph, now);
    if (undo) s = Object.assign({}, s, { old: s.new || [], new: s.old || [] }); // UNDO: the new jars go out, the old ones come back
    const t = el("div", "mdtile" + (ph && (ph.phase === "stuck" || ph.phase === "not_heard" || ph.phase === "left_stopped") || s.status === "put_back" || s.status === "stuck" ? " bad" : ph && ph.phase === "live" ? " live" : ""));
    const top = el("div", "mdtrow"); top.appendChild(el("span", "mdname", s.bsp || s.name)); top.appendChild(el("span", "grow")); top.appendChild(prog.chip); t.appendChild(top);
    changeLines(t, s.old || [], s.new || []);
    t.appendChild(prog.pips);
    if (s.message) t.appendChild(el("div", "mdrefuse sm", s.message));
    if (!locked && ph && ph.phase === "stuck") {
      const k = el("div", "mdkeys");
      const w = key("WAIT 5 MORE", "dg sm", once(async () => { const r = await call("/api/mods/wait", { server: s.bsp }, true); say(r.message, r.ok ? "mdok" : "mdrefuse"); await reload(false); }), "md:wait:" + s.bsp);
      const kill = key("KILL", "sure sm", null, "md:kill:" + s.bsp);
      twoStep(kill, "KILL", () => call("/api/mods/kill", { server: s.bsp }, true), () => call("/api/mods/kill", { server: s.bsp, second: true }, true));
      k.appendChild(w); k.appendChild(kill); t.appendChild(k);
      t.appendChild(el("div", "note mdsmall", "The panel never kills on its own: KILL takes two presses."));
    }
    return t;
  }

  function runView(page) {
    const b = lastBatch(), m = maint(), now = Date.now();
    if (!b) { page.appendChild(el("div", "note", "Reading the batch…")); return; }
    const j = b.journal || {}, servers = j.servers || [];
    const phases = new Map(); (m && m.servers || []).forEach((x) => phases.set(x.bsp, x));
    const strip2 = el("div", "mdrun");
    if (m && m.canCancel) {
      const left = el("div"); left.appendChild(el("div", "mdcount", mmss(m.countdownEnds - now))); left.appendChild(el("div", "note", "until the stop")); strip2.appendChild(left);
      const g = el("div", "grow"); g.appendChild(el("div", "mdrunt", (j.kind === "maintenance" ? "MAINTENANCE" : j.kind === "undo" ? "UNDO · MAINTENANCE" : "MAINTENANCE") + " · BATCH " + when(b.at).toUpperCase()));
      g.appendChild(el("div", "note", "Players see \"Server going down\" · \"Maintenance in " + Math.max(1, Math.ceil((m.countdownEnds - now) / 1000)) + " s: please leave now\". Nothing changes in /mods until each server is off."));
      strip2.appendChild(g);
      strip2.appendChild(key("CANCEL", "dg", once(async () => { const r = await call("/api/mods/cancel", {}, true); say(r.message, r.ok ? "mdok" : "mdrefuse"); await reload(true); }), "md:cancel"));
    } else {
      const ph = [...phases.values()];
      const ran = ph.filter((x) => !x.phase.startsWith("off") && x.phase !== "cancelled"); // servers already off are not stopped
      const stopped = ran.filter((x) => !["warning", "stopping", "stuck"].includes(x.phase)).length, liveN = ph.filter((x) => x.phase === "live").length;
      let done = 0, all = 0; servers.forEach((s) => { const [d, n] = filesCount(s); done += d; all += n; });
      strip2.classList.add("files");
      strip2.appendChild(el("div", "mdrunt", m ? (j.kind === "maintenance" ? "MAINTENANCE" : "FILES") : "NEXT RESTART · FILES"));
      const g = el("div", "grow");
      g.appendChild(el("div", "note", m ? "Stopped " + stopped + " of " + ran.length + " · files " + done + " of " + all + " · live again " + liveN + " of " + ph.filter((x) => !x.phase.startsWith("off")).length
        : "Files " + done + " of " + all + " · no server is stopped; the new jars load at the next restart"));
      const bar = el("div", "mdprog"); const fill = el("i"); fill.style.width = (all ? Math.round(100 * done / all) : 0) + "%"; bar.appendChild(fill); g.appendChild(bar);
      strip2.appendChild(g);
      if (ph.some((x) => x.phase === "held")) strip2.appendChild(key("END MAINTENANCE", "pri", once(async () => { const r = await call("/api/mods/end", {}, true); say(r.message, r.ok ? "mdok" : "mdrefuse"); await reload(false); }), "md:end"));
    }
    page.appendChild(strip2);
    if (j.kind === "apply") strip(page, true);
    const tiles = el("div", "mdtiles");
    servers.forEach((s) => tiles.appendChild(runTile(s, phases.get(s.bsp), now, false, j.kind === "undo")));
    (j.leftOut || []).forEach((l) => { const t = el("div", "mdtile dim"); const top = el("div", "mdtrow"); top.appendChild(el("span", "mdname", l.bsp)); top.appendChild(el("span", "grow")); top.appendChild(chip("LEFT OUT", "off")); t.appendChild(top); t.appendChild(el("div", "note mdsmall", l.message)); tiles.appendChild(t); });
    tiles.appendChild(stepsTile(servers));
    page.appendChild(tiles);
  }

  // the last steps done, from the journal (each is in the Action Log too)
  function stepsTile(servers) {
    const t = el("div", "mdtile sum"); t.appendChild(el("div", "mdsect", "LAST STEPS · ACTION LOG · MODS"));
    const steps = [];
    servers.forEach((s) => (s.steps || []).forEach((x) => { if (x.done && x.kind !== "folder") steps.push([x.at, s.bsp, x]); }));
    steps.sort((a, b) => b[0] - a[0]);
    steps.slice(0, 5).forEach(([at, bsp, x]) => {
      const to = x.to.split("/").pop(), what = x.kind === "upload" ? to + " uploaded" : x.from.startsWith("/mods/") ? x.from.split("/").pop() + " → " + x.to.slice(0, x.to.lastIndexOf("/") + 1) : to + " → /mods";
      t.appendChild(el("div", "note mono mdsmall", hms(at) + " " + bsp + " · " + what));
    });
    if (!steps.length) t.appendChild(el("div", "note mdsmall", "No file has moved yet."));
    return t;
  }

  // the last batch, once it is over (R4)
  function resultView(page, b) {
    const j = b.journal, servers = j.servers || [];
    const ok = b.state === "done", n = servers.filter((s) => s.status === "done").length;
    const words = { done: "Done", failed: "Stopped by a failure", cancelled: "Cancelled", interrupted: "Interrupted", "partly done": "Partly done (a server was started during the countdown and kept its files)", undone: "Undone", "partly undone": "Partly undone" }[b.state] || b.state;
    page.appendChild(el("div", ok ? "mdok" : "mdrefuse", words + ": " + (j.kind === "maintenance" ? "maintenance on " + servers.length + " server" + (servers.length === 1 ? "" : "s")
      : (j.kind === "undo" ? "UNDO" : "files") + " done on " + n + " of " + servers.length + " server" + (servers.length === 1 ? "" : "s")) + (j.endedAt ? " at " + hm(j.endedAt) : "") + "."
      + (j.message ? " " + j.message : "") + " Stage new jars with + JARS for the next batch."));
    const tiles = el("div", "mdtiles");
    servers.forEach((s) => {
      const cut = b.state === "interrupted" && ["warning", "stopping", "stopped", "files", "ready", "starting", "stuck", "held"].includes(s.phase);
      const ph = s.phase ? { phase: cut ? "interrupted" : s.phase } : null;
      tiles.appendChild(runTile(s, ph, Date.now(), true, j.kind === "undo"));
    });
    page.appendChild(tiles);
    const u = undoable();
    if (u && u.id === b.id) {
      const bar = el("div", "mdbar mdundo");
      bar.appendChild(el("span", "mdsect amber", "LAST UPDATE"));
      bar.appendChild(el("span", "mdsmall", when(b.at) + " by " + b.by + " · " + n + " server" + (n === 1 ? "" : "s") + " · old jars in " + (j.oldDir || "/mods-old") + "/"));
      bar.appendChild(el("span", "grow"));
      bar.appendChild(key("UNDO", "dg big", () => openDrawer({ kind: "undo" }), "md:undo2"));
      page.appendChild(bar);
    }
  }

  // ---------------------------------------------------------------- drawers (R5 to R8)
  function openDrawer(d) {
    st.drawer = d; say("");
    if (d.kind === "check") loadCheck(true);
    if (d.kind === "maint" && !st.check) loadCheck(false);
    if (d.kind === "undo") { st.undo = null; call("/api/mods/undo/plan", {}).then((r) => { st.undo = r; draw(); }); }
    draw();
  }
  function closeDrawer() { st.drawer = null; say(""); draw(); } // its refusal goes with it

  function drawer() {
    const d = st.drawer;
    if (!d) return;
    const wrap = el("div", "mdwrap"), shade = el("div", "mdshade"); shade.addEventListener("click", closeDrawer); wrap.appendChild(shade);
    const box = el("div", "mddrawer"); wrap.appendChild(box);
    const dh = el("div", "mddh");
    const title = el("span", "mdtitle");
    dh.appendChild(title); dh.appendChild(el("span", "grow"));
    dh.appendChild(key("✕", "ghost sm", closeDrawer, "md:close"));
    box.appendChild(dh);
    const body = el("div", "mdbody"); body.dataset.scroll = "md:drawer"; box.appendChild(body);
    if (st.msg) body.appendChild(el("div", st.msgCls || "note", st.msg)); // a refusal shows where the Owner is looking
    if (d.kind === "jar") jarDrawer(body, title, d.id);
    else if (d.kind === "check") checkDrawer(body, title);
    else if (d.kind === "maint") maintDrawer(body, title);
    else undoDrawer(body, title);
    host.appendChild(wrap);
  }
  function kv(box, rows) {
    const g = el("div", "mdkv");
    rows.forEach(([k, v]) => { g.appendChild(el("span", "mu", k)); g.appendChild(v instanceof Node ? v : el("span", null, v)); });
    box.appendChild(g);
  }
  function krow(list, name, right, cls) {
    const r = el("div", "mdkrow" + (cls ? " " + cls : "")); r.appendChild(el("b", null, name));
    if (right instanceof Node) r.appendChild(right); else r.appendChild(el("span", "r", right));
    list.appendChild(r); return r;
  }

  function jarDrawer(body, title, id) {
    const j = stagedById(id);
    if (!j) { title.textContent = "JAR"; body.appendChild(el("div", "note", "That jar is no longer in the batch.")); return; }
    title.textContent = j.file;
    const ids = el("span"); j.mods.forEach((m) => { ids.appendChild(el("span", "idc", m.id)); ids.appendChild(document.createTextNode(" ")); });
    ids.appendChild(el("span", "mu", "(" + j.mods.length + " [[mods]] block" + (j.mods.length === 1 ? ")" : "s)")));
    kv(body, [["Mod ids", ids], ["Version", j.mods.map((m) => m.version).join(", ")], ["Size", mb(j.size)], ["SHA-1", el("span", "mono mdsmall", j.sha1)],
      ["Uploaded", when(j.at) + " by " + j.by], ["Leaves the batch", when(j.until) + " if not applied"]]);
    const cs = (st.plan && st.plan.clientSide || []).filter((c) => c.staged === id);
    if (cs.length) {
      body.appendChild(el("div", "mdsect", "IN PLAYERS' GAMES"));
      cs.forEach((c) => body.appendChild(el("div", c.sameFile ? "mdok" : "mdgold", c.sameFile ? "TRUST MY SETUP has this very file of " + c.id + ": the modpack already matches."
        : "TRUST MY SETUP has " + c.id + " " + (c.trustedVersion || "?") + ", another file. Update the modpack to this file, then press TRUST MY SETUP in game, or players' games will be flagged on the CLIENTS tab.")));
    } else if (st.plan && st.plan.clientUnknown) { // not known whether players have it (audit)
      body.appendChild(el("div", "mdsect", "IN PLAYERS' GAMES"));
      body.appendChild(el("div", "mdgold", "Not known: " + st.plan.clientUnknown));
    }
    if (st.plan) {
      body.appendChild(el("div", "mdsect", "WHERE IT GOES"));
      const list = el("div", "mdbox");
      st.plan.servers.forEach((s) => {
        const c = s.changes.find((x) => x.staged === id), o = s.offers.find((x) => x.staged === id);
        if (c) krow(list, s.bsp, c.added ? "added" : "replaces " + c.replaces.map((x) => x.file).join(", ") + (s.state === "offline" ? " (off)" : ""));
        else if (o) { const a = el("button", "mdadd", "not installed · + ADD"); a.type = "button"; a.addEventListener("click", () => toggleAdd(s.bsp, id)); krow(list, s.bsp, a); }
      });
      if (!list.children.length) list.appendChild(el("div", "note", "On no server yet."));
      body.appendChild(list);
    }
    const rm = key("REMOVE FROM THE BATCH", "dg", null, "md:rm");
    let armed = 0;
    rm.addEventListener("click", async () => {
      if (Date.now() - armed > SURE_MS) { armed = Date.now(); rm.textContent = "SURE? REMOVE"; unarm(rm, SURE_MS, "REMOVE FROM THE BATCH"); return; }
      rm.disabled = true; const r = await call("/api/mods/unstage", { id }, true); if (!r.ok) say(r.message, "mdrefuse");
      st.drawer = null; await reload(true);
    });
    if (!running()) body.appendChild(rm); // the batch is kept as it is while it runs
  }

  function checkDrawer(body, title) {
    title.textContent = "CHECK";
    const c = st.check;
    if (!c || st.checking) { body.appendChild(el("div", "note", "Asking Pterodactyl…")); if (!c) return; }
    body.appendChild(el("div", c.ok && c.ready ? "mdok" : c.ok ? "mdgold" : "mdrefuse", c.message + (c.at ? " Checked " + hms(c.at) + "." : "")));
    if (!c.ok) return;
    body.appendChild(el("div", "mdsect", "SERVERS · MATCHED BY PTERODACTYL ID"));
    const list = el("div", "mdbox");
    (c.servers || []).forEach((s) => {
      const r = krow(list, s.bsp || "—", el("span", "r mu", s.name + " · " + s.node + " · " + s.state + (s.bsp ? "" : " · no mod list yet")), s.problems.length ? "badr" : "");
      s.problems.forEach((p) => r.after(el("div", "mdrefuse sm", p)));
      s.warnings.forEach((w) => list.appendChild(el("div", "mdgoldt", (s.bsp || s.name) + ": " + w)));
    });
    body.appendChild(list);
    (c.unseen || []).forEach((u) => body.appendChild(el("div", "mdgold", u.message)));
    (c.dropped || []).forEach((d) => body.appendChild(el("div", "mdrefuse", d + "'s mod list was left out: its signature does not hold.")));
    body.appendChild(el("div", "mdsect", "WINGS"));
    const w = el("div", "mdbox");
    (c.nodes || []).forEach((n) => krow(w, n.node, el("span", "r " + (n.reached ? "yes" : "rd"), n.reached ? "answers · " + n.ms + " ms" : "does not answer: " + n.message)));
    body.appendChild(w);
    body.appendChild(el("div", "mdsect", "THE KEY MAY"));
    const m = c.may || {};
    const may = el("div", "note");
    may.appendChild(document.createTextNode("list, download, create, rename and move files " + (m.files ? "✓" : "✗") + " · start, stop " + (m.power ? "✓" : "✗") + " · restart " + (m.restart ? "✓" : "✗")
      + " · console " + (m.console ? "✓" : "✗") + " · "));
    may.appendChild(el("span", m.delete ? "rd" : "yes", m.delete ? "delete files: it can, which the MODS tab does not allow" : "delete files ✗ cannot, as it should be"));
    body.appendChild(may);
  }

  function maintDrawer(body, title) {
    title.textContent = "MAINTENANCE";
    body.appendChild(el("div", "note", "Stops the servers you pick, after the countdown, with their alerts paused. Nothing in their files changes. END MAINTENANCE starts them again."));
    const c = st.check;
    if (!c) { body.appendChild(el("div", "note", "Asking Pterodactyl…")); return; }
    if (!c.ok) { body.appendChild(el("div", "mdrefuse", c.message)); return; }
    const list = el("div", "mdbox");
    (c.servers || []).filter((s) => s.bsp).forEach((s) => {
      const on = st.pick.has(s.bsp), lv = liveOf(s.bsp);
      const r = el("button", "mdkrow pick" + (on ? " on" : "")); r.type = "button"; r.dataset.keep = "md:pick:" + s.bsp;
      r.appendChild(el("span", "mdcbox", on ? "✓" : "")); r.appendChild(el("b", null, s.bsp));
      r.appendChild(el("span", "r mu", s.state === "offline" ? "off" : lv ? lv.count + " on" : s.state));
      r.addEventListener("click", () => { if (on) st.pick.delete(s.bsp); else st.pick.add(s.bsp); st.armed = null; draw(); });
      list.appendChild(r);
    });
    body.appendChild(list);
    body.appendChild(el("div", "note", "Countdown: titles at 60, 30, 5 to 1 s (\"Server going down\")."));
    const row = el("div", "mdcoderow"); row.appendChild(el("span", "note", "Code")); row.appendChild(codeInput("md:mcode")); row.appendChild(el("span", "grow"));
    const go = key("START MAINTENANCE · " + st.pick.size, "big pri", null, "md:mgo"); go.disabled = !st.pick.size; row.appendChild(go);
    twoStep(go, "START MAINTENANCE · " + st.pick.size, () => call("/api/mods/maintenance", { servers: [...st.pick] }, true),
      async () => { const r = await call("/api/mods/maintenance", { servers: [...st.pick], second: true, code: st.code }, true); if (r.ok) { st.drawer = null; st.pick.clear(); } return r; });
    body.appendChild(row);
  }

  function undoDrawer(body, title) {
    const u = undoable();
    title.textContent = u ? "UNDO " + when(u.at).toUpperCase() : "UNDO";
    const p = st.undo;
    if (!p) { body.appendChild(el("div", "note", "Reading what UNDO would do…")); return; }
    body.appendChild(el("div", "note", "Puts back what the batch" + (u ? " of " + when(u.at) : "") + " changed. The jars it put in go to " + (p.oldDir || "/mods-old/<date>") + "/undone/, and the old jars return to /mods."
      + (st.mode === "now" ? " Then the same maintenance runs: countdown, stop, files, start." : " No server is stopped: the old jars load at the next restart.")));
    if (!p.servers) { body.appendChild(el("div", "mdrefuse", p.message)); return; }
    const list = el("div", "mdbox");
    p.servers.forEach((s) => {
      const r = krow(list, s.bsp, el("span", "r " + (s.status === "refused" ? "rd" : "tl"), s.message), s.status === "refused" ? "badr" : "");
      r.title = (s.old || []).map((o) => o.file).join(", ");
    });
    body.appendChild(list);
    const refused = p.servers.filter((s) => s.status === "refused");
    if (refused.length) body.appendChild(el("div", "mdrefuse", refused.map((s) => s.bsp).join(", ") + (refused.length === 1 ? "'s files" : "' files") + " changed since the batch, so UNDO is refused there." + (p.ok ? " The others go ahead." : "")));
    if (!p.ok) return;
    const ch = el("div", "mdchoices col"); choices(ch); body.appendChild(ch);
    const row = el("div", "mdcoderow"); row.appendChild(el("span", "note", "Code")); row.appendChild(codeInput("md:ucode")); row.appendChild(el("span", "grow"));
    const go = key("UNDO", "big dg", null, "md:ugo"); row.appendChild(go);
    twoStep(go, "UNDO", () => call("/api/mods/undo", { plan: p.id, mode: st.mode }, true),
      async () => { const r = await call("/api/mods/undo", { plan: p.id, mode: st.mode, second: true, code: st.code }, true); if (r.ok) st.drawer = null; return r; });
    body.appendChild(row);
  }

  // ---------------------------------------------------------------- the clock: the countdown each second, the batch read again while one runs
  function timers() {
    clearInterval(clock); clearInterval(poll); clock = 0; poll = 0;
    if (!host || !running()) return;
    clock = setInterval(() => { if (host && !st.busy && !st.down && !typingIn(host)) draw(); }, 1000); // never under a press: the tap would be lost
    poll = setInterval(async () => { if (!host) return; const was = running(); await loadBatches(); if (was && !running()) { say(""); await reload(true); } else if (host) draw(); }, 3000);
  }

  const down = (e) => { if (e.button === 0) st.down = true; };
  const up = () => { if (!st.down) return; st.down = false; if (st.dirty) { st.dirty = false; draw(); } };
  function mount(main) {
    host = main; main.classList.add("mdmain");
    main.addEventListener("pointerdown", down); addEventListener("pointerup", up); addEventListener("pointercancel", up); addEventListener("blur", up); main.addEventListener("contextmenu", up);
    draw();
    reload(true);
    if (!st.check) loadCheck(false);
  }
  function unmount(main) {
    if (host && host === main) {
      main.classList.remove("mdmain"); main.removeEventListener("pointerdown", down); removeEventListener("pointerup", up); removeEventListener("pointercancel", up); removeEventListener("blur", up); main.removeEventListener("contextmenu", up);
      host = null; clearInterval(clock); clearInterval(poll); clearTimeout(pending); clock = 0; poll = 0;
      st.code = ""; st.drawer = null; st.armed = null; st.down = false; st.dirty = false; say(""); // a code typed and left is never there next time
    }
  }
  /** The live feed's {@code mods} event: the batch or a run changed. */
  let pending = 0;
  function changed() {
    if (!host) return;
    clearTimeout(pending);
    pending = setTimeout(() => reload(!running()), 400); // reload reads the plan too when a run has just ended // a run's steps come in bursts: read once
  }
  addEventListener("keydown", (ev) => { if (ev.key === "Escape" && host && st.drawer) closeDrawer(); });
  return { mount, unmount, changed };
})();
