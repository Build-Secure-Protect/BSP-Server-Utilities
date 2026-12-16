"use strict";
(async () => {
  // "Trust this device for 30 days" (D996): unticked each time; ticked, it says when the login would end. Set up before
  // anything is awaited, so a box ticked while the page waits for /api/whoami is never quietly unticked (audit).
  const plainNote = $("trustnote").textContent;
  $("trust").checked = false;
  $("trust").addEventListener("change", () => {
    const until = new Date(Date.now() + 30 * 86400000).toLocaleDateString([], { day: "numeric", month: "short" });
    $("trustnote").textContent = $("trust").checked ? "You'll be asked again on " + until + ". Log out, or forget it on the More tab, to end it sooner." : plainNote;
  });
  try { $("who").textContent = (await api("/api/whoami")).email; } catch (e) { $("who").textContent = "?"; }
  $("password").focus();
  $("form").addEventListener("submit", async (ev) => {
    ev.preventDefault();
    $("go").disabled = true;
    try {
      const r = await api("/api/login", { password: $("password").value, code: $("code").value, trust: $("trust").checked });
      if (r.ok) { location.href = "/"; return; }
      if (r.enrol) { location.href = "/setup#enrol:" + r.enrol; return; }
      say("err", r.message);
      $("code").value = "";
      if (r.outcome === "WRONG") $("password").select();
    } catch (e) {
      if (e.kind === "out") return;
      say("err", failText(e) + (e.kind === "timeout" ? "" : " Try again."));
    } finally {
      $("go").disabled = false;
    }
  });
})();
