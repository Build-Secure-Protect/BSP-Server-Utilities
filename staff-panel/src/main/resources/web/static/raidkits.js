"use strict";
// RAID KITS and a player's RAIDS section (SU-193; D896 to D898, D911 to D913; set BP S4 and S5). RAID KITS, a page of the
// ARENAS tab: the base slots for the network, every raid kit (its items, price and switch) and extraction pack, and a
// player search. A player's RAIDS section on their card: the kit and pack waiting for their next raid (CANCEL AND REFUND,
// or CANCEL, NO REFUND on a second press), a gift, and their stash and raid record on each server (GIVE BACK, a stack
// removed with UNDO for a minute, CLEAR). Every rank reads; Admins and Owners change. Every change names the stamp the
// page read; one that moved brings the thing back as it is. Text from the network is set with textContent only.

const RaidKitsView = (() => {
  const ARM_MS = 3000, UNDO_MS = 60000;
  const st = { data: null, err: "", msg: null, busy: false, open: "", items: null, armed: null, q: "", rkAt: new Map() };
  let host = null;
  const admin = () => typeof me !== "undefined" && me && (me.rank === "ADMIN" || me.rank === "OWNER");
  const num = (n) => Number(n).toLocaleString("en-GB");
  const price = (p, cur) => Number(p) === 0 ? "free" : num(p) + (cur === "coins" ? " in coins" : " pieces");

  function key(text, cls, fn, keep) {
    const b = el("button", "wdkey sm" + (cls ? " " + cls : ""), text); b.type = "button"; if (keep) b.dataset.keep = keep;
    b.addEventListener("click", (ev) => { ev.stopPropagation(); fn(ev); }); return b;
  }
  function adm(b) { if (!admin()) { b.disabled = true; b.title = "For Admins and Owners."; } if (st.busy) b.disabled = true; return b; }
  function sure(text, cls, id, fn, redraw) { // pressed twice within 3 s (D911)
    const on = st.armed && st.armed.id === id && Date.now() - st.armed.at < ARM_MS;
    return adm(key(on ? "SURE? " + text : text, (cls || "dg") + (on ? " sure" : ""), () => {
      if (st.armed && st.armed.id === id && Date.now() - st.armed.at < ARM_MS) { st.armed = null; fn(); return; }
      st.armed = { id, at: Date.now() }; redraw(); setTimeout(() => { if (st.armed && st.armed.id === id) { st.armed = null; redraw(); } }, ARM_MS + 40);
    }, "rk:" + id));
  }
  function pic(item, size) {
    const i = typeof Pictures !== "undefined" ? Pictures.indexOf(item) : -1, p = i >= 0 ? Pictures.icon(i, size) : null;
    if (p) { p.title = item; return p; }
    const s = el("span", "rkpic", String(item).replace(/^.*:/, "").slice(0, 2).toUpperCase()); s.title = item; s.style.width = s.style.height = size + "px"; return s;
  }
  function itemList() { // every item id the panel has a picture of, for typing one in
    let dl = document.getElementById("rkitems");
    if (!dl) { dl = el("datalist"); dl.id = "rkitems"; document.body.appendChild(dl); const c = typeof Pictures !== "undefined" ? Pictures.ready() : null; if (c) [...new Set(c.items.map((x) => x.id))].slice(0, 6000).forEach((id) => { const o = el("option"); o.value = id; dl.appendChild(o); }); }
    return "rkitems";
  }
  function inp(value, type, keep, ph) { const i = el("input", "aein"); i.type = type || "text"; i.value = value == null ? "" : value; if (keep) i.dataset.keep = keep; if (ph) i.placeholder = ph; i.disabled = !admin() || st.busy; return i; }
  function field(label, input) { const f = el("label", "aefield", label); f.appendChild(input); return f; }
  function line(text, ...right) { const r = el("div", "aeline"); r.appendChild(el("span", "nm", text)); const d = el("span", "d"); right.forEach((x) => x && d.appendChild(x)); r.appendChild(d); return r; }

  // ---------------------------------------------------------------- the page (S4)
  async function load(refresh) {
    const r = await call("/api/raidkits/list", { refresh: !!refresh });
    if (r.ok) { r.kits = (r.kits || []).map((k) => Object.assign(k, { items: k.items || [] })); r.packs = r.packs || []; r.settings = r.settings || {}; st.data = r; st.err = ""; } else st.err = r.message;
    redraw();
  }
  async function send(path, body) {
    if (st.busy) return null;
    st.busy = true; redraw();
    const r = await call(path, body, true);
    st.busy = false; st.msg = { ok: !!r.ok, text: (r.stale ? "It was changed since you read it: here it is as it is now. " : "") + (r.stale ? "" : r.message || (r.ok ? "Saved." : "It was refused.")) };
    await load(true);
    return r;
  }
  function open() { st.open = ""; st.items = null; st.msg = null; ArenasView.showKits(); }
  const shown = () => !!host && host.isConnected && ArenasView.view() === "kits"; // only while RAID KITS is the page shown (audit: a late answer drew it over another tab)
  function redraw() { if (shown()) draw(host); }
  function draw(main) {
    host = main;
    const h = hold(); main.textContent = "";
    const head = el("div", "wdhead arhead");
    head.appendChild(key("‹ BOARD", "", () => { ArenasView.home(); ArenasView.redrawAll(); }, "rk:back"));
    head.appendChild(el("span", "wdtitle", "RAID KITS"));
    if (st.data) head.appendChild(el("span", "mu arcount", "the network's, read through " + st.data.server));
    head.appendChild(el("span", "grow")); head.appendChild(key("REFRESH", "ghost", () => load(true), "rk:refresh"));
    main.appendChild(head);
    if (st.msg) { const m = el("div", st.msg.ok ? "okm armsg" : "err armsg", st.msg.text); m.addEventListener("click", () => { st.msg = null; redraw(); }); main.appendChild(m); }
    if (st.err) main.appendChild(el("div", "err", st.err));
    if (!st.data) { if (!st.err) { main.appendChild(el("div", "note", "Reading the raid kits…")); load(false); } give(h); return; }
    if (!admin()) main.appendChild(line("Raid kits and packs are changed by Admins and Owners.", el("span", "rk ADMIN", "Admin")));
    const d = st.data, s = d.settings, body = el("div", "rkbody"); body.dataset.scroll = "rkbody"; main.appendChild(body);
    // the base slots
    const base = el("div", "aecard"), bi = inp(s.fromConfig ? "" : s.baseSlots, "number", "rk:slots", "0 to 64");
    base.appendChild(el("div", "arsect", "BASE SLOTS"));
    base.appendChild(el("div", "note", "The stacks a raider gets out with no pack: " + s.baseSlots + (s.fromConfig ? " here, from each server's own config (not set for the network)." : " on every server, set for the network.")));
    base.appendChild(line("", bi, adm(key("SET FOR THE NETWORK", "pri", () => { if (/^\d+$/.test(bi.value.trim())) send("/api/raidkits/slots", { slots: Number(bi.value), edited: s.edited }); }, "rk:slotsset")),
      s.fromConfig ? null : sure("USE EACH SERVER'S CONFIG", "", "slotscfg", () => send("/api/raidkits/slots", { slots: -1, edited: s.edited }), redraw)));
    body.appendChild(base);
    const cols = el("div", "rkcols"); body.appendChild(cols);
    // kits
    const kc = el("div", "rkcol"); kc.appendChild(el("div", "arsect", "RAID KITS · " + d.kits.length + " of " + s.maxKits)); cols.appendChild(kc);
    d.kits.forEach((k) => kc.appendChild(kitCard(k, s)));
    kc.appendChild(maker("kit", "A new raid kit", "/api/raidkits/kit"));
    // packs
    const pc = el("div", "rkcol"); pc.appendChild(el("div", "arsect", "EXTRACTION PACKS · " + d.packs.length + " of " + s.maxPacks)); cols.appendChild(pc);
    d.packs.forEach((p) => pc.appendChild(packCard(p, s)));
    pc.appendChild(maker("pack", "A new pack", "/api/raidkits/pack"));
    // a player's gear and stashes (D898)
    const fc = el("div", "aecard"); fc.appendChild(el("div", "arsect", "A PLAYER'S RAID GEAR AND STASH"));
    const q = inp(st.q, "search", "rk:q", "A player online now…"); q.disabled = false; q.addEventListener("input", () => { st.q = q.value; redraw(); });
    fc.appendChild(q);
    const found = st.q.trim() && typeof live !== "undefined" ? live.players.filter((p) => p.name.toLowerCase().includes(st.q.trim().toLowerCase())).slice(0, 8) : [];
    found.forEach((p) => fc.appendChild(line(p.name + " · " + p.server, key("RAIDS ›", "link", () => { autoShow = p.id; openPlayerSheet(p.id); }))));
    fc.appendChild(el("div", "note", "It opens their card, with RAIDS on it. Someone who is not online: More › Find a player."));
    body.appendChild(fc);
    give(h);
  }
  function maker(kind, title, path) {
    const c = el("div", "aecard"), id = inp("", "text", "rk:new" + kind + "id", "its id: a-z 0-9 _"), nm = inp("", "text", "rk:new" + kind + "nm", "its name");
    c.appendChild(el("div", "arsect", title.toUpperCase()));
    c.appendChild(line("", id, nm, adm(key("+ " + (kind === "kit" ? "KIT" : "PACK"), "pri", () => { if (id.value.trim() && nm.value.trim()) send(path, { op: "create", id: id.value.trim().toLowerCase(), name: nm.value.trim() }); }, "rk:new" + kind))));
    c.appendChild(el("div", "note", kind === "kit" ? "Made switched off and empty: fill it, price it, then switch it on." : "Made switched off, with 27 slots."));
    return c;
  }
  function onOff(thing, path) {
    return adm(key(thing.enabled ? "ON" : "OFF", thing.enabled ? "on" : "", () => send(path, { op: "enable", id: thing.id, on: !thing.enabled, edited: thing.edited }), "rk:on:" + thing.id));
  }
  function setter(thing, path, fieldName, type) { // one setting, saved when its box is left
    const i = inp(thing[fieldName], type, "rk:" + thing.id + ":" + fieldName);
    i.addEventListener("change", () => { const v = i.value.trim(); if (type === "number" && !/^\d+$/.test(v)) { i.value = thing[fieldName]; return; } // an emptied box is not a price of nothing (audit)
      if (String(v) !== String(thing[fieldName])) send(path, { op: "set", id: thing.id, field: fieldName, value: type === "number" ? Number(v) : v, edited: thing.edited }); });
    return i;
  }
  function kitCard(k, s) {
    const c = el("div", "aecard rkkit" + (k.enabled ? "" : " off")), open = st.open === "k:" + k.id;
    const top = el("div", "aeline"); top.appendChild(el("b", "nm", k.name)); top.appendChild(el("span", "mono mu", k.id));
    const d = el("span", "d"); d.appendChild(el("span", "mu", price(k.price, k.currency))); d.appendChild(onOff(k, "/api/raidkits/kit"));
    d.appendChild(key(open ? "CLOSE" : "EDIT", open ? "on" : "", () => { st.open = open ? "" : "k:" + k.id; st.items = null; redraw(); }, "rk:edit:" + k.id)); top.appendChild(d); c.appendChild(top);
    if (k.description && !open) c.appendChild(el("div", "mu arsmall", k.description));
    const rows = open && st.items ? st.items : k.items, strip = el("div", "rkitems");
    rows.forEach((r, i) => {
      const cell = el("span", "rkitem"); cell.appendChild(pic(r.item, 28)); if (r.count > 1) cell.appendChild(el("i", null, String(r.count))); cell.title = r.item + " × " + r.count;
      if (open && admin()) { const x = el("button", "rkx", "×"); x.type = "button"; x.title = "Take it out"; x.addEventListener("click", () => { st.items = rows.filter((_, j) => j !== i); redraw(); }); cell.appendChild(x); }
      strip.appendChild(cell);
    });
    if (!rows.length) strip.appendChild(el("span", "mu arsmall", "No items yet."));
    c.appendChild(strip);
    if (k.missing > 0) c.appendChild(el("div", "wderr", k.missing + " of its items are from a mod the answering server does not have: change it on a server that has the mod."));
    if (!open) return c;
    c.appendChild(el("div", "aetwo")).append(field("Name", setter(k, "/api/raidkits/kit", "name")), field("Price", setter(k, "/api/raidkits/kit", "price", "number")));
    const cur = el("select", "aein"); cur.dataset.keep = "rk:" + k.id + ":cur"; cur.disabled = !admin() || st.busy; [["pieces", "Pieces (the bank)"], ["coins", "Coins"]].forEach(([v, l]) => { const o = el("option", null, l); o.value = v; o.selected = k.currency === v; cur.appendChild(o); });
    cur.addEventListener("change", () => send("/api/raidkits/kit", { op: "set", id: k.id, field: "currency", value: cur.value, edited: k.edited }));
    c.appendChild(el("div", "aetwo")).append(field("Description", setter(k, "/api/raidkits/kit", "description")), field("Paid in", cur));
    // its items: a stack added by its id, taken out with ×, saved together
    const it = inp("", "text", "rk:additem", "an item's id, as minecraft:bread"), n = inp(1, "number", "rk:addcount"); it.setAttribute("list", itemList()); n.min = 1;
    c.appendChild(line("", it, n, adm(key("+ STACK", "", () => { const id = it.value.trim().toLowerCase(), cnt = Math.max(1, Math.floor(Number(n.value) || 1)); if (!/^[a-z0-9_.-]+:[a-z0-9_./-]+$/.test(id)) return;
      st.items = (st.items || k.items).map((r) => ({ item: r.item, count: r.count, nbt: r.nbt || "" })).concat([{ item: id, count: cnt, nbt: "" }]); redraw(); }, "rk:addgo"))));
    const keys = el("div", "aekeys");
    if (st.items) { keys.appendChild(el("span", "argold", "Items changed, not saved"));
      keys.appendChild(adm(key("SAVE ITEMS", "pri", async () => { const r = await send("/api/raidkits/kit", { op: "items", id: k.id, items: st.items.map((r) => ({ item: r.item, count: r.count, nbt: r.nbt || "" })), edited: k.edited }); if (r && r.ok) { st.items = null; redraw(); } }, "rk:saveitems")));
      keys.appendChild(key("UNDO", "", () => { st.items = null; redraw(); }, "rk:undoitems")); }
    keys.appendChild(sure("DELETE", "dg", "delk:" + k.id, () => { st.open = ""; send("/api/raidkits/kit", { op: "delete", id: k.id, edited: k.edited }); }, redraw));
    c.appendChild(keys);
    c.appendChild(el("div", "note", "At most " + s.maxItems + " stacks. Gear already bought keeps what it was bought with. An item's data (enchantments, names) is kept as saved; a stack with data is set up in game."));
    return c;
  }
  function packCard(p, s) {
    const c = el("div", "aecard rkkit" + (p.enabled ? "" : " off")), open = st.open === "p:" + p.id;
    const top = el("div", "aeline"); top.appendChild(el("span", "rkslots", String(p.slots))); top.appendChild(el("b", "nm", p.name)); top.appendChild(el("span", "mono mu", p.id));
    const d = el("span", "d"); d.appendChild(el("span", "mu", price(p.price, "pieces"))); d.appendChild(onOff(p, "/api/raidkits/pack"));
    d.appendChild(key(open ? "CLOSE" : "EDIT", open ? "on" : "", () => { st.open = open ? "" : "p:" + p.id; redraw(); }, "rk:edit:" + p.id)); top.appendChild(d); c.appendChild(top);
    if (!open) return c;
    c.appendChild(el("div", "aetwo")).append(field("Name", setter(p, "/api/raidkits/pack", "name")), field("Slots, " + s.minPackSlots + " to " + s.maxPackSlots, setter(p, "/api/raidkits/pack", "slots", "number")));
    c.appendChild(line("", field("Price, pieces", setter(p, "/api/raidkits/pack", "price", "number")), sure("DELETE", "dg", "delp:" + p.id, () => { st.open = ""; send("/api/raidkits/pack", { op: "delete", id: p.id, edited: p.edited }); }, redraw)));
    return c;
  }
  // a kit, a pack or the base slots changed somewhere: the page reads again
  function onLive(l) {
    let moved = false;
    (l && l.servers || []).forEach((s) => { if (typeof s.rkAt !== "number") return; const was = st.rkAt.get(s.server); st.rkAt.set(s.server, s.rkAt); if (was !== undefined && was !== s.rkAt) moved = true; });
    if (moved && shown() && !st.busy && !st.items && !typingIn(host)) load(true);
  }

  // ---------------------------------------------------------------- a player's RAIDS section (S5)
  const sections = new Map(); let autoShow = null;
  function section(p) {
    let s = sections.get(p.id);
    if (s) return s;
    if (sections.size > 40) sections.clear();
    s = el("div", "ktpsec rksec");
    const head = el("div", "wdtrow"), inner = el("div", "rkraids"), sec = { data: null, err: "", msg: null, busy: false, undo: null, giveK: "", giveP: "", cancel: "" };
    head.appendChild(el("div", "sect grow", "RAIDS"));
    let shown = false;
    const read = async () => { inner.textContent = ""; inner.appendChild(el("div", "note", "Reading their raid gear and stashes…")); const r = await call("/api/raidkits/player", { player: p.id }); if (r.ok) { sec.data = r; sec.err = ""; } else sec.err = r.message; if (!st.data) { const l = await call("/api/raidkits/list", {}); if (l.ok) st.data = l; } paint(); };
    const act = async (path, body) => { if (sec.busy) return null; sec.busy = true; paint(); const r = await call(path, Object.assign({ player: p.id, name: p.name }, body), true); sec.busy = false;
      sec.msg = { ok: !!r.ok, text: r.stale ? "It changed since you read it: here it is as it is now." : r.message || (r.ok ? "Done." : "It was refused.") }; await read(); return r; };
    const k2 = (text, cls, fn, keep) => { const b = key(text, cls, fn, keep); if (!admin() || sec.busy) b.disabled = true; return b; };
    const sure2 = (text, cls, id, fn) => { const b = sure(text, cls, p.id + id, fn, paint); if (sec.busy) b.disabled = true; return b; };
    function paint() {
      const h = hold(); inner.textContent = "";
      if (sec.msg) { const m = el("div", sec.msg.ok ? "okm armsg" : "err armsg", sec.msg.text); m.addEventListener("click", () => { sec.msg = null; paint(); }); inner.appendChild(m); }
      if (sec.err) { inner.appendChild(el("div", "err", sec.err)); give(h); return; }
      const d = sec.data; if (!d) { give(h); return; }
      // what waits for their next raid (D913)
      inner.appendChild(el("div", "arsect", "WAITING FOR THEIR NEXT RAID"));
      if (d.gearError) inner.appendChild(el("div", "wderr", d.gearError));
      const w = d.waiting;
      if (w) {
        [["kit", w.kitId, w.kitName, w.kitPrice, w.kitCurrency, w.kitBoughtMs, (w.kitItems || []).length + " stacks"], ["pack", w.packId, w.packName, w.packPrice, "pieces", w.packBoughtMs, w.packSlots + " slots"]].forEach(([part, id, name, paid, cur, at, what]) => {
          if (!id) { inner.appendChild(el("div", "mu arsmall rkline", "No " + (part === "kit" ? "raid kit" : "pack") + " waiting.")); return; }
          const open = sec.cancel === part; // its own state: the SURE? of the second key must not shut the row (audit)
          inner.appendChild(line((part === "kit" ? "Kit: " : "Pack: ") + name + " · " + what + " · " + (Number(paid) > 0 ? "paid " + price(paid, cur) : "a gift"),
            open ? k2("CANCEL AND REFUND", "pri", () => { sec.cancel = ""; act("/api/raidkits/gear", { op: "cancel", part, boughtMs: at, refund: true }); }, "rk:refund:" + part) : k2("CANCEL…", "", () => { sec.cancel = part; paint(); }, "rk:cancel:" + part),
            open ? sure2("CANCEL, NO REFUND", "gold", "norefund" + part, () => { sec.cancel = ""; act("/api/raidkits/gear", { op: "cancel", part, boughtMs: at, refund: false }); }) : null));
        });
        if (!d.fresh) inner.appendChild(el("div", "note", "From one server's own copy: it may be behind if they played elsewhere since."));
        if (w.owedCoins > 0 || w.owedPieces > 0) inner.appendChild(el("div", "note", "Owed at their next login: " + [w.owedPieces > 0 ? num(w.owedPieces) + " pieces" : "", w.owedCoins > 0 ? num(w.owedCoins) + " in coins" : ""].filter(Boolean).join(", ") + "."));
        const kits = (st.data && st.data.kits) || [], packs = (st.data && st.data.packs) || [];
        const pickOf = (list, cur, set, keep) => { const s2 = el("select", "aein"); s2.dataset.keep = keep; s2.disabled = !admin() || sec.busy; const n0 = el("option", null, "Give…"); n0.value = ""; s2.appendChild(n0);
          list.forEach((x) => { const o = el("option", null, x.name + (x.slots ? " (" + x.slots + ")" : "")); o.value = x.id; o.selected = cur === x.id; s2.appendChild(o); }); s2.addEventListener("change", () => set(s2.value)); return s2; };
        inner.appendChild(line("A gift, free (one waiting is paid back and replaced)", pickOf(kits, sec.giveK, (v) => { sec.giveK = v; }, "rk:givek:" + p.id), k2("GIVE KIT", "", () => { if (sec.giveK) act("/api/raidkits/gear", { op: "give", part: "kit", gift: sec.giveK, boughtMs: w.kitBoughtMs }); }, "rk:givekgo"),
          pickOf(packs, sec.giveP, (v) => { sec.giveP = v; }, "rk:givep:" + p.id), k2("GIVE PACK", "", () => { if (sec.giveP) act("/api/raidkits/gear", { op: "give", part: "pack", gift: sec.giveP, boughtMs: w.packBoughtMs }); }, "rk:givepgo")));
      }
      // their stash and record on each server (D898, D912)
      (d.stashes || []).forEach((s2) => {
        inner.appendChild(el("div", "arsect rkstashhead", "STASH ON " + s2.server.toUpperCase()));
        if (s2.error) { inner.appendChild(el("div", "wderr", s2.error)); return; }
        const r = s2.record || {};
        inner.appendChild(el("div", "mu arsmall", r.raids ? r.raids + " raids · got out " + r.gotOut + " · " + r.extracted + " stacks out · " + r.lost + " lost · " + r.kills + " kills" : "No raid there yet."));
        const strip = el("div", "rkitems"), can = s2.ctl && admin();
        (s2.stacks || []).forEach((x, i) => {
          const cell = el("span", "rkitem"); cell.appendChild(pic(x.id, 28)); if (x.n > 1) cell.appendChild(el("i", null, String(x.n))); cell.title = (x.name || x.id) + " × " + x.n;
          if (can) { const id = "rm" + s2.server + i, on = st.armed && st.armed.id === p.id + id && Date.now() - st.armed.at < ARM_MS; const b = el("button", "rkx" + (on ? " sure" : ""), on ? "sure?" : "×"); b.type = "button"; b.disabled = sec.busy; b.title = "Remove this stack";
            b.addEventListener("click", async () => { if (!(st.armed && st.armed.id === p.id + id && Date.now() - st.armed.at < ARM_MS)) { st.armed = { id: p.id + id, at: Date.now() }; paint(); setTimeout(paint, ARM_MS + 40); return; }
              st.armed = null; const a = await act("/api/raidkits/stash", { op: "remove", server: s2.server, index: i, hash: x.h, count: x.n }); if (a && a.ok && a.undo) { sec.undo = { server: s2.server, at: Date.now(), u: a.undo }; paint(); setTimeout(paint, UNDO_MS + 100); } });
            cell.appendChild(b); }
          strip.appendChild(cell);
        });
        if (!(s2.stacks || []).length) strip.appendChild(el("span", "mu arsmall", "Empty."));
        inner.appendChild(strip);
        if (!s2.ctl) { inner.appendChild(el("div", "note", "Read only: this server needs Region Guard 0.11.0 and BSP-Core 1.31.0.")); return; }
        const it = inp("", "text", "rk:gb:" + s2.server + p.id, "give back an item: its id"), n = inp(1, "number", "rk:gbn:" + s2.server + p.id); it.setAttribute("list", itemList()); n.min = 1; it.disabled = n.disabled = !admin() || sec.busy;
        const und = sec.undo && sec.undo.server === s2.server && Date.now() - sec.undo.at < UNDO_MS ? sec.undo : null;
        inner.appendChild(line("", it, n, k2("GIVE BACK", "", () => { const id = it.value.trim().toLowerCase(); if (/^[a-z0-9_.-]+:[a-z0-9_./-]+$/.test(id)) act("/api/raidkits/stash", { op: "add", server: s2.server, item: id, count: Math.max(1, Math.floor(Number(n.value) || 1)), snbt: "" }); }, "rk:gbgo:" + s2.server),
          und ? k2("UNDO THE REMOVAL", "gold", () => { sec.undo = null; act("/api/raidkits/stash", { op: "add", server: s2.server, item: und.u.item, count: und.u.count, snbt: und.u.snbt || "", undo: true }); }, "rk:undo:" + s2.server) : null,
          (s2.stacks || []).length ? sure2("CLEAR", "dg", "clear" + s2.server, () => act("/api/raidkits/stash", { op: "clear", server: s2.server })) : null));
      });
      if (!(d.stashes || []).length) inner.appendChild(el("div", "note", "No server that reads its arenas is sending to the panel now."));
      if (!admin()) inner.appendChild(line("Their gear and stashes are changed by Admins and Owners.", el("span", "rk ADMIN", "Admin")));
      give(h);
    }
    const refresh = key("REFRESH", "ghost", read); refresh.classList.add("hidden");
    const toggle = key("SHOW", "ghost", () => { shown = !shown; toggle.textContent = shown ? "HIDE" : "SHOW"; refresh.classList.toggle("hidden", !shown); if (shown) read(); else inner.textContent = ""; });
    toggle.dataset.keep = "rksec:" + p.id;
    head.appendChild(refresh); head.appendChild(toggle); s.appendChild(head); s.appendChild(inner);
    sections.set(p.id, s);
    if (autoShow === p.id) { autoShow = null; setTimeout(() => { if (!shown) toggle.click(); }, 50); } // opened from RAID KITS' search
    return s;
  }
  return { open, draw, onLive, section };
})();
