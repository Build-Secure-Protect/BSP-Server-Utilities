"use strict";
// The ARENAS tab's settings pages (SU-191; D895, D899, D900, D904, D906, D911; set BQ R2 to R4): under each page of an
// arena's settings, the keys that change it. A typed or switched setting turns gold and waits for SAVE; adding, deleting,
// a spot picked on the map, MODE, REROLL and REGENERATE go at once (the ones that cannot be undone asked twice). Every save
// carries the version the page read: when the arena was changed in game meanwhile nothing is saved, and the page shows it
// as it is now under a gold line. Admins and Owners change; everyone else sees the keys greyed. Terrain profiles and loot
// tiers belong to one server (D904). Text from the network is set with textContent only.

const ArenaEdit = (() => {
  let forKey = "", pend = new Map(), note = null, busy = false, spot = null, choices = null, choicesFor = "", sel2 = { pin: -1, point: -1 }, armed = null;
  const ARM_MS = 3000;
  const admin = () => typeof me !== "undefined" && me && (me.rank === "ADMIN" || me.rank === "OWNER");
  const mmss = (s) => Math.floor(s / 60) + ":" + String(s % 60).padStart(2, "0");
  const loc = (l) => l ? Math.floor(l.x) + ", " + Math.floor(l.y) + ", " + Math.floor(l.z) : "not set";
  const FACING = [["North", 180], ["East", -90], ["South", 0], ["West", 90]];

  // ---------------------------------------------------------------- sending
  async function send(sel, pd, changes, keep) {
    if (busy) return;
    busy = true; ArenasView.redraw();
    const r = await call("/api/arenas/set", Object.assign({ version: pd.arena.version, changes }, sel), true);
    busy = false;
    if (ArenasView.current() !== sel) { ArenasView.redraw(); return; } // another arena was opened meanwhile: its page is not this answer's (audit)
    if (r.now) ArenasView.setArena(r.now);
    if (r.stale) { pend.clear(); note = { stale: true, text: "Changed in game since you read it: here it is as it is now." }; }
    else { note = { ok: !!r.ok, text: r.message || (r.ok ? "Saved." : "It was refused.") }; if (r.ok && !keep) pend.clear(); } // refused: what was typed stays, to put right
    ArenasView.redraw();
  }
  const now1 = (sel, pd, change) => send(sel, pd, [change], true); // one change at once; what waits for SAVE stays waiting
  async function post(path, body) {
    if (busy) return null;
    busy = true; ArenasView.redraw();
    const r = await call(path, body, true);
    busy = false; note = { ok: !!r.ok, text: r.message || (r.ok ? "Done." : "It was refused.") };
    return r;
  }

  // ---------------------------------------------------------------- the pieces of a page
  function key(text, cls, fn, keep) {
    const b = el("button", "wdkey sm" + (cls ? " " + cls : ""), text); b.type = "button"; if (keep) b.dataset.keep = keep;
    b.disabled = busy || !can; b.addEventListener("click", fn); return b;
  }
  function sure(text, cls, id, fn) { // pressed twice within 3 s (D911)
    const on = armed && armed.id === id && Date.now() - armed.at < ARM_MS;
    return key(on ? "SURE? " + text : text, (cls || "dg") + (on ? " sure" : ""), () => {
      if (armed && armed.id === id && Date.now() - armed.at < ARM_MS) { armed = null; fn(); return; }
      armed = { id, at: Date.now() }; ArenasView.redraw(); setTimeout(() => { if (armed && armed.id === id) { armed = null; ArenasView.redraw(); } }, ARM_MS + 40);
    }, "ae:" + id);
  }
  let can = false;
  function field(label, input) { const f = el("label", "aefield", label); f.appendChild(input); return f; }
  // a setting that waits for SAVE: its box is gold while it differs from the arena's
  function input(k, orig, make, type) {
    const i = el("input", "aein" + (pend.has(k) ? " ch" : "")); i.type = type || "text"; i.dataset.keep = "ae:" + k; i.disabled = !can || busy;
    i.value = pend.has(k) ? pend.get(k).shown : orig;
    i.addEventListener("change", () => { const v = i.value.trim(); if (String(v) === String(orig)) pend.delete(k); else { const c = make(v); if (c) pend.set(k, Object.assign(c, { shown: v })); } ArenasView.redraw(); });
    return i;
  }
  function pick(k, orig, options, make) { // options: [value, label]
    const s = el("select", "aein" + (pend.has(k) ? " ch" : "")); s.dataset.keep = "ae:" + k; s.disabled = !can || busy;
    const cur = pend.has(k) ? pend.get(k).shown : orig;
    options.forEach(([v, l]) => { const o = el("option", null, l); o.value = v; o.selected = String(v) === String(cur); s.appendChild(o); });
    s.addEventListener("change", () => { if (String(s.value) === String(orig)) pend.delete(k); else pend.set(k, Object.assign(make(s.value), { shown: s.value })); ArenasView.redraw(); });
    return s;
  }
  const onOff = (k, orig, make) => pick(k, orig ? "on" : "off", [["on", "On"], ["off", "Off"]], (v) => make(v === "on"));
  const whole = (v) => /^-?\d+$/.test(v) ? Number(v) : null;
  function sect(name, right) { const s = el("div", "arsect aesect"); s.appendChild(el("span", null, name)); if (right) s.appendChild(right); return s; }
  function grid(...kids) { const g = el("div", "aetwo"); kids.forEach((k) => g.appendChild(k)); return g; }
  function line(text, ...right) { const r = el("div", "aeline"); r.appendChild(el("span", "nm", text)); const d = el("span", "d"); right.forEach((x) => x && d.appendChild(x)); r.appendChild(d); return r; }

  // ---------------------------------------------------------------- a spot picked on the map (D899, R4)
  // x and z from a press on the map; the height typed, and the facing (a camera's pitch too)
  async function pickSpot(sel, pd, title, start, done) {
    const at = await ArenasView.pick(title);
    if (!at) { ArenasView.redraw(); return; }
    const a = pd.arena, y0 = start && start.y !== undefined ? Math.floor(start.y) : a.box ? Math.round((a.box.minY + a.box.maxY) / 2) : 64;
    spot = { title, x: at.x, z: at.z, y: y0, yaw: start ? start.yaw : 180, pitch: start ? start.pitch : 0, camera: title.startsWith("camera"), name: "", done };
    ArenasView.mark({ x: at.x + 0.5, z: at.z + 0.5 }); ArenasView.redraw();
  }
  function spotCard() {
    const c = el("div", "aespot"), t = el("div", "aeline"); t.appendChild(el("b", null, "The " + spot.title)); t.appendChild(el("span", "mono mu d", "x " + spot.x + " · z " + spot.z)); c.appendChild(t);
    const y = el("input", "aein ch"); y.type = "number"; y.value = spot.y; y.dataset.keep = "ae:spoty"; y.addEventListener("change", () => { spot.y = Number(y.value); });
    const f = el("select", "aein"); f.dataset.keep = "ae:spotf"; FACING.forEach(([l, v]) => { const o = el("option", null, l); o.value = v; o.selected = Math.round(spot.yaw) === v; f.appendChild(o); });
    f.addEventListener("change", () => { spot.yaw = Number(f.value); });
    const g = grid(field("Height y", y), field("Facing", f)); c.appendChild(g);
    if (spot.camera) {
      const p = el("select", "aein"); [["Level", 0], ["Down a little", 20], ["Down", 45], ["Straight down", 90], ["Up a little", -20]].forEach(([l, v]) => { const o = el("option", null, l); o.value = v; p.appendChild(o); });
      p.addEventListener("change", () => { spot.pitch = Number(p.value); });
      const n = el("input", "aein"); n.type = "text"; n.maxLength = 24; n.placeholder = "numbered when empty"; n.addEventListener("change", () => { spot.name = n.value.trim(); });
      c.appendChild(grid(field("Looks", p), field("Name", n)));
    }
    const keys = el("div", "aekeys");
    keys.appendChild(key("SAVE", "pri", () => { const s = spot; spot = null; ArenasView.mark(null); s.done({ x: s.x + 0.5, y: s.y, z: s.z + 0.5, yaw: s.yaw, pitch: s.pitch }, s.name); }, "ae:spotsave"));
    keys.appendChild(key("CANCEL", "", () => { spot = null; ArenasView.mark(null); ArenasView.redraw(); }));
    c.appendChild(keys);
    return c;
  }
  function spotRow(sel, pd, label, title, cur, change) { // PICK ON MAP, and CLEAR for a spot that is set
    return line(label + ": " + loc(cur), key("PICK ON MAP", "", () => pickSpot(sel, pd, title, cur, (sp) => now1(sel, pd, change(sp))), "ae:pick:" + title),
      cur ? sure("CLEAR", "dg", "clear:" + title, () => now1(sel, pd, change(null))) : null);
  }

  // ---------------------------------------------------------------- the pages
  function page(name, pd, sel) {
    const a = pd.arena, k0 = sel.server + "|" + sel.dim + "|" + sel.id, box = el("div", "aepage");
    if (forKey !== k0) { forKey = k0; pend.clear(); note = null; spot = null; sel2 = { pin: -1, point: -1 }; armed = null; sch.edit = 0; sch.time = ""; sch.days = new Set(); sch.len = ""; sch.rep = false; } // nothing armed or half typed follows to another arena (audit)
    can = admin() && !!pd.ctl;
    if (note) { const n = el("div", note.stale ? "aestale" : note.ok ? "okm aenote" : "err aenote", note.text); n.addEventListener("click", () => { note = null; ArenasView.redraw(); }); box.appendChild(n); }
    if (!admin()) box.appendChild(line("Changing an arena is for Admins and Owners.", el("span", "rk ADMIN", "Admin")));
    else if (!pd.ctl) box.appendChild(el("div", "note", "Read only: this server needs Region Guard 0.11.0 and BSP-Core 1.31.0."));
    if (spot) { box.appendChild(spotCard()); return box; }
    const b = a.battle || {}, p = a.podium || {}, sk = a.sky || {}, t = a.terrain || {}, r = a.raid;
    if (name === "MODE") {
      const raid = a.mode === "extraction";
      box.appendChild(line(raid ? "An extraction arena: raids." : "A PvP arena: battles.", sure(raid ? "MAKE IT PvP" : "MAKE IT EXTRACTION", "", "mode", () => now1(sel, pd, { what: "mode", extraction: !raid }))));
      box.appendChild(el("div", "note", "Not while a battle or raid is on."));
    } else if (name === "BATTLE") {
      box.appendChild(grid(field("Login time, seconds", input("login", b.loginSeconds, (v) => whole(v) === null ? null : { what: "login_time", seconds: whole(v) }, "number")),
        field("Shape", pick("shape", a.shape, [["box", "Box"], ["circle", "Circle"], ["hexagon", "Hexagon"]], (v) => ({ what: "shape", shape: v })))));
      if (a.box) {
        const h = (bot, top) => ({ what: "height", bottom: bot, top });
        const cur = () => pend.get("height") || { bottom: a.box.minY, top: a.box.maxY };
        const bi = input("height:b", a.box.minY, () => null, "number"), ti = input("height:t", a.box.maxY, () => null, "number");
        const both = () => { const bo = whole(bi.value.trim()), to = whole(ti.value.trim()); if (bo === null || to === null) return; if (bo === a.box.minY && to === a.box.maxY) pend.delete("height"); else pend.set("height", h(bo, to)); ArenasView.redraw(); };
        bi.value = cur().bottom; ti.value = cur().top; [bi, ti].forEach((i) => { i.className = "aein" + (pend.has("height") ? " ch" : ""); i.addEventListener("change", both); });
        box.appendChild(grid(field("Bottom", bi), field("Top", ti)));
      }
      box.appendChild(grid(field("PvP between battles", onOff("pvp", b.pvp, (on) => ({ what: "pvp", on }))), field("Combat log kills", onOff("clog", b.combatLog, (on) => ({ what: "combat_log", on })))));
      box.appendChild(spotRow(sel, pd, "Exit spot", "exit spot", b.exit, (sp) => ({ what: "exit", spot: sp })));
      box.appendChild(el("div", "note", "The battle's length is given when it starts. Shape and height cannot change while a battle runs."));
    } else if (name === "EXTRACT" && r) {
      const rs = (setting, value, shown) => ({ what: "raid", setting, value, shown });
      box.appendChild(grid(field("Fewest raiders", input("r:min", r.min, (v) => rs("min", v), "number")), field("Most raiders", input("r:max", r.max, (v) => rs("max", v), "number"))));
      box.appendChild(grid(field("Auto start", onOff("r:auto", r.autoStart, (on) => rs("auto", on))), field("Every, minutes", input("r:every", Math.round(r.everySeconds / 60), (v) => whole(v) === null ? null : rs("every", mmss(whole(v) * 60)), "number"))));
      box.appendChild(grid(field("Regrow after a raid", onOff("r:regrow", r.regrow, (on) => rs("regrow", on))), field("Spread, blocks", input("r:spread", r.spread, (v) => rs("spread", v), "number"))));
      box.appendChild(grid(field("Exits open after, seconds", input("r:open", r.openAfter, (v) => whole(v) === null ? null : rs("open-after", mmss(whole(v))), "number")),
        field("They open", pick("r:mode", r.openAtRandom ? "random" : "all", [["all", "All at once"], ["random", "One by one at random"]], (v) => rs("open-mode", v)))));
      box.appendChild(el("div", "note", "The raid points are on the PLAN page."));
    } else if (name === "PODIUM") {
      [["1st", p.first], ["2nd", p.second], ["3rd", p.third]].forEach(([l, cur], i) => box.appendChild(spotRow(sel, pd, l, "podium spot " + (i + 1), cur, (sp) => ({ what: "podium", place: i + 1, spot: sp }))));
      box.appendChild(field("Winners' line", pick("announce", p.announce, [["off", "Off"], ["server", "To the server"], ["network", "To the network"]], (v) => ({ what: "announce", announce: v }))));
      box.appendChild(sect("SKY TIMER"));
      const sky = (setting) => ({ what: "sky", setting });
      box.appendChild(grid(field("Shown", onOff("sky:on", sk.on, (on) => sky(on ? "on" : "off"))), field("Style", pick("sky:style", sk.style, ["blocky", "neon", "scoreboard", "minimal"].map((s) => [s, s]), (v) => sky("style " + v)))));
      box.appendChild(grid(field("Blocks above", input("sky:h", sk.height, (v) => whole(v) === null ? null : sky("height " + v), "number")), field("Size", input("sky:size", sk.size, (v) => isFinite(Number(v)) && v !== "" ? sky("size " + v) : null, "number"))));
      const off = (e, s) => (whole(e) === null || whole(s) === null ? null : sky("offset " + e + " " + s));
      box.appendChild(grid(field("East", input("sky:e", sk.east, (v) => off(v, pend.has("sky:s") ? pend.get("sky:s").shown : sk.south), "number")), field("South", input("sky:s", sk.south, (v) => off(pend.has("sky:e") ? pend.get("sky:e").shown : sk.east, v), "number"))));
    } else if (name === "CAMERAS") {
      (a.cameras || []).forEach((c, i) => box.appendChild(line((i + 1) + ".", input("cam:" + i, c.name, (v) => v ? { what: "camera_rename", number: i + 1, name: v } : null),
        sure("DELETE", "dg", "cam:" + i, () => now1(sel, pd, { what: "camera_delete", number: i + 1 })))));
      box.appendChild(key("+ CAMERA", "pri", () => pickSpot(sel, pd, "camera's spot", null, (sp, nm) => now1(sel, pd, Object.assign({ what: "camera_add", spot: sp }, nm ? { name: nm } : {}))), "ae:camadd"));
      box.appendChild(el("div", "note", "Up to 8. Arena Viewers and viewing signs are placed and linked in game."));
    } else if (name === "INSURE") {
      (a.insurance || []).forEach((tr, i) => {
        const ts = (f) => (v) => v === "" ? null : { what: "tier_set", number: i + 1, field: f, value: v };
        box.appendChild(sect("TIER " + (i + 1), sure("DELETE", "dg", "tier:" + i, () => now1(sel, pd, { what: "tier_delete", number: i + 1 }))));
        box.appendChild(grid(field("Name", input("t:" + i + ":n", tr.name, ts("name"))), field("Chance for each stack, %", input("t:" + i + ":p", tr.percent, ts("percent"), "number"))));
        box.appendChild(grid(field("Price", input("t:" + i + ":c", tr.price, ts("price"), "number")), field("Paid in", pick("t:" + i + ":u", tr.coins ? "coins" : "pieces", [["pieces", "Pieces"], ["coins", "Coins"]], ts("currency")))));
      });
      box.appendChild(key("+ TIER", "pri", () => now1(sel, pd, { what: "tier_add" }), "ae:tieradd"));
      box.appendChild(el("div", "note", "Deleting a tier pays back the cover bought in it. Insurance Stands are placed and linked in game."));
    } else if (name === "TERRAIN") {
      box.appendChild(sect("PROFILES THIS ARENA GROWS"));
      (pd.profiles || []).forEach((pf) => { const on = (t.profiles || []).includes(pf.id);
        box.appendChild(line(pf.name, key(on ? "✓ USED" : "USE", on ? "on" : "", () => now1(sel, pd, { what: "profile_use", profile: pf.id, on: !on }), "ae:use:" + pf.id))); });
      if (!(pd.profiles || []).length) box.appendChild(el("div", "note", "This server has no terrain profile yet: make one below."));
      box.appendChild(field("The next one is picked", pick("random", t.random ? "random" : "turn", [["turn", "In turn"], ["random", "At random"]], (v) => ({ what: "profiles_random", random: v === "random" }))));
      const prof = el("select", "aein"); prof.dataset.keep = "ae:regrowfrom"; [["", "The next profile"]].concat((t.profiles || []).map((id) => [id, id])).forEach(([v, l]) => { const o = el("option", null, l); o.value = v; prof.appendChild(o); });
      const keys = el("div", "aekeys");
      keys.appendChild(sure("REROLL", "", "reroll", () => now1(sel, pd, { what: "reroll" })));
      keys.appendChild(sure("REGENERATE", "dg", "regrow", async () => { const r2 = await post("/api/arenas/regrow", Object.assign({ profile: prof.value }, sel)); if (r2) ArenasView.reload(); ArenasView.redraw(); }));
      box.appendChild(field("Regenerate from", prof)); box.appendChild(keys);
      box.appendChild(shared(pd, sel));
    } else if (name === "PLAN") {
      box.appendChild(plan(a, pd, sel));
    } else if (name === "SCHEDULE" && a.schedule) {
      box.appendChild(schedule(a, pd, sel));
    }
    if (pend.size) {
      const bar = el("div", "aesave"); bar.appendChild(el("span", "chg grow", pend.size + (pend.size === 1 ? " change" : " changes") + " not saved"));
      bar.appendChild(key("UNDO", "", () => { pend.clear(); ArenasView.redraw(); }, "ae:undo"));
      bar.appendChild(key("SAVE", "pri", () => send(sel, pd, [...pend.values()].map((c) => { const o = Object.assign({}, c); delete o.shown; return o; })), "ae:save"));
      box.appendChild(bar);
    }
    return box;
  }

  // the planner (D900, R3): pins and raid points, placed by a press on the map; a chosen one's card
  function plan(a, pd, sel) {
    const box = el("div", "aeplan"), keys = el("div", "aekeys"), raid = a.mode === "extraction";
    const need = sel.server + "|" + sel.dim;
    if (choicesFor !== need) { choicesFor = need; choices = null; call("/api/arenas/choices", { server: sel.server, dim: sel.dim }).then((r) => { if (choicesFor === need) { choices = r.ok ? r : { structures: [], bosses: [], mobs: [] }; ArenasView.redraw(); } }); }
    const what = el("select", "aein"); what.dataset.keep = "ae:structure"; ((choices && choices.structures) || []).forEach((s) => { const o = el("option", null, String(s).replace(/^minecraft:/, "")); o.value = s; what.appendChild(o); });
    box.appendChild(field("Structure for a new pin", what));
    keys.appendChild(key("+ PIN", "pri", () => pickSpot0(sel, "place for the pin", (at) => now1(sel, pd, { what: "pin_add", structure: what.value, x: at.x, z: at.z })), "ae:pinadd"));
    if (raid) [["chest", "+ EXTRACT"], ["gateway", "+ GATEWAY"], ["door", "+ SECRET DOOR"]].forEach(([k, l]) => keys.appendChild(key(l, "", () => pickSpot0(sel, "place for the " + (k === "chest" ? "Extraction Chest" : k === "gateway" ? "gateway" : "secret door"),
      (at) => now1(sel, pd, { what: "point_add", kind: k, x: at.x, z: at.z, place: k === "door" ? "any" : "" })), "ae:pt:" + k)));
    box.appendChild(keys);
    box.appendChild(el("div", "note", "Pick what to add, then press the map where it goes. Each is placed at the next growth."));
    (a.pins || []).forEach((pn, i) => {
      const open = sel2.pin === i, head = line((i + 1) + ". " + String(pn.structure).replace(/^minecraft:/, "") + " · " + pn.x + ", " + pn.z, key(open ? "CLOSE" : "EDIT", open ? "on" : "", () => { sel2.pin = open ? -1 : i; ArenasView.redraw(); }, "ae:pin:" + i));
      box.appendChild(head);
      if (!open) return;
      const pe = (edit) => (v) => ({ what: "pin_edit", index: i, edit, value: v });
      const card = el("div", "aecard");
      card.appendChild(grid(field("Turn", pick("p:" + i + ":turn", pn.turn, [[-1, "Random"], [0, "As built"], [1, "Quarter turn"], [2, "Half turn"], [3, "Three quarters"]], pe("turn"))),
        field("Loot tier", pick("p:" + i + ":tier", pn.tier, (pd.lootTiers || []).map((lt) => [lt.key, lt.name]).concat((pd.lootTiers || []).some((lt) => lt.key === pn.tier) ? [] : [[pn.tier, pn.tier]]), pe("tier")))));
      card.appendChild(field("Only in profile", pick("p:" + i + ":only", (pn.profiles || [])[0] || "", [["", "Every profile"]].concat((pd.profiles || []).map((pf) => [pf.id, pf.name])), pe("only"))));
      const ck = el("div", "aekeys");
      ck.appendChild(key("MOVE ON MAP", "", () => pickSpot0(sel, "new place for pin " + (i + 1), (at) => now1(sel, pd, { what: "pin_edit", index: i, edit: "move", value: at.x + " " + at.z })), "ae:pinmove"));
      ck.appendChild(sure("DELETE", "dg", "pin:" + i, () => { sel2.pin = -1; now1(sel, pd, { what: "pin_edit", index: i, edit: "del", value: "" }); })); card.appendChild(ck);
      card.appendChild(sect("GUARDS"));
      (pn.guards || []).forEach((g, j) => card.appendChild(line(String(g.id).replace(/^.*:/, "") + " (" + g.kind + ") ×", input("g:" + i + ":" + j, g.count, (v) => whole(v) === null ? null : { what: "guards", pin: i, edit: "count", value: j + " " + v }, "number"),
        sure("×", "dg", "g:" + i + ":" + j, () => now1(sel, pd, { what: "guards", pin: i, edit: "del", value: String(j) })))));
      const gp = el("select", "aein"); gp.dataset.keep = "ae:guard"; ((choices && choices.bosses) || []).map((x) => ["boss " + x, "boss: " + String(x).replace(/^.*:/, "")]).concat(((choices && choices.mobs) || []).map((x) => ["mob " + x, "mob: " + String(x).replace(/^.*:/, "")]))
        .forEach(([v, l]) => { const o = el("option", null, l); o.value = v; gp.appendChild(o); });
      card.appendChild(line("", gp, key("+ GUARD", "", () => { if (gp.value) now1(sel, pd, { what: "guards", pin: i, edit: "add", value: gp.value }); }, "ae:guardadd")));
      box.appendChild(card);
    });
    ((a.raid && a.raid.points) || []).forEach((pt, i) => {
      const nm = (i + 1) + ". " + (pt.kind === "chest" ? "Extraction Chest" : pt.kind === "gateway" ? "Gateway" : "Secret door") + " · " + pt.x + ", " + pt.z;
      const row = line(nm, pt.kind === "door" ? pick("pt:" + i, pt.place || "any", ["any", "cave", "structure", "hill"].map((x) => [x, x]), (v) => ({ what: "point_place", number: i + 1, place: v })) : null,
        key("MOVE", "", () => pickSpot0(sel, "new place for point " + (i + 1), (at) => now1(sel, pd, { what: "point_move", number: i + 1, x: at.x, z: at.z })), "ae:ptmove:" + i),
        sure("DELETE", "dg", "pt:" + i, () => now1(sel, pd, { what: "point_delete", number: i + 1 })));
      if (!pt.fits) { row.classList.add("bad"); row.title = pt.why || "It did not fit at the last growth."; }
      box.appendChild(row);
      if (!pt.fits) box.appendChild(el("div", "wderr aewhy", pt.why || "It did not fit at the last growth."));
    });
    return box;
  }
  async function pickSpot0(sel, title, done) { const at = await ArenasView.pick(title); ArenasView.redraw(); if (at) done(at); } // a column: x and z alone

  // ---------------------------------------------------------------- SCHEDULE (SU-192; D908, D909, R5)
  // the week with each start as a block, the start times as a list, REPEAT (a start every 15, 30 or 60 minutes between
  // two times on chosen days) and who is told; every time is in the network's zone
  const DAYS = ["mon", "tue", "wed", "thu", "fri", "sat", "sun"], DAY = { mon: "Mon", tue: "Tue", wed: "Wed", thu: "Thu", fri: "Fri", sat: "Sat", sun: "Sun" };
  const sch = { edit: 0, time: "", days: new Set(), len: "", rep: false, every: 30, from: "18:00", until: "21:30", rdays: new Set() };
  const mins = (t) => { const m = /^(\d\d):(\d\d)$/.exec(t || ""); return m ? Number(m[1]) * 60 + Number(m[2]) : -1; };
  const hhmm = (m) => String(Math.floor(m / 60)).padStart(2, "0") + ":" + String(m % 60).padStart(2, "0");
  function daysWords(d) {
    if (!d || !d.length || d.length === 7) return "every day";
    const idx = d.map((x) => DAYS.indexOf(x)).sort((p, q) => p - q), run = idx.every((v, i) => i === 0 || v === idx[i - 1] + 1);
    return run && idx.length > 2 ? DAY[DAYS[idx[0]]] + " to " + DAY[DAYS[idx[idx.length - 1]]] : idx.map((i) => DAY[DAYS[i]]).join(", ");
  }
  function repeatTimes() { // the starts REPEAT would add
    const f = mins(sch.from), u = mins(sch.until), out = [];
    if (f < 0 || u < f) return out;
    for (let m = f; m <= u && out.length < 200; m += sch.every) out.push(hhmm(m));
    return out;
  }
  function dayChips(set) {
    const row = el("div", "aedays");
    DAYS.forEach((d) => { const b = el("button", "aeday" + (set.has(d) ? " on" : ""), DAY[d].slice(0, 2)); b.type = "button"; b.disabled = !can || busy; b.dataset.keep = "ae:day:" + d + (set === sch.rdays ? "r" : "");
      b.addEventListener("click", () => { if (set.has(d)) set.delete(d); else set.add(d); ArenasView.redraw(); }); row.appendChild(b); });
    return row;
  }
  function timeBox(k, get, put) {
    const i = el("input", "aein"); i.type = "time"; i.value = get(); i.dataset.keep = "ae:" + k; i.disabled = !can || busy;
    i.addEventListener("change", () => { put(i.value); ArenasView.redraw(); }); return i;
  }
  function schedule(a, pd, sel) {
    const sc = a.schedule, times = sc.times || [], wrap = el("div", "aesched");
    // the week
    const left = el("div", "aeweek"), head = el("div", "arboxhead");
    head.appendChild(el("span", "arsect grow", "THIS WEEK")); head.appendChild(el("span", "arzone", sc.zone)); head.appendChild(el("span", "mono mu arsmall", times.length + " of 200 start times"));
    left.appendChild(head);
    const preview = sch.rep ? repeatTimes().map((t) => ({ time: t, days: [...sch.rdays], add: true })) : [];
    const all = times.map((t, i) => Object.assign({ n: i + 1 }, t)).concat(preview), ms = all.map((t) => mins(t.time)).filter((m) => m >= 0);
    if (!ms.length) left.appendChild(el("div", "note arpad", "No start time is set: this arena starts only when staff start it" + (a.mode === "extraction" ? ", or by its own auto start." : ".")));
    else {
      const h0 = Math.floor(Math.min(...ms) / 60), h1 = Math.floor(Math.max(...ms) / 60), g = el("div", "aewk");
      g.appendChild(el("div", "h")); DAYS.forEach((d) => g.appendChild(el("div", "h", DAY[d])));
      for (let h = h0; h <= h1; h++) {
        g.appendChild(el("div", "hr", String(h).padStart(2, "0") + ":00"));
        DAYS.forEach((d) => {
          const cell = el("div", "cell");
          all.filter((t) => Math.floor(mins(t.time) / 60) === h && (!t.days || !t.days.length || t.days.includes(d))).forEach((t) => {
            const blk = el("div", "blk" + (t.add ? " new" : a.mode === "extraction" ? " e" : " p") + (sch.edit === t.n ? " on" : ""), t.time); blk.title = t.time + (t.lengthSeconds ? " · " + Math.round(t.lengthSeconds / 60) + " min" : "");
            blk.style.top = Math.round((mins(t.time) % 60) / 60 * 16) + "px"; cell.appendChild(blk); // inside its own hour's row, however late in the hour
          });
          g.appendChild(cell);
        });
      }
      left.appendChild(g);
    }
    wrap.appendChild(left);
    // the list, the form, REPEAT, who is told
    const right = el("div", "aeschedright");
    right.appendChild(sect("START TIMES"));
    times.forEach((t, i) => right.appendChild(line((i + 1) + ". " + t.time + " · " + daysWords(t.days) + (t.lengthSeconds ? " · " + Math.round(t.lengthSeconds / 60) + " min" : ""),
      key(sch.edit === i + 1 ? "EDITING" : "EDIT", sch.edit === i + 1 ? "on" : "", () => { sch.edit = i + 1; sch.time = t.time; sch.days = new Set(t.days || []); sch.len = t.lengthSeconds ? String(Math.round(t.lengthSeconds / 60)) : ""; ArenasView.redraw(); }, "ae:tedit:" + i),
      sure("DELETE", "dg", "time:" + i, () => { sch.edit = 0; now1(sel, pd, { what: "time_delete", number: i + 1 }); }))));
    const form = el("div", "aecard");
    const len = el("input", "aein"); len.type = "number"; len.min = 0; len.placeholder = "the arena's own"; len.value = sch.len; len.dataset.keep = "ae:tlen"; len.disabled = !can || busy; len.addEventListener("change", () => { sch.len = len.value.trim(); });
    form.appendChild(grid(field(sch.edit ? "Start time " + sch.edit : "A new start time", timeBox("ttime", () => sch.time, (v) => { sch.time = v; })), field("Length, minutes", len)));
    form.appendChild(field("On (none chosen: every day)", dayChips(sch.days)));
    const fk = el("div", "aekeys");
    fk.appendChild(key(sch.edit ? "SAVE TIME" : "+ TIME", "pri", () => {
      if (mins(sch.time) < 0) { note = { ok: false, text: "A start time, please, as 18:30." }; ArenasView.redraw(); return; }
      const c = { what: sch.edit ? "time_edit" : "time_add", time: sch.time, days: DAYS.filter((d) => sch.days.has(d)), length: (whole(sch.len) || 0) * 60 }; if (sch.edit) c.number = sch.edit;
      sch.edit = 0; sch.time = ""; sch.days = new Set(); sch.len = ""; now1(sel, pd, c);
    }, "ae:tsave"));
    if (sch.edit) fk.appendChild(key("CANCEL", "", () => { sch.edit = 0; sch.time = ""; sch.days = new Set(); sch.len = ""; ArenasView.redraw(); }));
    fk.appendChild(key(sch.rep ? "CLOSE REPEAT" : "REPEAT…", sch.rep ? "on" : "", () => { sch.rep = !sch.rep; ArenasView.redraw(); }, "ae:rep"));
    form.appendChild(fk); right.appendChild(form);
    if (sch.rep) {
      const rp = el("div", "aecard aerep"), list = repeatTimes(), total = times.length + list.length;
      const ev = el("select", "aein"); ev.dataset.keep = "ae:revery"; [15, 30, 60].forEach((n) => { const o = el("option", null, "Every " + n + " minutes"); o.value = n; o.selected = sch.every === n; ev.appendChild(o); });
      ev.addEventListener("change", () => { sch.every = Number(ev.value); ArenasView.redraw(); });
      rp.appendChild(sect("REPEAT", el("span", total > 200 ? "wderr" : "argold", "adds " + list.length + (list.length === 1 ? " start time" : " start times") + " (" + total + " of 200)")));
      rp.appendChild(field("How often", ev));
      rp.appendChild(grid(field("From", timeBox("rfrom", () => sch.from, (v) => { sch.from = v; })), field("Until", timeBox("runtil", () => sch.until, (v) => { sch.until = v; }))));
      rp.appendChild(field("On (none chosen: every day)", dayChips(sch.rdays)));
      const add = key("ADD " + list.length + (list.length === 1 ? " TIME" : " TIMES"), "pri", () => { const days = DAYS.filter((d) => sch.rdays.has(d)); sch.rep = false; send(sel, pd, list.map((t) => ({ what: "time_add", time: t, days, length: 0 })), true); }, "ae:repadd");
      add.disabled = add.disabled || !list.length || total > 200; rp.appendChild(add);
      right.appendChild(rp);
    }
    right.appendChild(sect("ANNOUNCE", el("span", "mono mu arsmall", sc.nextStart > 0 ? "next " + ArenasView.when(sc.nextStart) : "no start set")));
    const chips = el("div", "aedays"), warn = new Set(sc.warnings || []);
    const tell = (minutes, atStart) => now1(sel, pd, { what: "warnings", minutes: [30, 10, 5, 1].filter((m) => minutes.has(m)), atStart });
    [30, 10, 5, 1].forEach((m) => { const b = el("button", "aeday wide" + (warn.has(m) ? " on" : ""), m + " min"); b.type = "button"; b.disabled = !can || busy; b.dataset.keep = "ae:warn:" + m;
      b.addEventListener("click", () => { const n = new Set(warn); if (n.has(m)) n.delete(m); else n.add(m); tell(n, !!sc.atStart); }); chips.appendChild(b); });
    const st = el("button", "aeday wide" + (sc.atStart ? " on" : ""), "at the start"); st.type = "button"; st.disabled = !can || busy; st.dataset.keep = "ae:warn:start"; st.addEventListener("click", () => tell(warn, !sc.atStart)); chips.appendChild(st);
    right.appendChild(chips);
    right.appendChild(grid(field("Told to", pick("reach", sc.reach, [["off", "Nobody"], ["server", "The server"], ["network", "The network"]], (v) => ({ what: "reach", reach: v }))),
      field("Fewest players for a scheduled start", input("minp", sc.minPlayers, (v) => whole(v) === null ? null : { what: "min_players", players: whole(v) }, "number"))));
    right.appendChild(el("div", "note", "Times are in " + sc.zone + ", the network's arena time zone. A start with too few players is skipped."));
    wrap.appendChild(right);
    return wrap;
  }

  // this server's terrain profiles and loot tiers (D904)
  function shared(pd, sel) {
    const box = el("div", "aeshared");
    box.appendChild(sect(sel.server.toUpperCase() + "'S TERRAIN PROFILES"));
    box.appendChild(el("div", "note", "These belong to " + sel.server + ": other servers keep their own."));
    const go = async (body) => { const r = await post("/api/arenas/shared", Object.assign({ server: sel.server }, body)); if (r && r.profiles) ArenasView.setShared(r.profiles, r.lootTiers); ArenasView.redraw(); };
    (pd.profiles || []).forEach((pf) => {
      const set = el("input", "aein"); set.type = "text"; set.placeholder = "a setting, as: hills rolling"; set.maxLength = 120; set.dataset.keep = "ae:pset:" + pf.id; set.disabled = !can || busy;
      box.appendChild(line(pf.name, key("COPY", "", () => go({ op: "copy", from: pf.id, name: pf.name + " copy" }), "ae:pcopy:" + pf.id), sure("DELETE", "dg", "prof:" + pf.id, () => go({ op: "delete", profile: pf.id }))));
      box.appendChild(line("", set, key("SET", "", () => { if (set.value.trim()) go({ op: "set", profile: pf.id, setting: set.value.trim() }); }, "ae:psetgo:" + pf.id)));
      box.appendChild(el("div", "mono mu aejson", pf.json));
    });
    const nn = el("input", "aein"); nn.type = "text"; nn.placeholder = "A new profile's name"; nn.maxLength = 32; nn.dataset.keep = "ae:pnew"; nn.disabled = !can || busy;
    box.appendChild(line("", nn, key("+ PROFILE", "pri", () => { if (nn.value.trim()) go({ op: "create", name: nn.value.trim() }); }, "ae:pnewgo")));
    box.appendChild(sect(sel.server.toUpperCase() + "'S LOOT TIERS"));
    (pd.lootTiers || []).forEach((lt) => {
      const nm = el("input", "aein"); nm.type = "text"; nm.value = lt.name; nm.maxLength = 20; nm.dataset.keep = "ae:lt:" + lt.key; nm.disabled = !can || busy;
      nm.addEventListener("change", () => { if (nm.value.trim() && nm.value.trim() !== lt.name) go({ tier: lt.key, edit: "name", value: nm.value.trim() }); });
      const ch = el("select", "aein"); ch.dataset.keep = "ae:ltc:" + lt.key; ch.disabled = !can || busy; [["lootr", "Lootr: each their own"], ["shared", "Shared: fought over"]].forEach(([v, l]) => { const o = el("option", null, l); o.value = v; o.selected = (lt.lootr ? "lootr" : "shared") === v; ch.appendChild(o); });
      ch.addEventListener("change", () => go({ tier: lt.key, edit: "chest", value: ch.value }));
      box.appendChild(grid(field(lt.key, nm), field("Chests", ch)));
      box.appendChild(el("div", "mono mu aejson", (lt.tables || []).join(", ") + " · guards ×" + lt.guardScale));
    });
    return box;
  }

  // ---------------------------------------------------------------- + ARENA (D906): a server, a world, a region
  function changed() { if (pend.size) { pend.clear(); note = { stale: true, text: "Changed in game since you read it: here it is as it is now." }; } }
  return { page, changed, reset() { forKey = ""; } };
})();

