"use strict";
// The item editor that KITS, RAID KITS and GIVE BACK share (SU-197; D927, D932 to D936; set BS): the item browser (the
// panel's item pictures, searched by English name or id, a chip per creative tab; an item with data keeps it), and a
// contents grid of stacks that takes an item dropped from the browser, moves a stack dragged, sets a count with the wheel
// and takes a stack out on the bin with SURE? REMOVE. On a phone the browser is a search list, tapped to add (D936).
// Without item pictures it is a box for an item id. Each place keeps its own state and decides when a change is saved.
// Text from the network is set with textContent only.

const ItemEdit = (() => {
  const ID = /^[a-z0-9_.-]+:[a-z0-9_./-]+$/;
  const SHOWN = 120, LISTED = 30; // the browser's grid, a phone's list
  const cat = () => typeof Pictures !== "undefined" ? Pictures.ready() : null;
  const clip = (s, n) => s.length > n ? s.slice(0, n) + "…" : s;

  function pic(item, size) {
    const ix = item && typeof Pictures !== "undefined" ? Pictures.indexOf(item, "") : -1;
    const p = ix >= 0 ? Pictures.icon(ix, size) : null;
    if (p) return p;
    const l = el("span", "shletters", String(item || "?").replace(/^.*:/, "").split("_").map((w) => w.charAt(0)).join("").slice(0, 2).toUpperCase());
    l.style.width = l.style.height = size + "px"; return l;
  }
  // a browser entry's own picture (an item with data has its own), else the item's
  function picAt(i, id, size) { const p = typeof Pictures !== "undefined" ? Pictures.icon(i, size) : null; return p || pic(id, size); }
  function name(item) {
    const ix = typeof Pictures !== "undefined" ? Pictures.indexOf(item, "") : -1, c = cat();
    if (c && ix >= 0 && c.items[ix] && c.items[ix].name) return c.items[ix].name;
    const w = String(item || "").replace(/^.*:/, "").replace(/_/g, " ");
    return w.charAt(0).toUpperCase() + w.slice(1);
  }
  function key(text, cls, fn) { const b = el("button", "wdkey" + (cls ? " " + cls : ""), text); b.type = "button"; if (fn) b.addEventListener("click", fn); return b; }
  const state = () => ({ q: "", tab: -1, typed: "" });
  const copy = (list) => (list || []).map((x) => ({ item: x.item, count: x.count, nbt: x.nbt || "" }));

  // ---------------------------------------------------------------- the browser
  // opts: st (from state()), keep (a prefix for the inputs kept through a redraw), add({ item, nbt, name }), say(text),
  // list (a phone's search list), chosen (the item picked, or a function giving it; shown lit), mark (light an item when it is clicked), hint,
// typedHint, typedKey
  function browser(opts) {
    const s = opts.st, list = !!opts.list, c = cat();
    const b = el("div", list ? "ielist" : "shbrowser");
    if (!list) b.appendChild(el("div", "shlab", "ITEMS"));
    if (!c) {
      b.appendChild(el("div", "note", opts.typedHint || "No item pictures yet (an admin's /su icons makes them). Type an item id to add it."));
      const i = el("input", "wdin shin mono"); i.type = "text"; i.value = s.typed; i.placeholder = "minecraft:iron_ingot"; i.dataset.keep = opts.keep + ":typed";
      i.addEventListener("input", () => { s.typed = i.value.trim().toLowerCase(); });
      b.appendChild(i);
      b.appendChild(key(opts.typedKey || "ADD AT THE END", "pri", () => { if (ID.test(s.typed)) opts.add({ item: s.typed, nbt: "", name: name(s.typed) }); else opts.say("An item id is like minecraft:iron_ingot."); }));
      return b;
    }
    const q = el("input", "wdin shin"); q.type = "text"; q.value = s.q; q.placeholder = "Search items or ids"; q.dataset.keep = opts.keep + ":q";
    b.appendChild(q);
    const count = el("div", "mu wdsmall"), grid = el("div", list ? "iereslist" : "shitems");
    if (!list) {
      const tabs = el("div", "wdchips shbtabs");
      [-1, ...c.tabs.map((_, i) => i)].forEach((i) => {
        const t = el("button", "wdchip" + (s.tab === i ? " on" : ""), i < 0 ? "All" : c.tabs[i].name); t.type = "button";
        t.addEventListener("click", () => { s.tab = i; tabs.querySelectorAll(".wdchip").forEach((x) => x.classList.toggle("on", x === t)); fill(); });
        tabs.appendChild(t);
      });
      b.appendChild(tabs);
    }
    b.appendChild(count); b.appendChild(grid);
    // the chosen item lit where it was clicked, without drawing the list again (its scroll is kept)
    const lit = (x) => { if (!opts.mark) return; grid.querySelectorAll(".on").forEach((y) => y.classList.remove("on")); x.classList.add("on"); };
    function fill() {
      grid.textContent = "";
      const t = s.q.trim().toLowerCase();
      if (list && !t) { count.textContent = ""; grid.appendChild(el("div", "note", "Type part of an item's name or id.")); return; }
      let rows = !list && s.tab >= 0 && c.tabs[s.tab] ? c.tabs[s.tab].items.map((i) => [c.items[i], i]) : c.items.map((it, i) => [it, i]);
      if (t) rows = rows.filter(([it]) => it && (String(it.name || "").toLowerCase().includes(t) || it.id.includes(t)));
      const most = list ? LISTED : SHOWN;
      count.textContent = rows.length + (rows.length === 1 ? " item" : " items") + (rows.length > most ? " · the first " + most + " shown" : "");
      rows.slice(0, most).forEach(([it, i]) => {
        if (!it) return;
        const data = { item: it.id, nbt: it.nbt || "", name: it.name || name(it.id) };
        const ch = typeof opts.chosen === "function" ? opts.chosen() : opts.chosen;
        const on = !!ch && ch.item === data.item && (ch.nbt || "") === data.nbt;
        if (list) {
          const r = el("button", "ieres" + (on ? " on" : "")); r.type = "button";
          r.appendChild(picAt(i, it.id, 24));
          const tx = el("span", "tx"); tx.appendChild(el("b", null, data.name)); tx.appendChild(el("span", "mono mu", it.id)); r.appendChild(tx);
          r.appendChild(el("span", "wdkey sm", "+"));
          r.addEventListener("click", () => { lit(r); opts.add(data); });
          grid.appendChild(r);
          return;
        }
        const x = el("button", "shitem" + (on ? " on" : "")); x.type = "button"; x.title = data.name + "\n" + it.id; x.draggable = true;
        x.appendChild(picAt(i, it.id, 32));
        x.addEventListener("dragstart", (e) => { e.dataTransfer.setData("text/plain", "item:" + JSON.stringify({ item: data.item, nbt: data.nbt })); e.dataTransfer.effectAllowed = "copy"; });
        x.addEventListener("click", () => { lit(x); opts.add(data); });
        grid.appendChild(x);
      });
    }
    q.addEventListener("input", () => { s.q = q.value; fill(); });
    fill();
    b.appendChild(el("div", "note", opts.hint || (list ? "Tap an item to add it at the end. An item with data keeps it." : "Drag an item onto the contents, or click it to add it at the end. Items with data keep it.")));
    return b;
  }
  // what was dragged: a stack ("slot:3") or an item from the browser ("item:{...}"); anything else is nothing
  function dropped(e) {
    const d = e.dataTransfer.getData("text/plain");
    if (d.startsWith("slot:")) { const n = Number(d.slice(5)); return Number.isInteger(n) && n >= 0 ? { slot: n } : null; }
    if (d.startsWith("item:")) { try { const x = JSON.parse(d.slice(5)); if (x && typeof x.item === "string" && ID.test(x.item)) return { item: x.item, nbt: typeof x.nbt === "string" ? x.nbt : "" }; } catch (err) { /* not ours */ } }
    return null;
  }

  // ---------------------------------------------------------------- the contents
  // opts: items (the list shown), max, most (the largest count the wheel sets; 64 unless said), small, editing, sel (the
  // stack chosen, or null), select(i), list() (a fresh copy of the list to change), edit(list, sel) (a changed list and the
  // stack to choose), why(i) (a refusal of that stack, or null)
  function grid(opts) {
    const g = el("div", "ktslots" + (opts.small ? " sm" : ""));
    const items = opts.items || [], n = Math.max(opts.max || 36, items.length);
    for (let i = 0; i < n; i++) {
      const it = items[i], why = it && opts.why ? opts.why(i) : null;
      const s = el(opts.editing ? "button" : "span", "ktslot" + (it ? "" : " e") + (opts.editing && opts.sel === i && it ? " sel" : "") + (why ? " bad" : ""));
      if (opts.editing) s.type = "button";
      if (it) {
        s.appendChild(pic(it.item, opts.small ? 18 : 28));
        if (it.count > 1) s.appendChild(el("span", "ktn", String(it.count)));
        s.title = name(it.item) + " × " + it.count + "\n" + it.item + (it.nbt ? "\n" + clip(it.nbt, 300) : "");
        s.setAttribute("aria-label", name(it.item) + " × " + it.count + (why ? ", not saved" : ""));
        if (why) s.title = "Not saved: " + why + "\n" + s.title;
      }
      if (opts.editing) wire(s, i, it, opts);
      g.appendChild(s);
    }
    return g;
  }
  function wire(s, i, it, opts) {
    if (it) {
      s.draggable = true;
      s.addEventListener("dragstart", (e) => { e.dataTransfer.setData("text/plain", "slot:" + i); e.dataTransfer.effectAllowed = "move"; });
      s.addEventListener("click", () => opts.select(opts.sel === i ? null : i));
      s.addEventListener("wheel", (e) => { // the wheel sets the count, as the in-game editor
        e.preventDefault();
        const l = opts.list(), c = l[i]; if (!c) return;
        const most = opts.most || 64, up = e.deltaY < 0;
        if (up && c.count >= most) return; // a larger stack saved in game is never lowered by turning the wheel up
        c.count = Math.max(1, Math.min(most, c.count + (up ? 1 : -1))); opts.edit(l, opts.sel);
      }, { passive: false });
    }
    s.addEventListener("dragover", (e) => { e.preventDefault(); s.classList.add("drop"); });
    s.addEventListener("dragleave", () => s.classList.remove("drop"));
    s.addEventListener("drop", (e) => {
      e.preventDefault(); s.classList.remove("drop");
      const d = dropped(e), l = opts.list(), at = Math.min(i, l.length);
      if (!d) return;
      if ("slot" in d) { const from = d.slot; if (from === at || !l[from]) return; const [x] = l.splice(from, 1); const to = from < at ? at - 1 : at; l.splice(to, 0, x); opts.edit(l, to); }
      else { l.splice(at, 0, { item: d.item, count: 1, nbt: d.nbt }); opts.edit(l, at); }
    });
  }
  // the chosen stack: its name, id, count and data; opts: keep, most (64 unless said), count(v), say(text), icon(row)
  // (MAKE IT THE ICON, or none)
  function chosen(it, opts) {
    const box = el("div", "iesel");
    const row = el("div", "wdtrow ktselrow");
    row.appendChild(pic(it.item, 24)); row.appendChild(el("span", "grow", name(it.item) + " · " + it.item));
    const n = el("input", "wdin shin mono ktcount"); n.type = "number"; n.min = 1; n.max = opts.most || 64; n.value = it.count; n.dataset.keep = opts.keep + ":count";
    n.addEventListener("change", () => { const most = opts.most || 64, v = Math.round(Number(n.value)); if (v >= 1 && v <= most) opts.count(v); else opts.say("A count of 1 to " + most.toLocaleString("en-GB") + ", please."); });
    row.appendChild(el("span", "mu wdsmall", "Count")); row.appendChild(n);
    if (opts.icon) row.appendChild(key("MAKE IT THE ICON", null, () => opts.icon({ item: it.item, nbt: (it.nbt || "").length <= 4096 ? it.nbt || "" : "" })));
    box.appendChild(row);
    if (it.nbt) box.appendChild(el("div", "mono mu wdsmall ktnbt", clip(it.nbt, 400)));
    return box;
  }
  // the bin: SURE? REMOVE within three seconds, for the same stack of the same list (a stack chosen, moved or counted
  // between the presses arms again). opts: st (its armed is kept there), items (the list shown), sel, remove(i), redraw(), tap
  function bin(opts) {
    const sig = JSON.stringify(opts.items || []), a = opts.st.armed, armed = !!a && a.key === "remove" && a.sig === sig && (typeof opts.sel !== "number" || a.from === opts.sel) && Date.now() - a.at < 3000;
    const words = armed ? (opts.tap ? "SURE? TAKE IT OUT: tap again" : "SURE? REMOVE: drop it again, or click here")
      : opts.tap ? "Tap here to take the chosen stack out" : "Drop a stack here to take it out (the stacks after it move up)";
    const b = el("div", "shbin" + (armed ? " hot" : ""), words);
    if (opts.tap) { b.setAttribute("role", "button"); b.tabIndex = 0; }
    const removeAt = (from) => {
      const x = opts.st.armed;
      if (x && x.key === "remove" && x.from === from && x.sig === sig && Date.now() - x.at < 3000) { opts.st.armed = { key: "", at: 0 }; opts.remove(from); return; }
      opts.st.armed = { key: "remove", at: Date.now(), from, sig }; opts.redraw();
      setTimeout(() => { const y = opts.st.armed; if (y && y.key === "remove") { opts.st.armed = { key: "", at: 0 }; opts.redraw(); } }, 3100);
    };
    b.addEventListener("dragover", (e) => { e.preventDefault(); b.classList.add("hot"); });
    b.addEventListener("dragleave", () => { if (!armed) b.classList.remove("hot"); });
    b.addEventListener("drop", (e) => { e.preventDefault(); const d = dropped(e); if (d && "slot" in d) removeAt(d.slot); });
    const go = () => { if (typeof opts.sel === "number") removeAt(opts.sel); else if (armed && typeof a.from === "number") removeAt(a.from); }; // the chosen stack first
    b.addEventListener("click", go);
    b.addEventListener("keydown", (e) => { if (e.key === "Enter" || e.key === " ") { e.preventDefault(); go(); } });
    return b;
  }
  return { pic, name, state, copy, browser, grid, chosen, bin, dropped, isId: (s) => ID.test(s) };
})();
