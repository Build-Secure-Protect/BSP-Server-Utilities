"use strict";
// The ARENAS tab (SU-190; D895 to D919, set BQ R1, R2, R7, R8). The board: the next starts on a 12-hour line, running
// arenas as cards counting down, quiet ones as rows, and the live feed beside them. An arena's page: its map (BlueMap's own
// page in a frame where the panel shows that world, else a plain grid of 16-block squares) with the arena's outline and
// spots, a window of its settings by page and a LIVE window with who is in it and its feed. Every rank reads; START, STOP,
// CRASHED and the sign-ups are for Admins and Owners (D895), STOP asked twice (D911). Each server's arenas in a few numbers
// come with the live feed every 5 seconds; an open arena asks for its live part every 2 seconds (D901). Text from the
// network is set with textContent only.

const ArenasView = (() => {
  const ARM_MS = 3000, LIVE_MS = 2000, SPAN_H = 12;
  const PAGES = ["MODE", "BATTLE", "EXTRACT", "PODIUM", "CAMERAS", "INSURE", "TERRAIN", "PLAN", "SCHEDULE"];
  const NOT_FOR = { pvp: ["EXTRACT"], extraction: ["BATTLE", "PODIUM", "INSURE"] }; // struck through (R2)
  const KIND = { st: "START", en: "END", de: "DEATH", su: "SIGN-UP", ex: "OUT", an: "ANNOUNCE", ki: "RAID KIT" };
  const st = { view: "board", board: null, err: "", feed: [], feedRead: false, feedOpen: false, sel: null, page: null, pageErr: "", live: null, liveErr: "",
    wtab: "BATTLE", ltab: "PLAYERS", sheet: "LIVE", msg: "", msgOk: true, skew: 0, armed: null, event: null, busy: false, fold: { set: false, live: false }, picking: null, mark: null };
  let host = null, ticks = [], ticker = 0, liveTimer = 0, boardTok = 0, pageTok = 0, mapLayer = null, soon = 0;

  const desk = () => matchMedia("(min-width: 900px)").matches;
  const admin = () => typeof me !== "undefined" && me && (me.rank === "ADMIN" || me.rank === "OWNER");
  const nowS = () => Date.now() + st.skew; // the panel's time, as its last answer gave it

  // ---------------------------------------------------------------- words
  function dimName(d) {
    d = String(d || "");
    if (d === "minecraft:overworld") return "Overworld";
    if (d === "minecraft:the_nether") return "Nether";
    if (d === "minecraft:the_end") return "End";
    const w = d.replace(/^.*:/, "").replace(/_/g, " ");
    return w.charAt(0).toUpperCase() + w.slice(1);
  }
  const mmss = (s) => { s = Math.max(0, Math.round(s)); return Math.floor(s / 60) + ":" + String(s % 60).padStart(2, "0"); };
  function inWords(ms) { // "in 48 m", "in 1 h 18 m", "in 2 d"
    const m = Math.max(0, Math.round(ms / 60000));
    if (m < 1) return "now";
    if (m < 60) return "in " + m + " m";
    if (m < 1440) return "in " + Math.floor(m / 60) + " h" + (m % 60 ? " " + (m % 60) + " m" : "");
    return "in " + Math.floor(m / 1440) + " d";
  }
  const zone = () => (st.board && st.board.zone) || (st.page && st.page.zone) || "";
  function fmt(at, opts) { // in the network's arena time zone (D909); this device's own when the zone is not known
    try { return new Intl.DateTimeFormat("en-GB", Object.assign({ timeZone: zone() || undefined }, opts)).format(new Date(at)); }
    catch (e) { return new Intl.DateTimeFormat("en-GB", opts).format(new Date(at)); }
  }
  const hm = (at) => fmt(at, { hour: "2-digit", minute: "2-digit", hourCycle: "h23" });
  function when(at) { // "21:30" today, else "Fri 18:00"
    const day = (x) => fmt(x, { year: "numeric", month: "2-digit", day: "2-digit" });
    return day(at) === day(nowS()) ? hm(at) : fmt(at, { weekday: "short" }) + " " + hm(at);
  }
  const isRaid = (a) => a.mode === "extraction" || a.mode === "raid";
  function modeTag(a) { return el("span", "armode " + (isRaid(a) ? "ext" : "pvp"), isRaid(a) ? "RAID" : "PvP"); }
  function key(text, cls, fn, keep) {
    const b = el("button", "wdkey" + (cls ? " " + cls : ""), text); b.type = "button";
    if (keep) b.dataset.keep = keep;
    if (fn) b.addEventListener("click", (ev) => { ev.stopPropagation(); fn(ev, b); });
    return b;
  }
  function adminMark(b) { if (!admin()) { b.disabled = true; b.appendChild(el("span", "rk ADMIN", "Admin")); } return b; }
  // a key pressed twice within 3 s (D911): the first press arms it
  function sureKey(text, cls, id, fn, keep) {
    const armed = st.armed && st.armed.id === id && Date.now() - st.armed.at < ARM_MS;
    const b = key(armed ? "SURE? " + text : text, (cls || "") + (armed ? " sure" : ""), () => {
      if (st.armed && st.armed.id === id && Date.now() - st.armed.at < ARM_MS) { st.armed = null; fn(); return; }
      st.armed = { id, at: Date.now() }; draw(); setTimeout(() => { if (st.armed && st.armed.id === id && Date.now() - st.armed.at >= ARM_MS) { st.armed = null; draw(); } }, ARM_MS + 40);
    }, keep);
    return b;
  }
  function face(name, dead) {
    const p = typeof live !== "undefined" && live.players ? live.players.find((x) => x.name === name) : null;
    const f = Players.face(p || { name: String(name) }, 20); f.title = name; if (dead) f.classList.add("ardead");
    return f;
  }

  // ---------------------------------------------------------------- the arenas, from the board's read and every live tick
  const servers = () => (st.board && st.board.servers) || [];
  function all() {
    const out = [];
    servers().forEach((s) => (s.list || []).forEach((a) => out.push({ s, a })));
    return out;
  }
  const keyOf = (a) => a.dimension + "|" + a.id;
  const since = (s, a) => Math.max(0, (nowS() - ((a && a.heardAt) || s.heardAt || nowS())) / 1000); // seconds since that arena's numbers were heard
  function stateOf(x) { // run, starting, regrow, idle; old: a server on older versions (D905)
    const a = x.a, s = x.s;
    if (a.running && a.secondsLeft - since(s, a) > 0) return "run";
    if (a.startsIn >= 0 && a.startsIn - since(s, a) > -3) return "starting";
    if (a.regrowing >= 0) return "regrow";
    return "idle";
  }
  const leftOf = (x) => stateOf(x) === "starting" ? x.a.startsIn - since(x.s, x.a) : x.a.secondsLeft - since(x.s, x.a);
  function lineOf(x) {
    const a = x.a;
    if (stateOf(x) === "starting") return a.signedUp + " signed up" + (a.raidMin ? " · min " + a.raidMin : "");
    if (isRaid(a)) return (a.raiders - a.raidersOut) + " in · " + a.raidersOut + " out" + (a.extracting ? " · " + a.extracting + " extracting" : "");
    return a.fighting + " of " + a.fighters + " fighting";
  }
  function upcoming() { // every start the servers' snapshots carry (their next 24 hours), earliest first
    const out = [];
    servers().forEach((s) => (s.next || []).forEach((u) => { if (u.startMillis > nowS() - 30000) out.push(Object.assign({ server: s.server }, u)); }));
    return out.sort((p, q) => p.startMillis - q.startMillis);
  }

  // ---------------------------------------------------------------- reading
  async function loadBoard() {
    const tok = ++boardTok;
    const r = await call("/api/arenas/board", {});
    if (tok !== boardTok) return;
    if (r.ok) { st.board = r; st.err = ""; st.skew = r.now - Date.now(); merge(typeof live !== "undefined" ? live : null); } else st.err = r.message;
    if (host && st.view === "board") draw();
    else if (host) drawBar();
  }
  // each live tick carries every server's arenas in a few numbers: laid over the board's read, which keeps the names
  function merge(l) {
    if (!st.board || !l || !l.servers) return false;
    let again = false;
    const have = new Map(servers().map((s) => [s.server, s]));
    l.servers.forEach((ls) => {
      if (!ls.arenas) return;
      const s = have.get(ls.server);
      if (!s) { again = true; return; }
      if (s.at !== ls.arenas.at) again = true; // an arena changed there: who is in it is read again
      const kept = (s.list || []).filter((a) => a.fresh && nowS() - a.fresh < 6000 && ls.arenas.heardAt < a.fresh); // an answer newer than that server's numbers
      const list = ls.arenas.list.map((a) => kept.find((k) => k.id === a.id && k.dimension === a.dimension) || a);
      Object.assign(s, { list, next: ls.arenas.next, heardAt: ls.arenas.heardAt, ctl: ls.arenas.ctl, api: ls.arenas.api, rkV: ls.arenas.rkV, at: ls.arenas.at });
    });
    const gone = servers().filter((s) => !l.servers.some((x) => x.server === s.server && x.arenas));
    if (gone.length) st.board.servers = servers().filter((s) => !gone.includes(s));
    return again;
  }
  function boardSoon() { clearTimeout(soon); soon = setTimeout(() => { if (host) loadBoard(); }, 700); } // several changes at once: one read
  async function loadFeed() {
    const r = await call("/api/arenas/feed", {});
    if (!r.ok) return;
    const seen = new Set(r.lines.map((x) => x.uid));
    st.feed = r.lines.concat(st.feed.filter((x) => !seen.has(x.uid))).sort((p, q) => q.at - p.at).slice(0, 500); st.feedRead = true;
    if (host) drawFeeds();
  }
  async function loadPage() {
    const sel = st.sel, tok = ++pageTok; if (!sel) return;
    const r = await call("/api/arenas/arena", sel);
    if (tok !== pageTok || !host || st.view !== "arena") return;
    if (r.ok) { st.page = r; st.pageErr = ""; st.skew = r.now - Date.now(); if (!st.live) st.live = { live: r.arena.live, version: r.arena.version, regrowing: r.arena.terrain ? r.arena.terrain.regrowing : -1, readAt: r.now }; }
    else { st.pageErr = r.message; }
    draw();
  }
  async function pollLive() {
    clearTimeout(liveTimer);
    if (!host || st.view !== "arena" || !st.sel) return;
    const sel = st.sel;
    if (!document.hidden && st.page) {
      const r = await call("/api/arenas/live", sel);
      if (!host || st.view !== "arena" || st.sel !== sel) return;
      if (r.ok) {
        st.skew = r.now - Date.now(); st.liveErr = "";
        const moved = st.page && st.page.arena.version !== r.version; // a setting changed, in game or on another page
        st.live = r;
        if (moved) { if (typeof ArenaEdit !== "undefined") ArenaEdit.changed(); loadPage(); } else drawLive();
      } else if (st.liveErr !== r.message) { st.liveErr = r.message; drawLive(); }
    }
    liveTimer = setTimeout(pollLive, LIVE_MS);
  }

  // ---------------------------------------------------------------- START, STOP, CRASHED, the sign-ups
  async function act(path, body) {
    if (st.busy) return;
    st.busy = true; draw();
    const r = await call(path, body, true);
    st.busy = false; st.msg = r.message || (r.ok ? "Done." : "It was refused."); st.msgOk = !!r.ok;
    if (r.live && st.view === "arena" && st.sel && st.sel.id === body.id && st.sel.server === body.server && st.sel.dim === body.dim) st.live = Object.assign({ now: nowS(), readAt: nowS() }, r.live);
    if (r.live && r.live.live) { // the answer says how the arena stands now: on the board at once, not at the next live tick
      const x = all().find((y) => y.s.server === body.server && y.a.dimension === body.dim && y.a.id === body.id), lv = r.live.live;
      if (x) Object.assign(x.a, { running: !!lv.running, secondsLeft: lv.secondsLeft, startsIn: lv.startsIn, regrowing: r.live.regrowing, signedUp: (lv.signedUp || []).length, heardAt: nowS(), fresh: nowS() });
    }
    draw(); boardSoon();
  }
  const at = (x) => ({ server: x.s.server, dim: x.a.dimension, id: x.a.id });
  function runKeys(x, small) { // START for a quiet arena; STOP (CANCEL for one about to start) asked twice
    const s = stateOf(x), box = el("span", "arkeys");
    if (!x.s.ctl) return box;
    if (s === "run" || s === "starting") box.appendChild(adminMark(sureKey(s === "starting" ? "CANCEL" : "STOP", "dg" + (small ? " sm" : ""), "stop:" + x.s.server + keyOf(x.a), () => act("/api/arenas/stop", at(x)), "ar:stop:" + x.s.server + keyOf(x.a))));
    else if (s === "idle") box.appendChild(adminMark(key("START", "pri" + (small ? " sm" : ""), () => act("/api/arenas/start", at(x)), "ar:start:" + x.s.server + keyOf(x.a))));
    return box;
  }

  // ---------------------------------------------------------------- the board (R1; a phone, R7)
  function mount(main) {
    host = main; main.classList.add("armain");
    if (!ticker) ticker = setInterval(() => { if (host) ticks.forEach((f) => f()); }, 1000);
    draw();
    loadBoard(); if (!st.feedRead) loadFeed();
    if (st.view === "arena") { loadPage(); pollLive(); }
  }
  function unmount(main) {
    if (host && host === main) { main.classList.remove("armain", "arpagemain"); host = null; clearTimeout(liveTimer); clearInterval(ticker); ticker = 0; dropMap(); ticks = [];
      if (typeof ArenaMake !== "undefined") ArenaMake.close(); if (typeof ArenaSchedule !== "undefined") ArenaSchedule.close(); }
  }
  function home() { endPick(null); st.mark = null; st.view = "board"; st.sel = null; st.page = null; st.live = null; st.event = null; }
  function open(server, dim, id, page) { // from the board, the WORLDS tab and the map's region card (D922); page: which settings page to show
    if (page) { st.wtab = page; st.sheet = page; st.fold.set = false; }
    endPick(null); st.mark = null; if (typeof ArenaEdit !== "undefined") ArenaEdit.reset();
    st.view = "arena"; st.sel = { server, dim, id }; st.page = null; st.pageErr = ""; st.live = null; st.liveErr = ""; st.msg = ""; st.event = null; st.sheet = "LIVE";
    if (typeof tab !== "undefined" && tab !== "Arenas") { tab = "Arenas"; render(); return; }
    if (host) { dropMap(); draw(); loadPage(); pollLive(); }
  }
  function draw() {
    if (!host) return;
    const h = hold();
    ticks = [];
    host.classList.toggle("arpagemain", st.view === "arena");
    if (st.view === "arena") drawPage();
    else if (st.view === "kits" && typeof RaidKitsView !== "undefined") { dropMap(); RaidKitsView.draw(host); } // RAID KITS, a page of this tab (D897)
    else { dropMap(); host.textContent = ""; drawBoard(); }
    give(h);
  }
  function msgLine(box) { if (st.msg) { const m = el("div", st.msgOk ? "okm armsg" : "err armsg", st.msg); m.addEventListener("click", () => { st.msg = ""; draw(); }); box.appendChild(m); } }

  function drawBoard() {
    const xs = all(), run = xs.filter((x) => ["run", "starting"].includes(stateOf(x))), quiet = xs.filter((x) => !run.includes(x));
    const head = el("div", "wdhead arhead"); head.appendChild(el("span", "wdtitle", "ARENAS"));
    const nRun = run.filter((x) => stateOf(x) === "run").length, nStart = run.length - nRun;
    head.appendChild(el("span", "mu arcount", st.board ? [nRun + " running", nStart ? nStart + " starting" : "", quiet.length + " quiet"].filter(Boolean).join(" · ") : "Reading…"));
    head.appendChild(el("span", "grow"));
    if (zone()) head.appendChild(el("span", "arzone", "TIMES IN " + zone().toUpperCase()));
    head.appendChild(key(st.feedOpen ? "‹ BOARD" : "FEED", "arfeedkey" + (st.feedOpen ? " on" : ""), () => { st.feedOpen = !st.feedOpen; draw(); }, "ar:feed"));
    if (typeof ArenaSchedule !== "undefined") head.appendChild(key("SCHEDULE", "", () => ArenaSchedule.open(null), "ar:schedule"));
    if (typeof RaidKitsView !== "undefined") head.appendChild(key("RAID KITS", "", () => RaidKitsView.open(), "ar:raidkits"));
    if (typeof ArenaMake !== "undefined") head.appendChild(adminMark(key("+ ARENA", "vio", () => ArenaMake.open(), "ar:make")));
    host.appendChild(head);
    msgLine(host);
    if (st.err) host.appendChild(el("div", "err", st.err));
    servers().filter((s) => s.error).forEach((s) => host.appendChild(el("div", "gold", s.server + ": " + s.error)));
    if (st.board && !xs.length && !st.err) { host.appendChild(el("div", "note", "No game server that reads its arenas is sending to the panel right now, or none has an arena. Arenas need BSP Region Guard 0.10.0 or newer on the server.")); return; }
    const body = el("div", "arbody" + (st.feedOpen ? " feedopen" : "")); host.appendChild(body);
    const left = el("div", "arleft"); left.dataset.scroll = "arleft"; body.appendChild(left);
    drawTimeline(left); drawStrip(left);
    if (run.length) {
      left.appendChild(sect("RUNNING", run.length));
      const cards = el("div", "arcards"); run.forEach((x) => cards.appendChild(card(x))); left.appendChild(cards);
    }
    left.appendChild(sect("QUIET", quiet.length));
    const box = el("div", "arquiet"); quiet.forEach((x) => box.appendChild(quietRow(x)));
    if (!quiet.length) box.appendChild(el("div", "note arpad", "Every arena is running."));
    left.appendChild(box);
    const fb = el("div", "arfeedbox"); fb.id = "arfeed"; body.appendChild(fb); drawFeeds();
  }
  function sect(name, n) { const s = el("div", "arsect"); s.appendChild(el("span", null, name)); s.appendChild(el("span", "mono mu", String(n))); return s; }

  // the next 12 hours as a line (C1); an event's card on a press or the pointer over it (R1)
  function drawTimeline(left) {
    const ups = upcoming(), tl = el("div", "artime"); left.appendChild(tl);
    const start = nowS(), span = SPAN_H * 3600000;
    const first = new Date(start); first.setMinutes(0, 0, 0);
    for (let t = first.getTime(); t < start + span; t += 2 * 3600000) {
      if (t < start - 3600000) continue;
      const tk = el("div", "tk", hm(t)); tk.style.left = Math.max(0, (t - start) / span * 100) + "%"; if (t >= start) tl.appendChild(tk);
    }
    tl.appendChild(el("div", "now"));
    const inSpan = ups.filter((u) => u.startMillis - start < span), later = ups.filter((u) => u.startMillis - start >= span);
    const W = tl.clientWidth || 700, lanes = [0, 0, 0, 0]; // each start in the first row free at its place, so no two lie over each other
    inSpan.forEach((u) => {
      const ev = el("button", "ev" + (st.event && st.event.arenaId === u.arenaId && st.event.startMillis === u.startMillis ? " on" : "")); ev.type = "button";
      const x = Math.max(0, (u.startMillis - start) / span * W), w = (6 + String(u.arenaName).length) * 6.4 + 26;
      let lane = lanes.findIndex((end) => end <= x), px = x;
      if (lane < 0) { lane = lanes.indexOf(Math.min(...lanes)); px = lanes[lane] + 4; } // no row free there: after the one that ends first (its time is in its words)
      lanes[lane] = px + w;
      ev.style.left = Math.max(0, Math.min(px, W - w)) + "px"; ev.style.top = (17 + lane * 16) + "px";
      const dot = el("i"); dot.style.background = u.mode === "raid" ? "#7fb2ff" : "#ff6b5c"; ev.appendChild(dot); ev.appendChild(el("span", null, hm(u.startMillis) + " " + u.arenaName));
      ev.dataset.keep = "ar:ev:" + u.server + u.arenaId + u.startMillis;
      ev.addEventListener("click", () => { st.event = st.event && st.event.arenaId === u.arenaId && st.event.startMillis === u.startMillis ? null : u; draw(); });
      tl.appendChild(ev);
    });
    // arenas whose next start is past the snapshots' 24 hours
    const far = all().filter((x) => x.a.nextStart > start + 86400000).map((x) => ({ server: x.s.server, dimension: x.a.dimension, arenaId: x.a.id, arenaName: x.a.name, mode: isRaid(x.a) ? "raid" : "battle", startMillis: x.a.nextStart }));
    const rest = later.concat(far).sort((p, q) => p.startMillis - q.startMillis).slice(0, 3);
    if (rest.length) tl.appendChild(el("div", "later", "later: " + rest.map((u) => when(u.startMillis) + " " + u.arenaName).join(" · ")));
    if (!inSpan.length && !rest.length) tl.appendChild(el("div", "later", "No start is set in the next 12 hours."));
    if (st.event) left.appendChild(eventCard(st.event));
  }
  function eventCard(u) {
    const c = el("div", "arevcard"), top = el("div", "arrow");
    top.appendChild(el("b", null, u.arenaName)); top.appendChild(modeTag({ mode: u.mode })); top.appendChild(el("span", "grow"));
    const cd = el("span", "mono argold"); top.appendChild(cd); ticks.push(() => { cd.textContent = inWords(u.startMillis - nowS()); }); cd.textContent = inWords(u.startMillis - nowS());
    c.appendChild(top);
    const srv = servers().find((s) => s.server === u.server), info = srv && srv.info ? srv.info[u.dimension + "|" + u.arenaId] : null;
    c.appendChild(el("div", "mu", u.server + " · " + dimName(u.dimension) + " · " + when(u.startMillis) + (info && info.seconds ? " · " + mmss(info.seconds) : "")));
    if (info) {
      const w = (info.warnings || []).slice().sort((p, q) => q - p);
      const told = info.reach === "off" ? "Not announced" : "Announced to the " + info.reach + (w.length ? " at " + w.join(", ").replace(/, ([^,]*)$/, " and $1") + " min" : "") + (info.atStart ? (w.length ? " and" : "") + " at the start" : "");
      c.appendChild(el("div", "mu", told + "; at least " + info.minPlayers + (info.minPlayers === 1 ? " player" : " players")));
    }
    const keys = el("div", "arrow");
    keys.appendChild(key("OPEN ›", "pri sm", () => open(u.server, u.dimension, u.arenaId), "ar:evopen"));
    if (typeof ArenaSchedule !== "undefined") keys.appendChild(key("SCHEDULE", "sm", () => ArenaSchedule.open({ server: u.server, dim: u.dimension, id: u.arenaId })));
    keys.appendChild(key("×", "sm ghost", () => { st.event = null; draw(); }));
    c.appendChild(keys);
    return c;
  }
  // a phone: the next eight as a row to scroll (D910, R7)
  function drawStrip(left) {
    const ups = upcoming().slice(0, 8); if (!ups.length) return;
    const head = el("div", "arsect arstriphead"); head.appendChild(el("span", null, "NEXT UP")); head.appendChild(el("span", "arzone", zone())); left.appendChild(head);
    const row = el("div", "arstrip"); row.dataset.scroll = "arstrip";
    ups.forEach((u) => {
      const c = el("button", "aruc"); c.type = "button";
      const tm = el("div", "tm", when(u.startMillis)), cd = el("span", "cd"); tm.appendChild(cd); c.appendChild(tm);
      const set = () => { const ms = u.startMillis - nowS(); cd.textContent = inWords(ms); c.classList.toggle("soon", ms < 600000); }; set(); ticks.push(set);
      c.appendChild(el("div", "an", u.arenaName)); c.appendChild(el("div", "sv", u.server));
      c.addEventListener("click", () => open(u.server, u.dimension, u.arenaId));
      row.appendChild(c);
    });
    left.appendChild(row);
  }
  function card(x) {
    const a = x.a, s = stateOf(x), c = el("div", "arcard" + (s === "starting" ? " starting" : ""));
    const top = el("div", "arrow"); top.appendChild(el("span", "nm", a.name)); top.appendChild(el("span", "grow")); top.appendChild(modeTag(a)); c.appendChild(top);
    c.appendChild(el("div", "mu arsmall", x.s.server + " · " + dimName(a.dimension)));
    const big = el("div", "arrow arbigrow"), t = el("span", "arbig"), word = el("span", "arlive" + (s === "starting" ? " warn" : ""), s === "starting" ? "starting" : isRaid(a) ? "raid" : "battle");
    const set = () => { t.textContent = mmss(leftOf(x)); }; set(); ticks.push(set);
    big.appendChild(t); big.appendChild(word); c.appendChild(big);
    const ppl = x.s.people && x.s.people[keyOf(a)];
    if (ppl && ppl.length) { const heads = el("div", "arheads"); ppl.slice(0, 24).forEach(([n, stt]) => heads.appendChild(face(n, ["died", "out", "missing", "crashed", "stopped"].includes(stt) && !(isRaid(a) && stt === "out")))); c.appendChild(heads); }
    c.appendChild(el("div", "mu arsmall", lineOf(x)));
    const keys = el("div", "arrow"); keys.appendChild(key("OPEN ›", "sm", () => open(x.s.server, a.dimension, a.id), "ar:open:" + x.s.server + keyOf(a)));
    keys.appendChild(runKeys(x, true)); c.appendChild(keys);
    c.addEventListener("click", () => open(x.s.server, a.dimension, a.id));
    return c;
  }
  function quietRow(x) {
    const a = x.a, s = stateOf(x), r = el("div", "arqrow" + (!x.s.ctl ? " old" : ""));
    const nm = el("div", "who"); nm.appendChild(el("b", null, a.name)); nm.appendChild(el("span", "mu", x.s.server + " · " + dimName(a.dimension))); r.appendChild(nm);
    r.appendChild(modeTag(a));
    const stt = el("div", "state");
    if (!x.s.ctl) stt.appendChild(el("span", "mu", "read only: needs Region Guard 0.11.0 and BSP-Core 1.31.0"));
    else if (s === "regrow") stt.appendChild(el("span", "argold mono", "regrowing " + a.regrowing + "%"));
    else stt.appendChild(el("span", "mu", "idle"));
    if (a.nextStart > 0) { const n = el("span", "mono mu"); const set = () => { n.textContent = " · next " + when(a.nextStart) + " (" + inWords(a.nextStart - nowS()) + ")"; }; set(); ticks.push(set); stt.appendChild(n); }
    else if (isRaid(a) && a.autoStartIn >= 0) stt.appendChild(el("span", "mono mu", " · auto start"));
    r.appendChild(stt);
    r.appendChild(runKeys(x, true));
    r.appendChild(key("OPEN ›", "sm link", () => open(x.s.server, a.dimension, a.id), "ar:open:" + x.s.server + keyOf(a)));
    r.addEventListener("click", () => open(x.s.server, a.dimension, a.id));
    return r;
  }

  // ---------------------------------------------------------------- the live feed (D902)
  function feedRows(list, full) {
    const box = el("div", "arfeedrows"); box.dataset.scroll = full ? "arfeed" : "arfeedone";
    list.slice(0, full ? 500 : 200).forEach((l) => {
      const r = el("div", "arfe"); r.appendChild(el("span", "t", hm(l.at)));
      const tx = el("span"); tx.appendChild(el("span", "k " + l.kind, KIND[l.kind] || l.kind)); tx.appendChild(document.createTextNode(l.text)); r.appendChild(tx);
      if (full) r.appendChild(el("span", "w", l.arenaName ? l.arenaName + " · " + l.server : "Raid kits · network"));
      if (full && l.arena) { r.classList.add("tap"); r.addEventListener("click", () => open(l.server, l.dim, l.arena)); }
      box.appendChild(r);
    });
    if (!list.length) box.appendChild(el("div", "note arpad", st.feedRead ? "Nothing has happened since the panel started." : "Reading…"));
    return box;
  }
  function drawFeeds() {
    const fb = $("arfeed");
    if (fb) { const h = hold(); fb.textContent = ""; const bh = el("div", "arboxhead"); bh.appendChild(el("span", "arsect grow", "LIVE FEED")); bh.appendChild(el("span", "mono mu arsmall", "last 500")); fb.appendChild(bh); fb.appendChild(feedRows(st.feed, true)); give(h); }
    if (st.view === "arena" && (st.ltab === "FEED" || st.sheet === "LIVE")) drawLive();
  }
  function event(line) { // a new line from the live feed
    if (!line || !line.uid || st.feed.some((x) => x.uid === line.uid)) return;
    st.feed.unshift(line); if (st.feed.length > 500) st.feed.length = 500;
    if (!host) return;
    if (st.view === "board") { drawFeeds(); if (line.kind !== "an" && line.kind !== "ki") boardSoon(); } else drawFeeds();
  }
  function onLive(l) { // every live tick: the board's numbers, and who is in an arena read again when it changed
    const again = merge(l);
    if (!host) return;
    if (again) boardSoon();
    if (st.view === "board" && !st.busy && !(st.armed && Date.now() - st.armed.at < ARM_MS)) draw(); else if (st.view === "arena") drawBar();
    if (typeof RaidKitsView !== "undefined") RaidKitsView.onLive(l);
  }
  function resync() { if (host) { loadBoard(); loadFeed(); } else st.feedRead = false; }

  // ---------------------------------------------------------------- an arena's page (R2; a phone, R8)
  const selX = () => st.sel ? all().find((x) => x.s.server.toLowerCase() === st.sel.server.toLowerCase() && x.a.dimension === st.sel.dim && x.a.id === st.sel.id) : null;
  const liveNow = () => (st.live && st.live.live) || (st.page && st.page.arena.live) || null;
  const liveAge = () => st.live ? Math.max(0, (nowS() - (st.live.readAt || st.live.now || nowS())) / 1000) : 0;
  let pageRoot = null, barBox = null, setBox = null, liveBox = null, sheetBox = null;
  function drawPage() {
    const built = pageRoot && pageRoot.isConnected && pageRoot.dataset.sel === JSON.stringify(st.sel) && pageRoot.dataset.desk === String(desk());
    if (!built) {
      dropMap(); host.textContent = "";
      pageRoot = el("div", "arpage"); pageRoot.dataset.sel = JSON.stringify(st.sel); pageRoot.dataset.desk = String(desk());
      const stage = el("div", "arstage"); stage.id = "arstage"; pageRoot.appendChild(stage);
      barBox = el("div", "mbar arbar"); pageRoot.appendChild(barBox);
      setBox = el("div", "arwin solid arset"); liveBox = el("div", "arwin arlivewin"); sheetBox = el("div", "arsheet");
      pageRoot.appendChild(setBox); pageRoot.appendChild(liveBox); pageRoot.appendChild(sheetBox);
      host.appendChild(pageRoot);
    }
    drawBar();
    if (st.pageErr && !st.page) { setBox.textContent = ""; liveBox.textContent = ""; sheetBox.textContent = ""; const e = el("div", "err arpageerr", st.pageErr); pageRoot.querySelectorAll(".arpageerr").forEach((x) => x.remove()); pageRoot.appendChild(e); return; }
    pageRoot.querySelectorAll(".arpageerr").forEach((x) => x.remove());
    if (!st.page) { setBox.textContent = ""; setBox.appendChild(el("div", "note arpad", "Reading the arena…")); liveBox.textContent = ""; sheetBox.textContent = ""; return; }
    drawSettings(true); drawLive(); drawMap(); drawPick();
    if (mapLayer && mapLayer.update && st.page) mapLayer.update(st.page.arena); // the place being picked, a spot just saved
  }
  function drawBar() {
    if (!barBox || st.view !== "arena" || !st.sel) return;
    const h = hold(); barBox.textContent = "";
    barBox.appendChild(key("‹ BOARD", "", () => { home(); draw(); loadBoard(); }, "ar:back"));
    const pick = el("select", "mc"); pick.dataset.keep = "ar:pick"; pick.title = "Another arena";
    const by = new Map(); all().forEach((x) => { if (!by.has(x.s.server)) by.set(x.s.server, []); by.get(x.s.server).push(x); });
    by.forEach((xs, server) => { const g = document.createElement("optgroup"); g.label = server; xs.forEach((x) => { const o = el("option", null, x.a.name + " · " + dimName(x.a.dimension)); o.value = JSON.stringify(at(x)); o.selected = !!st.sel && x.s.server === st.sel.server && x.a.id === st.sel.id && x.a.dimension === st.sel.dim; g.appendChild(o); }); pick.appendChild(g); });
    if (!pick.options.length) { const o = el("option", null, st.sel.id); pick.appendChild(o); }
    pick.addEventListener("change", () => { try { const v = JSON.parse(pick.value); open(v.server, v.dim, v.id); } catch (e) { /* not an arena */ } });
    barBox.appendChild(pick);
    const x = selX(), a = st.page ? st.page.arena : x ? x.a : null;
    if (a) { const m = el("span", "mc"); m.appendChild(modeTag(a)); m.appendChild(el("span", "mu", st.sel.server + " · " + dimName(st.sel.dim))); barBox.appendChild(m); }
    const lv = liveNow();
    if (lv) {
      const chip = el("span", "mc"), t = el("span", "arlive");
      const set = () => {
        const run = lv.running && lv.secondsLeft - liveAge() > 0, starting = lv.startsIn >= 0;
        t.className = "arlive" + (starting ? " warn" : run ? "" : " off");
        t.textContent = starting ? "starts " + mmss(lv.startsIn - liveAge()) : run ? (a && isRaid(a) ? "raid " : "battle ") + mmss(lv.secondsLeft - liveAge()) : st.live && st.live.regrowing >= 0 ? "regrowing " + st.live.regrowing + "%" : "idle";
      };
      set(); ticks = ticks.filter((f) => !f.bar); set.bar = true; ticks.push(set);
      chip.appendChild(t); barBox.appendChild(chip);
      if (x && x.s.ctl || st.page && st.page.ctl) {
        const fake = { s: { server: st.sel.server, ctl: true, heardAt: nowS() - liveAge() * 1000 }, a: Object.assign({ dimension: st.sel.dim, id: st.sel.id, mode: a ? a.mode : "pvp", regrowing: st.live ? st.live.regrowing : -1 }, { running: lv.running, secondsLeft: lv.secondsLeft, startsIn: lv.startsIn }) };
        barBox.appendChild(runKeys(fake, false));
      }
    }
    if (st.page && !st.page.ctl) barBox.appendChild(el("span", "mc mu", "read only: needs Region Guard 0.11.0 and BSP-Core 1.31.0"));
    if (st.msg) { const m = el("span", "mc " + (st.msgOk ? "arok" : "arbad"), st.msg); m.addEventListener("click", () => { st.msg = ""; drawBar(); }); barBox.appendChild(m); }
    give(h);
  }

  // one page of the arena's settings, as it is: read here (their keys come with the settings pages)
  const loc = (l) => l ? Math.floor(l.x) + ", " + Math.floor(l.y) + ", " + Math.floor(l.z) : "not set";
  const yes = (b) => b ? "on" : "off";
  const secs = (s) => s >= 3600 && s % 3600 === 0 ? s / 3600 + " h" : s >= 60 && s % 60 === 0 ? s / 60 + " min" : s + " s";
  function rows(a, page) {
    const b = a.battle || {}, p = a.podium || {}, sk = a.sky || {}, t = a.terrain || {}, r = a.raid, sc = a.schedule, out = [];
    const kv = (k, v) => out.push([k, v]);
    if (page === "MODE") {
      kv("Mode", isRaid(a) ? "Extraction raids" : "PvP battles"); kv("Shape", a.shape === "box" ? "Box" : a.shape + ", radius " + a.radius);
      if (a.box) { kv("From", a.box.minX + ", " + a.box.minY + ", " + a.box.minZ); kv("To", a.box.maxX + ", " + a.box.maxY + ", " + a.box.maxZ); }
      kv("World", dimName(a.dimension)); kv("Id", a.id);
    } else if (page === "BATTLE") {
      kv("Battle length", mmss(b.seconds)); kv("Login time", secs(b.loginSeconds)); kv("Shape", a.shape === "box" ? "Box" : a.shape + ", radius " + a.radius);
      if (a.box) { kv("Bottom", a.box.minY); kv("Top", a.box.maxY); }
      kv("PvP between battles", yes(b.pvp)); kv("Combat log kills", yes(b.combatLog)); kv("Exit spot", loc(b.exit));
    } else if (page === "EXTRACT") {
      if (!r) return out;
      kv("Raiders", r.min + " to " + r.max); kv("Auto start", r.autoStart ? "every " + secs(r.everySeconds) : "off"); kv("Regrow after a raid", yes(r.regrow));
      kv("Spread", r.spread + " blocks"); kv("Exits open", "after " + secs(r.openAfter) + (r.openAtRandom ? ", one by one at random" : ", all at once"));
      (r.points || []).forEach((pt, i) => kv((i + 1) + ". " + (pt.kind === "chest" ? "Extraction Chest" : pt.kind === "gateway" ? "Gateway" : "Secret door" + (pt.place ? " (" + pt.place + ")" : "")), pt.x + ", " + pt.z + (pt.fits ? "" : " · " + (pt.why || "did not fit"))));
    } else if (page === "PODIUM") {
      kv("1st", loc(p.first)); kv("2nd", loc(p.second)); kv("3rd", loc(p.third)); kv("Winners' line", p.announce === "off" ? "off" : "to the " + p.announce);
      kv("Sky timer", sk.on ? sk.style + ", " + sk.height + " above" + (sk.east || sk.south ? ", " + sk.east + " east " + sk.south + " south" : "") + ", size " + sk.size : "off");
    } else if (page === "CAMERAS") {
      (a.cameras || []).forEach((c, i) => kv((i + 1) + ". " + c.name, loc(c.spot) + " · looks " + c.facing));
      if (!(a.cameras || []).length) kv("Cameras", "none"); kv("Arena Viewers linked", a.viewers); kv("Viewing signs linked", a.signs);
    } else if (page === "INSURE") {
      (a.insurance || []).forEach((i, n) => kv((n + 1) + ". " + i.name, i.percent + "% a stack · " + Number(i.price).toLocaleString("en-GB") + (i.coins ? " in coins" : " pieces")));
      if (!(a.insurance || []).length) kv("Tiers", "none"); kv("Insurance Stands linked", a.stands); kv("Covered now", (a.covered || []).length);
    } else if (page === "TERRAIN") {
      kv("Profiles", (t.profiles || []).join(", ") || "none"); kv("Picked", t.random ? "at random" : "in turn" + (t.next ? ", next " + t.next : "")); kv("Last grown", t.last ? t.last + (t.lastGrownAt ? " · " + when(t.lastGrownAt) : "") : "never");
      kv("Regrowing", t.regrowing >= 0 ? t.regrowing + "%" : "no");
    } else if (page === "PLAN") {
      (a.pins || []).forEach((pn, i) => kv((i + 1) + ". " + String(pn.structure).replace(/^minecraft:/, ""), pn.x + ", " + pn.z + " · " + pn.tier + (pn.guards && pn.guards.length ? " · " + pn.guards.map((g) => g.count + " " + String(g.id).replace(/^.*:/, "")).join(", ") : "")));
      if (!(a.pins || []).length) kv("Pins", "none");
    } else if (page === "SCHEDULE") {
      if (!sc) { kv("Schedule", "needs Region Guard 0.11.0"); return out; }
      (sc.times || []).forEach((tm, i) => kv((i + 1) + ". " + tm.time, (tm.days && tm.days.length ? tm.days.join(" ") : "every day") + (tm.lengthSeconds ? " · " + mmss(tm.lengthSeconds) : "")));
      if (!(sc.times || []).length) kv("Start times", "none");
      kv("Warnings", ((sc.warnings || []).slice().sort((x, y) => y - x).map((m) => m + " min").concat(sc.atStart ? ["at the start"] : [])).join(", ") || "none");
      kv("Announced to", sc.reach === "off" ? "nobody" : "the " + sc.reach); kv("At least", sc.minPlayers + (sc.minPlayers === 1 ? " player" : " players"));
      kv("Next start", sc.nextStart > 0 ? when(sc.nextStart) + " (" + inWords(sc.nextStart - nowS()) + ")" : "none"); kv("Times in", sc.zone);
    }
    return out;
  }
  function settingsBody(page) {
    const a = st.page.arena, box = el("div", "arwb"), off = (NOT_FOR[isRaid(a) ? "extraction" : "pvp"] || []).includes(page);
    if (off) box.appendChild(el("div", "note", page === "EXTRACT" ? "A PvP arena has no extraction settings: MODE turns it into an extraction arena." : "This page is for PvP arenas: an extraction arena does not use it."));
    const keys = typeof ArenaEdit !== "undefined" && !off;
    if (!keys || page === "MODE" || (page === "SCHEDULE" && !a.schedule)) { const kvb = el("div", "arkv"); rows(a, page).forEach(([k, v]) => { kvb.appendChild(el("span", "k", k)); kvb.appendChild(el("span", "v", String(v))); }); box.appendChild(kvb); }
    if (keys) box.appendChild(ArenaEdit.page(page, st.page, st.sel));
    else box.appendChild(el("div", "note", "These are set in game, on the arena's own screens."));
    return box;
  }
  function tabsRow(list, cur, pick, greyed) {
    const row = el("div", "artabs");
    list.forEach((t) => { const b = el("button", (t === cur ? "on" : "") + (greyed && greyed.includes(t) ? " grey" : ""), t); b.type = "button"; b.dataset.keep = "ar:tab:" + t; b.addEventListener("click", () => pick(t)); row.appendChild(b); });
    return row;
  }
  function winHead(box, title, count, foldKey) {
    const ft = el("div", "arft"); ft.appendChild(el("i", "gp")); ft.appendChild(el("span", "tt", title)); if (count !== "") ft.appendChild(el("span", "ct", count));
    const mn = el("button", "mmin", st.fold[foldKey] ? "+" : "–"); mn.type = "button"; mn.title = st.fold[foldKey] ? "Open" : "Fold"; mn.dataset.keep = "ar:fold:" + foldKey;
    mn.addEventListener("click", () => { st.fold[foldKey] = !st.fold[foldKey]; drawSettings(); drawLive(); }); ft.appendChild(mn);
    drag(ft, box);
    return ft;
  }
  // a window moved by its strip, kept inside the page
  function drag(grip, box) {
    grip.addEventListener("pointerdown", (e) => {
      if (e.button !== 0 || e.target.closest("button")) return;
      e.preventDefault(); const r = box.getBoundingClientRect(), pr = pageRoot.getBoundingClientRect(), dx = e.clientX - r.left, dy = e.clientY - r.top;
      grip.setPointerCapture(e.pointerId);
      const move = (m) => { box.style.left = Math.max(0, Math.min(pr.width - r.width, m.clientX - pr.left - dx)) + "px"; box.style.top = Math.max(0, Math.min(pr.height - 40, m.clientY - pr.top - dy)) + "px"; box.style.right = "auto"; };
      const up = () => { grip.removeEventListener("pointermove", move); grip.removeEventListener("pointerup", up); grip.removeEventListener("pointercancel", up); };
      grip.addEventListener("pointermove", move); grip.addEventListener("pointerup", up); grip.addEventListener("pointercancel", up);
    });
  }
  function drawSettings(force) {
    if (!setBox || !st.page) return;
    const a = st.page.arena, grey = NOT_FOR[isRaid(a) ? "extraction" : "pvp"] || [];
    if (!force && typingIn(setBox)) return;
    const h = hold(); setBox.textContent = ""; setBox.classList.toggle("folded", st.fold.set);
    setBox.classList.toggle("wide", st.wtab === "SCHEDULE" && !st.fold.set && typeof ArenaEdit !== "undefined"); // SCHEDULE widens the window (R5)
    setBox.appendChild(winHead(setBox, String(a.name || a.id || "").toUpperCase(), "v" + a.version, "set"));
    if (!st.fold.set) { setBox.appendChild(tabsRow(PAGES, st.wtab, (t) => { st.wtab = t; drawSettings(); }, grey)); setBox.appendChild(settingsBody(st.wtab)); }
    give(h);
    drawSheet();
  }

  // LIVE: who is in it, and its own feed
  function stt(word) { return el("span", "arstt st-" + word, word); }
  function playersBody() {
    const a = st.page.arena, lv = liveNow() || {}, box = el("div", "arrows"), ctl = st.page.ctl; box.dataset.scroll = "arplayers";
    const grp = (name, n) => { const g = el("div", "argrp"); g.appendChild(el("span", null, name)); g.appendChild(el("span", "mono", String(n))); box.appendChild(g); };
    const row = (name, right) => { const r = el("div", "arpr"); r.appendChild(face(name)); r.appendChild(el("span", "nm", name)); const d = el("span", "d"); right.forEach((x) => d.appendChild(x)); r.appendChild(d); box.appendChild(r); return r; };
    const crashed = (name) => adminMark(key("CRASHED", "sm", () => act("/api/arenas/crashed", { server: st.sel.server, dim: st.sel.dim, id: st.sel.id, player: name }), "ar:crash:" + name));
    if (isRaid(a)) {
      const rs = lv.raiders || [];
      if (rs.length) grp("RAIDERS", rs.length);
      rs.forEach((p) => row(p.name, [stt(p.how)].concat(p.how === "out" ? [el("span", "mono", " " + p.used + " / " + p.slots)] : []).concat(ctl && (p.how === "away" || p.how === "missing") ? [crashed(p.name)] : [])));
      (lv.extracting || []).forEach((e) => box.appendChild(el("div", "arpr armu", e.name + " is " + (e.kind === "chest" ? "extracting at chest " : "leaving by gateway ") + e.number)));
      const su = lv.signedUp || [];
      grp("SIGNED UP" + (a.raid ? " · min " + a.raid.min : ""), su.length);
      su.forEach((p) => row(p.name, ctl ? [adminMark(key("CANCEL", "sm dg", () => act("/api/arenas/unsign", { server: st.sel.server, dim: st.sel.dim, id: st.sel.id, player: p.id, name: p.name }), "ar:unsign:" + p.id))] : []));
      if (ctl) { // SIGN UP: the players online on the arena's own server (D907)
        const here = (typeof live !== "undefined" && live.players ? live.players : []).filter((p) => p.server === st.sel.server && !su.some((s) => s.id === p.id) && !rs.some((r) => r.id === p.id && r.how === "in"));
        const line = el("div", "arpr arsign"), pick = el("select"); pick.dataset.keep = "ar:signpick";
        const none = el("option", null, here.length ? "Sign up a player on " + st.sel.server + "…" : "Nobody else is on " + st.sel.server); none.value = ""; pick.appendChild(none);
        here.forEach((p) => { const o = el("option", null, p.name); o.value = p.id; pick.appendChild(o); });
        pick.disabled = !admin() || !here.length;
        pick.addEventListener("change", () => { const p = here.find((q) => q.id === pick.value); if (p) act("/api/arenas/signup", { server: st.sel.server, dim: st.sel.dim, id: st.sel.id, player: p.id, name: p.name }); });
        line.appendChild(pick); if (!admin()) line.appendChild(el("span", "rk ADMIN", "Admin")); box.appendChild(line);
      }
      const pts = st.live && st.live.points || [];
      if (pts.length) { grp("RAID POINTS", pts.length); pts.forEach((p, i) => { const r = el("div", "arpr"); r.appendChild(el("span", "nm", (i + 1) + ". " + (p.kind === "chest" ? "Extraction Chest" : p.kind === "gateway" ? "Gateway" : "Secret door"))); const d = el("span", "d"); d.appendChild(stt(p.state)); r.appendChild(d); box.appendChild(r); }); }
    } else {
      const fs = lv.fighters || [];
      grp("FIGHTERS", fs.length);
      fs.forEach((p) => row(p.name, [stt(p.state)].concat(ctl && (p.state === "out" || p.state === "late") ? [crashed(p.name)] : [])));
      if (!fs.length) box.appendChild(el("div", "note arpad", "No battle is running. START begins one with whoever is inside."));
    }
    if (st.liveErr) box.appendChild(el("div", "wderr arpad", st.liveErr));
    return box;
  }
  const arenaFeed = () => st.feed.filter((l) => st.sel && l.arena === st.sel.id && l.dim === st.sel.dim && String(l.server).toLowerCase() === st.sel.server.toLowerCase());
  function liveBody() { return st.ltab === "FEED" ? feedRows(arenaFeed(), false) : playersBody(); }
  function liveCount() { const lv = liveNow() || {}; return String(isRaid(st.page.arena) ? ((lv.raiders || []).length || (lv.signedUp || []).length) : (lv.fighters || []).length); }
  function drawLive() {
    if (!liveBox || !st.page || st.view !== "arena") return;
    if (typingIn(liveBox) || typingIn(sheetBox)) return;
    const h = hold(); liveBox.textContent = ""; liveBox.classList.toggle("folded", st.fold.live);
    liveBox.appendChild(winHead(liveBox, "LIVE", liveCount(), "live"));
    if (!st.fold.live) { liveBox.appendChild(tabsRow(["PLAYERS", "FEED"], st.ltab, (t) => { st.ltab = t; drawLive(); })); liveBox.appendChild(liveBody()); }
    give(h);
    drawSheet(); drawBar();
  }
  // a phone: one sheet from the bottom with LIVE and the settings pages (R8)
  function drawSheet() {
    if (!sheetBox || !st.page || desk()) return;
    const a = st.page.arena, grey = NOT_FOR[isRaid(a) ? "extraction" : "pvp"] || [];
    const h = hold(); sheetBox.textContent = ""; sheetBox.appendChild(el("div", "grab"));
    sheetBox.appendChild(tabsRow(["LIVE"].concat(PAGES.filter((p) => !grey.includes(p))), st.sheet, (t) => { st.sheet = t; drawSheet(); }));
    if (st.sheet === "LIVE") { sheetBox.appendChild(tabsRow(["PLAYERS", "FEED"], st.ltab, (t) => { st.ltab = t; drawSheet(); })); sheetBox.appendChild(liveBody()); }
    else sheetBox.appendChild(settingsBody(st.sheet));
    give(h);
  }

  // ---------------------------------------------------------------- the arena on a map
  // its outline in x and z: the box; a circle, the ellipse inside the box; a hexagon, corners at the middle of the east and west sides
  function outline(a) {
    const b = a.box; if (!b) return [];
    const x1 = b.minX, z1 = b.minZ, x2 = b.maxX + 1, z2 = b.maxZ + 1, cx = (x1 + x2) / 2, cz = (z1 + z2) / 2, rx = (x2 - x1) / 2, rz = (z2 - z1) / 2;
    if (a.shape === "circle") return Array.from({ length: 48 }, (_, i) => { const t = i / 48 * 2 * Math.PI; return { x: cx + rx * Math.cos(t), z: cz + rz * Math.sin(t) }; });
    if (a.shape === "hexagon") return [{ x: x1, z: cz }, { x: cx - rx / 2, z: z1 }, { x: cx + rx / 2, z: z1 }, { x: x2, z: cz }, { x: cx + rx / 2, z: z2 }, { x: cx - rx / 2, z: z2 }];
    return [{ x: x1, z: z1 }, { x: x2, z: z1 }, { x: x2, z: z2 }, { x: x1, z: z2 }];
  }
  // what stands on the map: the exit, the podium, the cameras, the planner's pins and the raid points
  function spots(a) {
    const out = [], y0 = a.box ? Math.round((a.box.minY + a.box.maxY) / 2) : 64;
    const put = (cls, label, l, title) => { if (l) out.push({ cls, label, x: l.x, y: l.y === undefined ? y0 : l.y, z: l.z, title: title || label }); };
    if (a.battle) put("exit", "EXIT", a.battle.exit, "Exit spot");
    if (a.podium) { put("pod", "1st", a.podium.first, "Podium, first"); put("pod", "2nd", a.podium.second, "Podium, second"); put("pod", "3rd", a.podium.third, "Podium, third"); }
    (a.cameras || []).forEach((c, i) => put("cam", "CAM " + (i + 1), c.spot, c.name + ", looks " + c.facing));
    (a.pins || []).forEach((p, i) => put("pin", String(i + 1), { x: p.x + 0.5, z: p.z + 0.5 }, String(p.structure).replace(/^minecraft:/, "")));
    ((a.raid && a.raid.points) || []).forEach((p, i) => put("rp " + p.kind + (p.fits ? "" : " bad"), String(i + 1), p.at || { x: p.x + 0.5, z: p.z + 0.5 },
      (p.kind === "chest" ? "Extraction Chest" : p.kind === "gateway" ? "Gateway" : "Secret door") + (p.fits ? "" : ": " + (p.why || "did not fit"))));
    if (st.mark) out.push({ cls: "cross", label: "+", x: st.mark.x, y: y0, z: st.mark.z, title: "The place picked" });
    return out;
  }
  const colourOf = (a) => isRaid(a) ? [127, 178, 255] : [255, 107, 92];

  // ---------------------------------------------------------------- picking a place on the map (D899, R4)
  // the settings window folds, a line says what is being picked; a press on the grid, or the middle of BlueMap's view, is the place
  let pickDone = null;
  function pick(title) {
    endPick(null);
    return new Promise((resolve) => {
      pickDone = resolve; st.picking = title; st.fold.set = true;
      draw();
    });
  }
  function endPick(at) {
    const f = pickDone; pickDone = null;
    if (st.picking) { st.picking = null; st.fold.set = false; }
    if (pageRoot) pageRoot.querySelectorAll(".arpick, .arcross").forEach((x) => x.remove());
    if (f) f(at);
  }
  function drawPick() {
    if (!pageRoot) return;
    pageRoot.querySelectorAll(".arpick, .arcross").forEach((x) => x.remove());
    if (!st.picking) return;
    const b = el("div", "arpick"); b.appendChild(el("b", null, "Pick the " + st.picking));
    b.appendChild(el("span", null, mapLayer && mapLayer.centre ? ": move the map until the cross is on it." : ": press the map there."));
    if (mapLayer && mapLayer.centre) { b.appendChild(key("USE THIS PLACE", "pri sm", () => { const c = mapLayer.centre(); if (c) endPick(c); }, "ar:pickhere")); pageRoot.appendChild(el("div", "arcross")); }
    b.appendChild(key("CANCEL", "sm", () => { endPick(null); draw(); }, "ar:pickcancel"));
    pageRoot.appendChild(b);
  }
  addEventListener("keydown", (ev) => { if (ev.key === "Escape" && host && st.picking) { endPick(null); draw(); } });
  function dropMap() { if (mapLayer) { try { mapLayer.drop(); } catch (e) { /* gone */ } mapLayer = null; } pageRoot = null; }
  function drawMap() {
    const stage = $("arstage"); if (!stage || !st.page) return;
    const a = st.page.arena, sig = st.sel.server + "|" + a.dimension + "|" + a.id + "|" + a.version;
    if (mapLayer && mapLayer.sel === st.sel) { if (mapLayer.sig !== sig) { mapLayer.sig = sig; mapLayer.update(a); } return; }
    if (mapLayer) { try { mapLayer.drop(); } catch (e) { /* gone */ } }
    const sel = st.sel; mapLayer = { sel, sig, update() {}, drop() {} }; // while the list of maps is read
    (typeof MapView !== "undefined" ? MapView.canShow(sel.server, a.dimension) : Promise.resolve(false)).then((can) => {
      if (!mapLayer || mapLayer.sel !== sel || !stage.isConnected) return;
      mapLayer = can ? blueMap(stage, sel, a) : grid(stage, sel, a, can === null ? "The list of maps could not be read: a plain grid, 16 blocks a square." : "BlueMap does not draw " + dimName(a.dimension) + " on " + sel.server + ": a plain grid, 16 blocks a square.");
      mapLayer.sel = sel; mapLayer.sig = sig;
    });
  }
  // a world the panel has no map of (R6): squares of 16 blocks, north up; dragged, and zoomed with the wheel or the keys
  function grid(stage, sel, a0, why) {
    stage.textContent = "";
    const box = el("div", "argrid"), svg = document.createElementNS("http://www.w3.org/2000/svg", "svg"), marks = el("div", "armarks"), note = el("div", "argridnote", why), coord = el("div", "arcoord");
    svg.setAttribute("class", "arsvg"); box.appendChild(svg); box.appendChild(marks); stage.appendChild(box); stage.appendChild(note); stage.appendChild(coord);
    const zoom = el("div", "arzoom"); const zin = key("+", "", () => { v.s = Math.min(24, v.s * 1.4); paint(); }), zout = key("−", "", () => { v.s = Math.max(0.2, v.s / 1.4); paint(); }), fit = key("FIT", "", () => { place(); paint(); });
    zoom.appendChild(zin); zoom.appendChild(zout); zoom.appendChild(fit); stage.appendChild(zoom);
    let a = a0; const v = { cx: 0, cz: 0, s: 2 };
    function place() {
      const b = a.box, w = box.clientWidth || 800, h = box.clientHeight || 600;
      if (!b) return;
      const wide = desk() && w > 1000, padL = wide ? 360 : 0, padR = wide ? 330 : 0, padT = desk() ? 50 : 110, padB = desk() ? 30 : h * 0.46; // clear of the windows, the bar and a phone's sheet
      const fw = Math.max(160, w - padL - padR), fh = Math.max(160, h - padT - padB);
      v.s = Math.max(0.2, Math.min(24, Math.min(fw, fh) * 0.84 / Math.max(b.maxX - b.minX + 1, b.maxZ - b.minZ + 1)));
      v.cx = (b.minX + b.maxX + 1) / 2 - (padL + fw / 2 - w / 2) / v.s; v.cz = (b.minZ + b.maxZ + 1) / 2 - (padT + fh / 2 - h / 2) / v.s;
    }
    const X = (x) => (x - v.cx) * v.s + box.clientWidth / 2, Z = (z) => (z - v.cz) * v.s + box.clientHeight / 2;
    function paint() {
      const g = 16 * v.s, big = g < 8 ? g * 8 : g;
      box.style.backgroundSize = big + "px " + big + "px";
      box.style.backgroundPosition = (((box.clientWidth / 2 - v.cx * v.s) % big) + big) % big + "px " + ((((box.clientHeight / 2 - v.cz * v.s) % big) + big) % big) + "px";
      const c = colourOf(a), pts = outline(a).map((p) => X(p.x).toFixed(1) + "," + Z(p.z).toFixed(1)).join(" ");
      svg.textContent = "";
      const poly = document.createElementNS("http://www.w3.org/2000/svg", "polygon"); poly.setAttribute("points", pts);
      poly.setAttribute("fill", "rgba(" + c.join(",") + ",.1)"); poly.setAttribute("stroke", "rgb(" + c.join(",") + ")"); poly.setAttribute("stroke-width", "2");
      const lv = liveNow(); if (lv && lv.running) poly.setAttribute("stroke-dasharray", "9 6"); // a battle or raid runs (D924)
      svg.appendChild(poly);
      marks.textContent = "";
      if (a.box) { const nm = el("span", "artip name", a.name); nm.style.left = X((a.box.minX + a.box.maxX + 1) / 2) + "px"; nm.style.top = (Z(a.box.minZ) - 20) + "px"; marks.appendChild(nm); }
      spots(a).forEach((s) => { const m = el("span", "armk " + s.cls, s.label); m.title = s.title; m.style.left = X(s.x) + "px"; m.style.top = Z(s.z) + "px"; marks.appendChild(m); });
      // who is inside now, from the live feed's positions
      if (a.box && typeof live !== "undefined") live.players.filter((p) => p.server === sel.server && p.dim === a.dimension && p.x >= a.box.minX - 8 && p.x <= a.box.maxX + 9 && p.z >= a.box.minZ - 8 && p.z <= a.box.maxZ + 9)
        .forEach((p) => { const m = el("span", "armk who"); m.appendChild(Players.face(p, 16)); m.appendChild(el("span", null, p.name)); m.style.left = X(p.x) + "px"; m.style.top = Z(p.z) + "px"; marks.appendChild(m); });
      coord.textContent = Math.round(v.cx) + ", " + Math.round(v.cz) + " · " + (16 * (g < 8 ? 8 : 1)) + " blocks a square";
    }
    box.addEventListener("pointerdown", (e) => {
      if (e.button !== 0) return; box.setPointerCapture(e.pointerId); const sx = e.clientX, sz = e.clientY, cx = v.cx, cz = v.cz; let moved = false;
      const move = (m) => { if (Math.hypot(m.clientX - sx, m.clientY - sz) > 4) moved = true; v.cx = cx - (m.clientX - sx) / v.s; v.cz = cz - (m.clientY - sz) / v.s; paint(); };
      const up = (u) => {
        box.removeEventListener("pointermove", move); box.removeEventListener("pointerup", up); box.removeEventListener("pointercancel", up);
        if (!moved && st.picking && u.type === "pointerup") { const r = box.getBoundingClientRect(); endPick({ x: Math.floor(v.cx + (u.clientX - r.left - r.width / 2) / v.s), z: Math.floor(v.cz + (u.clientY - r.top - r.height / 2) / v.s) }); }
      };
      box.addEventListener("pointermove", move); box.addEventListener("pointerup", up); box.addEventListener("pointercancel", up);
    });
    box.addEventListener("wheel", (e) => { e.preventDefault(); v.s = Math.max(0.2, Math.min(24, v.s * (e.deltaY < 0 ? 1.15 : 1 / 1.15))); paint(); }, { passive: false });
    const again = () => paint(); addEventListener("resize", again);
    const t = setInterval(paint, 5000); // players move with the live feed
    place(); paint(); setTimeout(() => { place(); paint(); }, 60);
    return { update(n) { a = n; paint(); }, drop() { clearInterval(t); removeEventListener("resize", again); } };
  }
  // BlueMap's own page in a frame (as the MAP tab), its bar hidden, on that world, looking down at the arena; the outline
  // and the spots as BlueMap markers in its popup set
  function blueMap(stage, sel, a0) {
    stage.textContent = "";
    const id = MapView.mapId(sel.server, a0.dimension), frame = el("iframe", "mframe"); frame.title = "Map"; frame.src = "/map/#" + id;
    stage.appendChild(frame);
    let a = a0, dead = false, tries = 0, placed = false;
    const esc = (t) => String(t).replace(/[&<>"']/g, (c) => ({ "&": "&amp;", "<": "&lt;", ">": "&gt;", '"': "&quot;", "'": "&#39;" }[c]));
    const bm = () => { try { return frame.contentWindow && frame.contentWindow.bluemap; } catch (e) { return null; } };
    function marks() {
      const b = bm(); if (!b || !b.mapViewer) return;
      try {
        const pop = b.mapViewer.markers.markerSets.get("bm-popup-set"); if (!pop) return;
        const keep = new Set(), c = colourOf(a), pts = outline(a), y = a.box ? Math.round((a.box.minY + a.box.maxY) / 2) : 64;
        if (pts.length) { pop.updateMarkerFromData("bsp-ar:outline", { type: "shape", position: { x: pts[0].x, y, z: pts[0].z }, shape: pts, shapeY: y, depthTest: false, lineWidth: 3,
          lineColor: { r: c[0], g: c[1], b: c[2], a: 0.95 }, fillColor: { r: c[0], g: c[1], b: c[2], a: 0.12 }, label: esc(a.name), detail: "<b>" + esc(a.name) + "</b>", classes: [] }); keep.add("bsp-ar:outline"); }
        spots(a).forEach((s, i) => { const k = "bsp-ar:" + i; pop.updateMarkerFromData(k, { type: "html", position: { x: s.x, y: s.y + 1, z: s.z }, label: esc(s.title),
          html: '<span class="bsp-armk ' + esc(s.cls) + '" title="' + esc(s.title) + '">' + esc(s.label) + "</span>", anchor: { x: 0, y: 0 }, classes: [] }); keep.add(k); });
        [...pop.markers.keys()].forEach((k) => { if (String(k).startsWith("bsp-ar:") && !keep.has(k)) pop.remove(pop.markers.get(k)); });
      } catch (e) { /* BlueMap's internals moved: the map still works without the marks */ }
    }
    async function settle() {
      if (dead) return;
      const b = bm();
      if (!b || !b.mapViewer || !b.mapsMap || !b.mapsMap.has(id)) { if (++tries < 60) setTimeout(settle, 300); return; }
      try { if (!b.mapViewer.map || b.mapViewer.map.data.id !== id) await Promise.race([b.switchMap(id, false), new Promise((r) => setTimeout(r, 15000))]); } catch (e) { /* not a map BlueMap knows */ }
      if (dead) return;
      if (!placed && a.box) {
        placed = true;
        const cm = b.mapViewer.controlsManager, cx = (a.box.minX + a.box.maxX + 1) / 2, cz = (a.box.minZ + a.box.maxZ + 1) / 2, y = Math.round((a.box.minY + a.box.maxY) / 2);
        const look = () => { try { cm.position.set(cx, y, cz); cm.distance = Math.max(a.box.maxX - a.box.minX, a.box.maxZ - a.box.minZ) * 1.6 + 40; cm.angle = 0; cm.rotation = 0; } catch (e) { /* not ready */ } };
        look(); setTimeout(() => { if (!dead) look(); }, 1200);
      }
      marks();
    }
    frame.addEventListener("load", () => {
      const d = frame.contentDocument; if (!d) return;
      const css = d.createElement("style");
      css.textContent = ".control-bar{display:none!important}"
        + ".bsp-armk{font:600 10px sans-serif;color:#e8eaf0;background:rgba(10,12,16,.85);border:1px solid #2a2f3a;border-radius:5px;padding:1px 6px;white-space:nowrap;transform:translate(-50%,-50%);display:inline-block}"
        + ".bsp-armk.exit{background:#19d3b0;color:#10151c;border-color:#19d3b0}.bsp-armk.pod{background:#ffd23a;color:#10151c;border-color:#ffd23a}"
        + ".bsp-armk.pin{background:#ffd23a;color:#10151c;border:2px solid #10151c;border-radius:50%;padding:1px 5px}"
        + ".bsp-armk.rp{background:#19d3b0;color:#10151c;border:2px solid #10151c}.bsp-armk.rp.gateway{background:#b58cff}.bsp-armk.rp.door{background:#7fb2ff}.bsp-armk.rp.bad{background:#ff3b3b;color:#fff}";
      d.head.appendChild(css);
      try { frame.contentWindow.dispatchEvent(new Event("resize")); } catch (e) { /* gone */ }
      tries = 0; settle();
    });
    const centre = () => { const b = bm(); try { const p = b.mapViewer.controlsManager.position; return { x: Math.floor(p.x), z: Math.floor(p.z) }; } catch (e) { return null; } };
    return { update(n) { a = n; marks(); }, drop() { dead = true; }, centre };
  }
  addEventListener("resize", () => { if (host && st.view === "arena" && pageRoot && pageRoot.dataset.desk !== String(desk())) draw(); });
  document.addEventListener("visibilitychange", () => { if (!document.hidden && host && st.view === "arena") pollLive(); });

  function setArena(now) { // the arena as a save's answer gave it
    if (!st.page || !now) return;
    st.page.arena = now;
    st.live = { live: now.live, version: now.version, regrowing: now.terrain ? now.terrain.regrowing : -1, points: ((now.raid && now.raid.points) || []).map((p) => ({ kind: p.kind, state: p.state })), readAt: nowS(), now: nowS() };
    boardSoon();
  }
  return { mount, unmount, home, open, onLive, event, resync, reload: () => { if (host && st.view === "arena") loadPage(); }, current: () => st.sel,
    redraw: () => { if (host && st.view === "arena") draw(); }, setArena, pick, fmt, when,
    showKits: () => { endPick(null); st.view = "kits"; st.sel = null; st.page = null; clearTimeout(liveTimer); if (typeof tab !== "undefined" && tab !== "Arenas") { tab = "Arenas"; render(); } else draw(); },
    redrawAll: () => { draw(); if (st.view === "board") loadBoard(); }, view: () => (host ? st.view : ""), mark: (m) => { st.mark = m; },
    setShared: (profiles, tiers) => { if (st.page) { st.page.profiles = profiles; st.page.lootTiers = tiers; } } };
})();