// + ARENA on the board (D906): choose the server, then one of its regions; Region Guard makes it an arena, corners kept.
const ArenaMake = (() => {
  let box = null, st = { server: "", page: null, msg: "", ok: true, busy: false };
  const admin = () => typeof me !== "undefined" && me && (me.rank === "ADMIN" || me.rank === "OWNER");
  function close() { if (box) box.remove(); box = null; }
  async function load(server) { st.server = server; st.page = null; st.msg = ""; draw(); const r = await call("/api/regions/server", { server, refresh: true }); if (st.server !== server) return; st.page = r; draw(); }
  function draw() {
    if (!box) return;
    box.textContent = "";
    const head = el("div", "arrow"); head.appendChild(el("b", "grow", "Make a region an arena")); const x = el("button", "wdkey sm ghost", "×"); x.type = "button"; x.addEventListener("click", close); head.appendChild(x); box.appendChild(head);
    const servers = (typeof live !== "undefined" ? live.servers : []).filter((s) => s.arenas && s.arenas.ctl).map((s) => s.server);
    const pick = el("select", "aein"); pick.dataset.keep = "am:server"; const none = el("option", null, "Choose a server…"); none.value = ""; pick.appendChild(none);
    servers.forEach((s) => { const o = el("option", null, s); o.value = s; o.selected = s === st.server; pick.appendChild(o); });
    pick.addEventListener("change", () => { if (pick.value) load(pick.value); }); box.appendChild(pick);
    if (st.msg) box.appendChild(el("div", st.ok ? "okm" : "err", st.msg));
    if (st.server && !st.page) box.appendChild(el("div", "note", "Reading " + st.server + "'s regions…"));
    if (st.page && !st.page.ok) box.appendChild(el("div", "err", st.page.message));
    if (st.page && st.page.ok) {
      const rs = (st.page.regions || []).filter((r) => r.type === "protected" && r.box && !r.shellOf);
      if (!rs.length) box.appendChild(el("div", "note", "No plain region with corners on " + st.server + ": draw one on the map first (WORLDS)."));
      const list = el("div", "amlist"); list.dataset.scroll = "amlist";
      rs.forEach((r) => {
        const row = el("div", "aeline"); row.appendChild(el("span", "nm", (r.name && r.name !== r.id ? r.name + " (" + r.id + ")" : r.id) + " · " + String(r.dim).replace(/^.*:/, "") + " · " + (r.box[3] - r.box[0] + 1) + " × " + (r.box[5] - r.box[2] + 1)));
        const b = el("button", "wdkey sm pri", "MAKE AN ARENA"); b.type = "button"; b.disabled = st.busy || !admin();
        b.addEventListener("click", async () => {
          st.busy = true; draw();
          const a = await call("/api/arenas/make", { server: st.server, dim: r.dim, id: r.id, version: r.version }, true);
          st.busy = false; st.msg = a.message || (a.ok ? "Made." : "It was refused."); st.ok = !!a.ok;
          if (a.ok) { close(); ArenasView.open(st.server, r.dim, r.id); } else draw();
        });
        const d = el("span", "d"); d.appendChild(b); row.appendChild(d); list.appendChild(row);
      });
      box.appendChild(list);
    }
  }
  function open() {
    close(); st = { server: "", page: null, msg: "", ok: true, busy: false };
    box = el("div", "amcard"); document.body.appendChild(box); draw();
  }
  return { open, close };
})();

// SCHEDULE on the board (D910): the network's arena events of the next 7 days, by day; one opens its arena's SCHEDULE page.
const ArenaSchedule = (() => {
  let box = null;
  function close() { if (box) box.remove(); box = null; }
  async function week() {
    close(); box = el("div", "amcard amwide"); document.body.appendChild(box);
    const head = el("div", "arrow"); head.appendChild(el("b", "grow", "The next 7 days")); const x = el("button", "wdkey sm ghost", "×"); x.type = "button"; x.addEventListener("click", close); head.appendChild(x); box.appendChild(head);
    const body = el("div", "amlist"); body.dataset.scroll = "amweek"; body.appendChild(el("div", "note", "Reading…")); box.appendChild(body);
    const r = await call("/api/arenas/upcoming", {});
    if (!box) return;
    body.textContent = "";
    if (!r.ok) { body.appendChild(el("div", "err", r.message)); return; }
    head.insertBefore(el("span", "arzone", r.zone ? "TIMES IN " + r.zone.toUpperCase() : ""), x);
    if (!r.upcoming.length) body.appendChild(el("div", "note", "No arena on the network has a start set in the next 7 days."));
    let day = "";
    r.upcoming.forEach((u) => {
      const d = ArenasView.fmt(u.startMillis, { weekday: "long", day: "numeric", month: "short" });
      if (d !== day) { day = d; body.appendChild(el("div", "arsect amday", d)); }
      const row = el("button", "amrow"); row.type = "button";
      row.appendChild(el("span", "mono t", ArenasView.fmt(u.startMillis, { hour: "2-digit", minute: "2-digit", hourCycle: "h23" })));
      const dot = el("i"); dot.style.background = u.mode === "raid" ? "#7fb2ff" : "#ff6b5c"; row.appendChild(dot);
      row.appendChild(el("b", null, u.arenaName)); row.appendChild(el("span", "mu grow", u.server + " · " + (u.mode === "raid" ? "raid" : "battle"))); row.appendChild(el("span", "mu", "›"));
      row.addEventListener("click", () => { close(); open({ server: u.server, dim: u.dimension, id: u.arenaId }); });
      body.appendChild(row);
    });
  }
  function open(sel) {
    if (!sel) { week(); return; }
    ArenasView.open(sel.server, sel.dim, sel.id, "SCHEDULE");
  }
  return { open, close };
})();

