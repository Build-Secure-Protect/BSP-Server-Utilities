# BSP staff web panel: changelog

## [0.19.2] - 2026-12-21

The item picker for the JEI and EMI items (SU-259; D1079, D1082 to D1085; audited before release). Works with any export; the labels and the new tab come with BSP-Server Utilities 0.35.0's `/su icons`.

### Added
- The picker shows each item's tooltip lines: in a game-style box under a mouse pointer or keyboard focus (not on a tap; Escape closes it), and under the chosen item. The Add key names the variant: "Add 1 Enchanted Book (Sharpness V)", and wraps when it is long.
- The search reads the tooltip lines as well as the name and id, word by word, and a number 1 to 10 also matches its Roman numeral: "sharpness 5" finds Sharpness V, "@mekanism water" a filled tank.
- An item whose data the export had to leave out is shown faded and cannot be added ("Can't be added with its data"), instead of being given as the bare item; a key chooses the plain one instead.

### Changed
- Item data up to 65,536 characters can be added (it was 8,192), the most the game servers take; that one request may be up to 256 KB. Longer data is refused with its own message instead of "Not an item id".
- The search box and the tabs say how many items there are, with thousands separated.

## [0.19.1] - 2026-12-19

The MODS tab on servers that never had an update (SU-257). Found on the network: every server was left out of the plan with "Its /mods could not be listed: Pterodactyl answered 500 … There was an error while communicating with the machine running this server".

### Fixed
- **A server with no `mods-old` or `mods-new` folder yet** (every server before its first update) was left out of the plan, so no + ADD and nothing to apply. The panel listed those folders to choose a free name for the day's backup folder and took "not found" to be a 404, but the network's Wings answers a missing folder with **500** (its log: `openat2 mods-old: file does not exist`). Now a folder is listed only once its parent shows it exists, from the server's main folder down, so a missing one is empty however Wings answers. The same for UNDO's check of what it puts back.
- **Folders are made one level at a time, in their parent** (`mods-old`, then `mods-old/<date>`; the request now names the parent as its root): the panel never relies on Wings making parents. A folder whose create answered an error but which is there afterwards counts as made.
- **The tile names the folder that failed:** "Its /mods could not be listed" only for `/mods`; "Its /mods-old or /mods-new could not be listed" for those.
- **When no server can be planned**, the plan says "No server could be planned: each one's tile says why." instead of "Nothing to change: the batch's mods are on no server yet (+ ADD puts one on)."
- The stand-in Pterodactyl (tests and `--demo`) answers a missing folder with 500 as the network's Wings does, answers a move whose jar is missing with success as Wings does, and makes one folder level at a time (stricter than Wings), so every MODS test runs against that.

### Fixed after an audit of the whole MODS path against Pterodactyl's and Wings' own code (Wings 1.13.4 or 1.13.5 on the nodes, Pterodactyl 1.15.1)
- **Plans are quicker:** each server is asked on its own thread (four at a time), its main folder is listed once, and the list of servers is kept 10 s. One after another through Cloudflare a plan took 10 to 20 s, past the page's 20 s limit. A server whose part takes over 45 s is left out with that reason instead of holding the plan.
- **Pterodactyl's request limit** (256 a minute per user by default) is kept under: requests are paced (a burst of 60, then 200 a minute), so a long APPLY slows down instead of meeting 429s halfway.
- **The authenticator code is checked first** on SURE? APPLY and SURE? UNDO, before the plan is read again: a code read late in its 30 s no longer expires while a plan runs, nor counts as a wrong code.
- **A passing error no longer stops a batch:** after a timeout, a 429 or a 5xx a step is tried again (after 1 s, then 3 s): a folder, an upload into the batch's own folder, and a move whose jar is still where it was are safe to repeat. Putting a server back is tried again the same way.
- **What is where is checked after a server's moves:** Wings answers a move whose jar is missing with success, so each moved jar must be at its new place and gone from its old one; if not, the server is put back and the batch says which jar.
- **START is tried again** (up to 5 times, 3 s apart, then "start it on Pterodactyl"), as STOP already was: one failed call no longer leaves a server offline.
- **Offline must hold past Pterodactyl's 20 s state cache** (21 s of offline readings) before a server's files change, and a server that was off is watched through the countdown: a stale "offline" from the cache, or a restart passing through offline, never opens /mods while Forge may be starting.
- **A server starting or stopping is left out of the plan** ("It is starting right now: plan again once it is running or off").
- **Jars the panel put in /mods are known** to the next plan without downloading them (until a server restarts, its mod list still names the old jar: the next plan read every new jar again, and past 30 refused).
- **A download that stalls** (no byte for 60 s) is cut, so a plan never hangs on a dropped link.
- **Left-out servers are said:** the plan's summary counts BSP servers left out ("… will not change: see their tiles"), so APPLY to six of seven is never silent. The reason on a left-out tile is shown at full strength and long texts wrap inside the tile.
- **"Nothing to change"** says "+ ADD puts one on" only when there is an + ADD; otherwise "the batch's jars are already in place".
- **CLIENT or "?":** when the trusted setup cannot be read, or no network-wide TRUST MY SETUP was ever taken, each jar shows "?" (the reason on hover and in the jar's panel), never "server"; the console says why once. One odd entry in the setup no longer empties the list.
- **A plan that could not be made** shows its message, never an empty plan.
- **A link** to a folder or a jar is matched by name; a bad path is refused before anything is sent.
- **The newer `serv_…` server ids** Pterodactyl can be set to give are accepted, so such servers are not silently skipped.

## [0.19.0] - 2026-12-17

The ACCESS page (SU-253 to SU-256; VA-SU1, D1066 to D1077, set CI): network maintenance, the network whitelist and its allow list from BSP-Velocity Additions 0.4.0, on More › Access, with a gold line above every tab while either is on. Only the panel changes: BSP-Server Utilities stays 0.34.0, and the game servers need nothing. Setup: `docs/STAFF_PANEL_SETUP.md` part 16.

### Added
- **The link to the proxy** (SU-253; D1071, D1074):
  - **Its state** from the proxy's state channel `bsp_velocity_additions:access_state` (a second Redis subscription beside `bsp_su:<channel>:web`, reconnecting the same way) and its state key of the same name, read when that subscription is made or made again and once a minute. Version 1 only; text bounded and without control characters; a key read never replaces a newer state, and the channel is taken in the order it comes.
  - **Reporting** while the newest state was heard less than 180 s ago (the key's own expiry). A key read counts at the time the proxy wrote it, held within the last 180 s (a proxy clock running ahead counts as now, which can hold "reporting" up to 3 minutes longer).
  - **Commands** on `bsp_velocity_additions:access`, each with its own id (`p-` and 16 hex digits) and `by` set to the staff name; the panel waits up to 5 s for the state that answers that id. Refused before sending: a kind the proxy does not know, minutes outside 0 to 7 days, no name for `allow_add` and `allow_remove`, and anything but `state` while the proxy is not reporting. `by` and names are cut as the proxy cuts them (32 and 36 characters, no control characters).
  - **Signed** with the panel's signing key (D1071): two fields the proxy ignores today, `at` and `sig` (Ed25519 over the channel's name, `v1`, id, kind, minutes, name, by and at, one a line). BSP-Velocity Additions is asked to check them against `panelKey` (request SU-VA4); until it does, commands are unsigned in effect.
  - The panel's console says once when the proxy starts or stops reporting, or when its key cannot be read.
- `RedisSender.get` (GET one key), and a hook on the Redis listener for each time it subscribes.
- **The ACCESS rules and routes** (SU-254; D1067 to D1070, D1073, D1075), all checked on the panel, not only on the page:
  - `/api/access` for anyone logged in: whether the proxy is reporting and when it was last heard, its state (maintenance with since, until, by and the warning's end; the whitelist; the allow list; players online; keys locked out), what this rank may change, and whether an alert pause this page started is on.
  - `/api/access/maintenance` (`what`: `on` with `minutes`, 0 for no end, and `pauseAlerts`; `off`; `change` with `minutes`), Admins and Owners. `/api/access/whitelist` (`on`), Owners only. `/api/access/allow` (`add`, `name`), Admins and Owners; a name of 1 to 16 letters, digits and `_` (or a UUID to remove). Any other rank gets 403.
  - **Two presses** (D1068): turning maintenance or the whitelist on, changing the end, and removing a player arm on the first press; the second, by the same person for the same change (same end, same tick, same name), must come within 3 s. Turning off and adding take one press. A late second press is refused and arms nothing.
  - **CHANGE END** (D1070): off, then on with the new end; the off in between ends no alert pause. If the proxy refuses the on, it says so plainly and maintenance stays off; if it does not answer, the page shows what it reports next.
  - **The alert pause** (D1069): with the tick, turning network maintenance on turns the alerts' MAINTENANCE on, only when alerts are ON. Network maintenance ending (from the page, the proxy's console or its time limit) turns it off again, only if it is still the same pause. Alerts already in maintenance or paused, or changed by someone since, are left alone. The link is the alerts' own saved row (its "by" ends " · ACCESS"), so it outlives a panel restart; checking and changing the alerts is one step, so nobody's pause is ever turned into maintenance in between.
  - Refused before anything is sent: the proxy not reporting, maintenance already on or off, the whitelist already so.
  - **Every open page** gets an `access` event when the state changes and when the proxy starts or stops reporting, so the gold line (D1075) can follow on every tab.
  - **The panel's log** has each command with the proxy's answer, its refusal, or "didn't answer" ("ACCESS: turned network maintenance on for 1 h 30 min (proxy: …)").
  - The known-player search for the allow list is the existing `/api/players/find` (online players, then anyone who has joined).
- **The ACCESS page** (SU-255; D1066, D1072, D1074 to D1077, set CI): More › Access on computer and phone, for every rank.
  - **Network maintenance:** OFF with END AFTER (30 min, 1 h, 2 h, 6 h, no end, or minutes up to 7 days) and the "Also pause server alerts" tick, on by default; TURN ON, then SURE? TURN ON within 3 s. ON with the time left, since, until, the alert pause if this page started it, the proxy's 60 s warning counting down, TURN OFF (one press) and CHANGE END (it says it turns maintenance off and on again; two presses).
  - **The whitelist:** ON or OFF with since and by; TURN ON with SURE?, TURN OFF with one press; greyed with "Owners switch the whitelist." for others.
  - **The allow list:** each name, its UUID or "not joined yet", "on <server>" when online, REMOVE then SURE? REMOVE. Adding searches known players as you type (online or offline, "on the list already"), or adds the typed name as "not joined yet"; Enter adds it.
  - The proxy's reply under the cards for 10 s, its refusals in red. Moderators see everything greyed with the rank each needs, and no add or remove.
  - **The proxy not reporting:** a red line, every key greyed, and its last state faded under "Last known, at …".
  - **The gold lines** (D1075): in the alert bar above every tab, for every rank, while network maintenance (since, by, until, and the warning counting down) or the whitelist is on, each with ACCESS › to open the page. The alerts' MAINTENANCE line adds "or when network maintenance ends" while this page's pause is on.
- **Audited before release** (SU-256): three independent reviews (the panel's side, the page, the docs against the code and against BSP-Velocity Additions' own code). Fixed:
  - **The alert pause** now ends whenever the proxy's newest state says network maintenance is off, not only on a change heard: a time limit or console off during CHANGE END, an off whose answer was lost, or two staff changing the end at once can no longer leave alerts in MAINTENANCE for 6 hours. A pause started just after someone else ended maintenance ends at once.
  - **CHANGE END:** an off the proxy did not answer may still have been done, so the on goes anyway (the proxy refuses it if the off was not done); an off the proxy refused says maintenance had already ended; an on it did not answer says so and leaves the pause to the proxy's next state, instead of ending it on a stale "off".
  - **The proxy's clock:** states on the channel are taken in the order they come, so a proxy clock set back no longer silences it; a key read is still taken only if it is not older.
  - **An answer in the key:** the proxy writes its answer to the key too; one lost on the channel while the panel's subscription reconnected now answers the waiting command.
  - **The key is read on its own thread**, and `get` no longer waits behind an action's publish.
  - **Removing a name** already on the proxy's list always works (a safeguard: both sides use the same name rule today); an undashed UUID is refused (it could never match).
  - **Names and `by` are trimmed again after cutting,** so the signed text is always what the proxy reads.
  - **The page:** the add box's height (a general rule won); typing minutes now picks them even when the box never got focus (it could have turned maintenance on with the chip's end instead); a click is no longer lost to a redraw while typing or pressing; SURE? shows at once and is timed from the press, as the panel times it; SURE? goes back to its words when the end changes; the suggestions work with the arrow keys, and Enter adds the one lit (so "Not" with "Notch" shown adds Notch); an old search no longer comes back; CHANGE END closes when maintenance ends elsewhere; the time left keeps counting; a `since` of 0 shows no date; times use the panel's clock; an older read no longer replaces a newer one; while the proxy is not reporting, the gold line stays, said to be the last known.
  - **The stand-in proxy** behaves as the real one where it differed (names of 1 to 16 characters, unknown kinds ignored, the key holding the last answer).
  - **The setup guide:** the proxy's own steps (`bspva.access.bypass` for staff, the restart, where its Redis login comes from, removing VelocityWhitelist), the ACL catches (`*` patterns, `ACL SAVE` or `LOAD`), the start-up line "the proxy is (not) reporting", `signingKey` signs and `panelKey` checks, and the troubleshooting rows.
- **Audited again** (owner: "audit the whole panel editions"): four more independent reviews (the panel's side, security, the page, the docs). Fixed:
  - **The alert-pause link outlives a panel restart** (kept in the alerts' saved row, above), and starting or ending it is one step inside the alerts.
  - **A late publish:** the proxy can publish two states at once, so a state on the channel a little older (under 60 s) than the one held is dropped; one much older (the proxy's clock set back) is still taken.
  - **The key is read before giving up** on an answer (at 4 of the 5 seconds), so an answer lost on the channel is found without waiting for a reconnect.
  - **Nobody listening:** a command Redis delivered to no subscriber (the proxy not subscribed, after a Redis restart) says so at once ("The proxy isn't listening on Redis…, so nothing was done") instead of "may still have done it" after 5 s.
  - **A player joining is not a change:** the counts no longer send every open page an `access` event; the ACCESS page reads them itself once a minute, and the gold line is drawn again only when what it says changes. Events are sent at most once a second (a flood on the state channel never becomes a flood of reads).
  - **Redis' own error text** (`keyError`) goes to Admins and Owners only.
  - **The page:** Enter adds exactly the name typed unless the arrow keys chose a suggestion (it could add a different player); old suggestions go as soon as a letter changes; the keyboard keeps its place through redraws (the second press works from the keyboard); tabbing through the minutes box no longer changes the end; CHANGE END opens with nothing chosen and its key waits for a choice (two presses could turn a timed maintenance into no end); a press while another is running says "Wait for the last change to finish." instead of nothing; "The allow list isn't known until the proxy reports." instead of "Nobody is on the allow list." before the first state; labels and states for screen readers (the minutes box, the add box as a combobox with its suggestions, the end chips' pressed state, replies read out); a long name's row wraps on a phone.
  - **The setup guide:** the proxy's own Redis user (usually limited to the Discord channel) and the exact permissions it needs; the ACL save steps; the start-up lines in their real order; two choices until the proxy checks the signature (keep its Redis link off, or a Redis user each); the troubleshooting row for the alerts' " · ACCESS" line.
  - Request SU-VA5 for BSP-Velocity Additions: publish one state at a time, and sign its state.
- **`--demo`** has a made-up proxy (`FakeProxy`): it answers commands as BSP-Velocity Additions' docs say, with the 60 s warning, the time limit and four players on the allow list. Nothing reaches a real proxy.

## [0.18.0] - 2026-12-17

The MODS tab (SU-247 to SU-252): Owners update mod jars on the game servers through Pterodactyl's Client API, with bsp-deployer's key, one plan for the whole network, two presses and a fresh authenticator code, old jars moved to `/mods-old/<date>/` and never deleted, UNDO for the last update, and maintenance mode (alerts paused, the in-game countdown, Pterodactyl's stop, the files, start, alerts back on when the server is heard). Needs BSP-Server Utilities 0.34.0 on the game servers for their mod lists, two new variables (`PTERO_URL`, `PTERO_DEPLOY_KEY`) and three grants: the setup guide's part 15. Without them the tab only says what is missing, and everything else works as before. Audited before release in two rounds of three independent reviews (the game server side, the panel's server side, and the page).

### Added
- The MODS tab's batch of jars (SU-247; D1043 to D1065). Owners only.
  - **The upload** (`/api/mods/upload`): one jar per request, the jar itself as the body (`application/java-archive` or `application/octet-stream`), its file name in `X-BSP-File` (percent-encoded). The same checks as every POST (`X-BSP`, the panel's `Origin`), the Owner checked before a byte is read. Streamed to disk, never held whole in memory.
  - **Over 95 MB** (Cloudflare's limit is 100 MB): a stated size is refused unread with "<name> is over 95 MB, Cloudflare's limit for one upload. Put it on the servers by SFTP instead.", and a body that runs past it is cut off with the same message.
  - **The jar reader:** the mod ids and versions of the `[[mods]]` tables in `META-INF/mods.toml` (a small reader of the TOML `mods.toml` uses: dependency tables, comments and text in long descriptions are never taken for a mod); `${file.jarVersion}` from the manifest's `Implementation-Version`, or Forge's `0.0NONE`; a missing version is Forge's `1`; the SHA-1.
  - **Refused, with the reason:** no `mods.toml` or no `[[mods]]` (use SFTP for libraries and other files), not a zip, a mod id Forge would not accept or listed twice, a broken `mods.toml`, one over 256 KB, a name that is not a plain `.jar` file name, a jar already in the batch (by name or by content), a jar sharing a mod id with one already in the batch, a second upload while one is in progress, more than 40 jars or 1.5 GB in the batch, an upload that stopped part way.
  - **The batch:** one for the network, in `mods-staging/` beside the panel's jar (a temporary folder in `--demo`), kept across restarts. A jar leaves it when an Owner takes it out (`/api/mods/unstage`), when the batch is applied (SU-250), or 24 hours after its upload (checked every 10 minutes). Only the batch's own files are ever touched in the folder.
  - `/api/mods/staged` lists the batch (file, size, SHA-1, mod ids and versions, who, when, until when). A change goes to the Owners' open pages as a `mods` event.
  - The panel's log has each upload ("MODS: staged …" with the mod ids, versions and SHA-1), each refusal and each jar taken out.
- The MODS tab's way to Pterodactyl (SU-248; D1043, D1046, D1047):
  - **Two variables** on BSP-Staff-Panel, read only from the environment and never printed: `PTERO_URL` (the Pterodactyl panel's home-network address, `http(s)://host[:port]` and nothing after it) and `PTERO_DEPLOY_KEY` (bsp-deployer's Client API key). An Application API key (`ptla_`) is refused: it acts as an administrator. The console says at start whether they are set (naming variables, never the key).
  - **The client** (`java.net.http`, no new library): the servers the key sees with its permissions on each, a folder's listing, a server's state, a jar downloaded or uploaded through Wings' signed addresses, a jar moved, a folder made, start, stop and kill (never restart), a console command, and whether a node's Wings answers. The key goes only to `PTERO_URL`, never to Wings; redirects are not followed; answers are read to at most 8 MB.
  - **Refused before anything is sent:** every path outside the MODS tab's places. Only jars directly in `/mods` and folders in `/mods-old/` and `/mods-new/` can be listed, read or moved; uploads go only into `/mods-new/`; folders are made only there. Nothing in the panel can delete a file.
  - **CHECK** (`/api/mods/check`, Owners only, set CG R6), with one answer kept for 10 seconds:
    - the servers the key sees, each matched to a BSP server by the Pterodactyl UUID in its signed mod list (`web_mods`), with its state and the age of its list;
    - whether each node's Wings answers (a tunnel's 5xx for a Wings that is down counts as not answering);
    - what the key may do.
    - **A problem that stops the MODS tab on that server:** a permission it needs missing; file delete, SFTP or archive given; the key of the server's owner or of an administrator.
    - **A warning only:** other permissions it doesn't use, or a server no mod list names.
    - Also listed: BSP servers whose Pterodactyl server the key can't see, and mod lists left out because their signature doesn't hold.
    - Each CHECK is in the panel's log.
  - **The mod lists** are read from the shared `web_mods` table. A row is kept only when it is signed with the action key and signed for its own server.
  - **The demo** has a made-up Pterodactyl with the network's seven servers on four machines: Stormfall has no mod list, and Moongrove is off with a two-day-old list.
- The MODS tab's plan (SU-249; the brief, D1045, D1050, D1051, D1053), `/api/mods/plan` (Owners only; `adds` lists each + ADD as `"<server>|<staged id>"`). Planning reads and never changes anything.
  - **Per server:** which jars move out of `/mods` to `/mods-old/<date>/`, and which staged jars go in. The steps are: make `/mods-new/<batch>/`, upload there, move the old jars out, then move the new ones in.
    - A staged jar replaces every jar that shares one of its mod ids.
    - A mod the server lacks is offered, and goes on only when added.
    - A jar already there with the same name and size is left alone.
    - When an old jar bundles mods the new jar doesn't have, the plan says those mods will be gone.
  - **The folders:** `/mods-old/2026-12-17`, then `-2` for a second update that day, picked so that no server in the plan already has it. Uploads go to `/mods-new/<date>-<6 hex>` (below).
  - **Jars newer than a server's mod list** (or whose size changed since it was written) are downloaded and read for their mod ids, at most 30 per plan. Each is remembered by name, size and time, so it is read only once, and the downloaded copy is deleted at once. Library jars (no `[[mods]]`) count as no mod.
  - **Only top-level `.jar` files count.** Every other file and folder in `/mods` is left alone and never appears in a step.
  - **Refused on a server, and nothing can be applied until it is fixed:**
    - two jars with one mod id left after the plan;
    - a new jar's name taken by a file or folder the plan doesn't move;
    - a jar that can't be read on a server the plan changes (on a server it doesn't change, a note);
    - an old jar whose name the tab can't move;
    - a step outside the jars the plan names (the last check before showing).
  - **Left out, with the reason, while the rest goes ahead:**
    - no mod list;
    - the key not allowed to change files there (CHECK's rule);
    - `/mods` that can't be listed;
    - a mod list naming a server the key can't see, or one not run by Pterodactyl.
  - **For each server:** its state and the age of its mod list (an offline server's included). A server that is off still gets its files (D1061).
  - **Mods also in players' games:** each staged mod in TRUST MY SETUP (`check_setup`), with the setup's version and whether its file is this one.
  - **Each plan has a fingerprint** of its steps and choices. APPLY goes ahead only when the plan is still the one approved. The upload folder is named after the day and the batch's jars (`/mods-new/2026-12-17-<6 hex>`), not the time, so planning again at APPLY gives the same plan.
- APPLY and UNDO (SU-250a; D1050, D1052, D1054, D1055, D1058), for the next restart or with maintenance mode (below). Routes: `/api/mods/apply`, `/api/mods/undo/plan`, `/api/mods/undo` and `/api/mods/batches`, all Owners only.
  - **Two presses** (D1054): the first answers SURE?; the second must come within 3 seconds, with a fresh authenticator code. The panel allows 2 seconds more for the network.
    - The code is an authenticator code only (no backup codes) and never one already used.
    - Wrong codes count toward the login's 15-minute lock and are in the panel's log.
    - The plan is made again at each press and must still be the one on the screen.
  - **A batch at a time,** in the background, one server after another, following the plan's steps (D1050): upload to `/mods-new`, check the size there, move the old jars to `/mods-old/<date>/`, move the new ones into `/mods`.
    - No server is started, stopped or sent a command, and nothing is ever deleted.
    - Once every server is done, the staged batch is cleared.
  - **A step that fails** puts that server back as it was (its moves undone in reverse; the upload stays in `/mods-new`) and stops the batch. Servers already done stay done. An upload that didn't arrive whole is caught before anything moves. A failed batch keeps its jars staged, to try again.
  - **The journal:** each batch and every step as it is done, in the panel's own database (new table `panel_mods_batches`). A batch the panel's stop cut short is marked interrupted at the next start, and its journal shows where each server stopped.
  - **The Action Log** (D1055): every upload and move, then a summary per server ("mods updated: old → new; takes effect at the next restart"), and any failure.
    - Each entry is written as "<Owner> (panel)", kind Mods, against the server it changed.
    - It goes into the shared `log` table and to every server as the same `log` notice the servers send each other, so it shows in game at once.
    - It also goes in the panel's log.
    - If an entry fails to write, the journal says so, and the batch is never stopped half-way for it.
  - **UNDO** (D1052, set CG R8) is for the last APPLY only.
    - On each server it changed, the new jars go to `<its /mods-old folder>/undone/` and the old jars come back.
    - A server whose files changed since is refused (a jar changed or gone, a file back in `/mods`, a name already in `undone/`), and the others go ahead.
    - It uses the same two presses and a fresh code, and the APPLY's batch is marked undone or partly undone.
- Maintenance mode (SU-250b; D1048, D1049, D1057 to D1063). It's MAINTENANCE NOW for APPLY and UNDO, and MAINTENANCE on its own (`/api/mods/maintenance`, with `/api/mods/cancel`, `/api/mods/kill`, `/api/mods/wait` and `/api/mods/end`), all Owners only.
  - **Alerts paused** for the batch's servers only (D1057). The rest of the network still alerts. The Alerts page shows them as MODS, "In maintenance (MODS) since …", and their grey rows say "no email: in maintenance (MODS)". The network-wide ON, MAINTENANCE and PAUSED are unchanged. The pause is kept in memory only, so a panel restart turns those alerts back on.
  - **One countdown** (D1063): each running server gets `maintenance_warning`, its own titles at 60, 30 and 5 to 1 seconds. A server whose action doesn't answer gets the same words by console at the same marks (D1047), and a late tick shows only the newest mark.
  - **Then Pterodactyl's stop**, polled every 3 seconds. The files start once every server has stopped (or is stuck), then each stopped server gets its files, then Pterodactyl's start, never restart (D1049).
  - **Live again** (D1060): when the server's Server Utilities snapshot is heard after its start, its alerts come back on. If it isn't heard within 15 minutes, they come back on anyway, and if it's still down the normal checks and NOT BACK alert follow.
  - **A server already off** gets no warning, no stop and no start. Its files change and it stays off (D1061).
  - **A server that hasn't stopped after 5 minutes** waits with its alerts paused for KILL (two presses) or WAIT 5 MORE, while the others go on (D1059). The panel never kills on its own. After KILL, its files and its start follow.
  - **CANCEL during the countdown** (D1062):
    - each server's own countdown is cancelled (`maintenance_cancel`), and console-warned servers are told by console;
    - nothing is stopped and no files change;
    - alerts come back on, the batch is "cancelled", and its jars stay staged.
    - After the stop has been sent, CANCEL is refused.
  - **A file failure** puts that server back. The later servers' files aren't changed, but every stopped server is still started, and the batch is "failed".
  - **MAINTENANCE on its own:**
    - pick servers by name (each must be matched by its mod list, and bsp-deployer must be allowed to stop and start it);
    - two presses and a fresh code, then the countdown and the stop;
    - the servers are held until END MAINTENANCE, which starts them;
    - no files change.
  - **Every step is in the journal and the Action Log:** the warning (by titles or by console), stop sent, stopped, not stopped (with KILL or WAIT 5 MORE), KILL sent by whom, held, start sent, live again or not heard, stays off, cancelled.
  - **The clock** is the panel's once-a-second tick, and the feed's snapshots tell it a server is live.
- The MODS tab's page (SU-251; D1056, D1064, D1065, set CG layout C).
  - **Where it sits:** on a computer, after STAFF for Owners only. On a phone it's in More › Mods, and the bottom bar keeps its six tabs.
  - **The header:**
    - the Pterodactyl chip ("Pterodactyl · 7 servers · Wings 4 of 4", gold or red when CHECK finds a problem);
    - CHECK and MAINTENANCE;
    - UNDO with the last batch's date, when there's one to undo.
  - **The jar strip:**
    - + JARS uploads one or more jars, one at a time, with progress;
    - a chip per staged jar shows its mod id and version, with CLIENT for a mod in players' games or "server" otherwise; tap it for its drawer, ✕ takes it out;
    - a refused jar stays as a red chip with its reason until dismissed. Over 95 MB is refused before it's sent.
  - **The plan's tiles,** one per server:
    - each change as "create 0.5.1.f → 0.5.1.j" (the old version from the server's mod list), or "+ 1.10.73 (added)";
    - + ADD for a mod it lacks, and ✓ ADDED to skip it again;
    - its players online or "off";
    - an offline server's mod list and its age ("stays off");
    - notes (jars read now, a bundle's lost mods);
    - a left-out server greyed with its reason, a refused one in red with its reason.
  - **A summary tile:** the plan's message and the gold line for mods in players' games.
  - **The APPLY bar** (fixed above the tab bar on a phone):
    - MAINTENANCE NOW or NEXT RESTART (the names only on a phone);
    - the code box;
    - APPLY · n, then SURE? APPLY within 3 seconds.
  - **While a batch runs:**
    - the countdown and CANCEL, or a FILES strip ("Stopped a of b · files c of d · live again e of f") with a progress bar and END MAINTENANCE for held servers;
    - each tile's steps (WARNING, STOP, FILES n/m, START with its time left, LIVE) with its state;
    - WAIT 5 MORE and KILL (two presses) on a server that hasn't stopped;
    - the last five steps from the journal.
    - The page reads again on each `mods` event and every 3 seconds, and the countdown moves every second.
  - **After a batch:** the result per server, and the LAST UPDATE bar with UNDO.
  - **The drawers:**
    - a jar (R5): ids, version, size, SHA-1, who and when, when it leaves the batch, TRUST MY SETUP's copy, where it goes, + ADD, REMOVE FROM THE BATCH;
    - CHECK (R6): servers matched with problems and warnings, unseen and left-out lists, Wings per machine, what the key may do;
    - MAINTENANCE (R7): pick servers, the code, START MAINTENANCE · n;
    - UNDO (R8): what goes back on each server or why it's refused, the choice, the code, UNDO.
  - **Alerts page:** a server in MODS maintenance shows "In maintenance (MODS) since …" (from SU-250b).
  - **The plan's tiles show old versions:** each old jar in the plan carries its version from the mod list (`version`).
  - **The demo** uses the demo feed's server names, so tiles show their player counts. Sanctuary is the server that's off.

- The audit's fixes (SU-252), before release:
  - **KILL works:** every SURE? key keeps its armed state across the page's redraw each second (KILL could never get its second press). The page is never redrawn under a finger, and CANCEL, WAIT 5 MORE and END MAINTENANCE send once on a double tap.
  - **A server whose put-back failed is left stopped, never started** with `/mods` half changed: LEFT STOPPED on its tile, alerts back on, and a line saying to check `/mods` by SFTP.
  - **A move whose answer was lost** (a timeout, a proxy's 5xx) is checked against the server's listing: made, it counts as done; not made, the server is put back. Putting back checks the same way. A 429 from Pterodactyl is tried once more after the wait it asks for.
  - **A stop that could not be sent** is sent again every 3 seconds while the server waits, instead of offering KILL at once; WAIT 5 MORE sends the stop again too.
  - **CANCEL** also cancels a server's own countdown when its answer was lost (it was warned by console too).
  - **A server that was off** and was started during the countdown keeps its files as they are and is left running.
  - **SURE?'s 3 seconds run from when the Owner sees SURE?:** the first press is timed after the plan is read again, the second when it arrives, so a slow Pterodactyl no longer makes APPLY, UNDO or START MAINTENANCE impossible to confirm. The choice of MAINTENANCE NOW or NEXT RESTART is part of what the first press approved.
  - **MAINTENANCE on its own is saved:** the journal's kind column held 8 characters, and "maintenance" has 11 (the table is widened at start).
  - **Maintenance's clock runs on its own thread,** so Pterodactyl never holds up the live pages, and the console's countdown lines are sent off the clock's lock, so CANCEL never waits for them. The journal is changed and saved under one lock by the clock and the file steps.
  - **The staged jars stay as they are while a batch runs:** uploads and REMOVE are refused, and the 24-hour clean-up waits (whoever reads the batch). APPLY waits for a jar still uploading.
  - **Two mod lists on one Pterodactyl server** (a server renamed): the newest is used.
  - **Second round (SU-252):**
    - **UNDO looks past a cancelled batch** and MAINTENANCE on its own (they changed no file), so the APPLY before them can still be undone.
    - **UNDO refuses a server where jars were added to `/mods` since the APPLY** (the batch now keeps `/mods` as it left it), since bringing old jars back could leave two copies of a mod.
    - **"Partly done":** a server that was off and was started during the countdown gets nothing, so the batch is not "done" and the staged jars are kept for it.
    - **CANCEL still works after the countdown while Pterodactyl has taken no stop,** and the players who heard "going down" hear the server stays up. A console countdown line queued before CANCEL is not sent after it.
    - **The page never waits for Pterodactyl:** the run's state is read without the clock's lock. An answer that stalls after its headers is cut off after 60 seconds. A file step that ends on an unexpected error is counted as failed, never left in FILES.
    - **The page:** a batch that ends through the live event reads the plan again; no redraw under a press at all (drawn on release; a right-click or leaving the window never leaves it waiting); SURE? is disarmed when the choice, an + ADD or the picked servers change; old and new jars are paired by the staged jar; the failed batch's result shows only while its own jars are staged, with its UNDO in its bar alone (in the page's flow, not over the APPLY bar); an interrupted batch's servers read INTERRUPTED; REMOVE is hidden during a run; left-out servers show greyed during a run; "Stopped a of b" counts only servers that were running; a drawer's refusal goes when it closes.
  - **The page:** a failed or interrupted batch stays shown above the plan, with UNDO; refusals show inside an open drawer; UNDO's tiles show the jars going the right way; APPLY waits while the plan is read again; MAINTENANCE and UNDO are in the header on a phone too; a code typed and left is cleared on leaving the tab; Pterodactyl answers that are not what its API sends give a sentence, not an error page.

### Changed
- JUnit 344/344, twice: 72 new, in `ModsJarTest` (10), `ModsUploadTest` (8), `PteroClientTest` (10), `ModsCheckTest` (6), `ModPlannerTest` (11), `ModApplyTest` (11), `ModMaintenanceTest` (15) and `QuietTimesTest` (+1).

## [0.17.0] - 2026-12-17

Grave pins on the map (SU-243 to SU-245). Needs BSP-Server Utilities 0.33.0 with BSP-InventorySync 0.10.0 on at least one game server for the pins; with older game servers everything else works as before and the Graves switch stays grey. Audited before release by two independent reviews (the game server side, and the panel).

### Added
- Grave pins on the Map tab (D386, D395 R1, D1031 to D1039):
  - **Which graves:** the graves standing in the world on each map's server and dimension. Graves that were put away or never placed get no pin.
  - **The pin:** a pale grey headstone (`/static/map-grave.svg`), with the owner and the age under it ("Vexa · 2 h").
  - **The box,** on a tap, as R1 drew it:
    - "Vexa's grave", with its server and place under it ("Moongrove · -2244, 58, 936");
    - "2 hours ago · 14 stacks · 35 XP · in the world";
    - **Open on the Graves page**, which opens More › Graves looked up on the owner by their player id, so a changed or Bedrock name still finds them.
    - Ages round as on the Graves page. A grave whose owner has no known name shows as "Someone".
  - **The Graves switch** is on at first. When no game server can list every grave, it is grey, unticked and shows no pins, with the line "Graves need BSP-InventorySync 0.10.0 on a server".
  - **Where the graves come from:** a game server whose snapshot says `allGraves`.
    - One server is asked at most every 30 seconds, and the answer is shared by every staff member and every map.
    - The server that answered last is asked again. After a failed read, the next server that can answer is asked.
    - Pins from the last good answer are kept through failed reads for 5 minutes, then dropped rather than shown stale. When no server can answer, they go at once.
  - **Each grave's pin keeps its own key,** so new deaths elsewhere don't make it again.
  - **The live data** says, for each server, whether it lists graves (`allGraves`).
  - **The demo** has six made-up graves on four servers.
  - **The map's guide** (`docs/STAFF_MAP_SETUP.md`, part 7 and If something is wrong) and the setup guide's table explain a grey switch, and graves that appear on no map.

### Changed
- The map's shared reads (its warps and spawns, and its graves) have their own allowance of 12 a minute for the whole panel. They no longer count against the reads of whichever staff member's page asked, so map polling can't use up anyone's reads or fail because someone had used theirs.
- The setup guide (`docs/STAFF_PANEL_SETUP.md`, part 1, step 2, and the row for a kicked player landing on another server) and the README name the version a kick needs on the proxy: BSP-Velocity Additions 0.2.1 or newer, where its network kick first shipped (request SU-VA3). A jar named `bsp_velocity_additions-0.2.0.jar` may not have it. The guide points to the newest jar in Velocity Additions' `build/libs/` instead of a fixed 0.2.1 file name.

## [0.16.0] - 2026-12-16

Trusted devices (SU-231 to SU-234). Works with BSP-Server Utilities 0.30.0 or 0.31.x on the game servers: nothing on them changed. At its first start the panel adds columns to its own tables `panel_sessions` and `panel_staff`; an older panel still works with them.

### Added
- Trusted devices, the rule and its records (SU-231; D996 to D999). A login made with "Trust this device for 30 days" lasts 30 days from that login for every rank, and using the device never lengthens it; untrusted logins keep 48 hours (Owners, Admins, Moderators with a power) or 7 days (Moderators). Each staff member keeps at most three trusted devices: a fourth forgets the one used longest ago. A trusted device is named from its browser ("Safari on iPhone") and keeps when it was trusted, last used (written at most once an hour) and until when. Its owner can forget one or all of them, the one they are on included; an Owner can do the same for the staff they look after. Logging out ends the trusted login on that device; a reset of the login or the authenticator, a change of rank or power, and a removal end all of them, as they end the others. A trusted login is still bound to the Cloudflare identity that made it. The panel's log says when a device is trusted or forgotten; Owners can be shown the devices trusted since their last visit.
- The login page's "Trust this device for 30 days" tick box (SU-233; D1001, D1020, set CA). It's unticked each time; ticked, it says the date the login would end. A trusted login's cookie lasts 30 days. A page from before that sends no tick logs in untrusted.
- More › Your login lists your trusted devices: TRUSTED DEVICES · N OF 3, newest first, the one you're on marked "this device", when each was trusted, last used and runs out. Each has FORGET and the list has FORGET ALL, each a second press within 3 seconds ("Sure?"). Forgetting the device you're on logs you out there. On a device that isn't trusted, a line says when its login ends and how to trust it; with none trusted, one line says how.
- Staff accounts, for Owners: a gold line names the devices other staff trusted since your last visit, with the day and time, as lock-outs are shown. The Status column adds "N trusted devices". The ⋯ menu has Trusted devices (N)…, which opens that staff member's list under their row, with FORGET, FORGET ALL and CLOSE.
- `panel_sessions` gains the columns `trusted`, `device` and `last_used`, added to an existing table at start.
- A login from a browser that already had one ends the earlier one, so a second tab's login never leaves an extra trusted device behind.
- Owners' "since your last visit" (the lock-outs line and the trusted devices line on Staff accounts) counts from the end of your previous visit to Staff accounts, a visit being new after an hour away, instead of from your previous login, which on a trusted device can be 30 days back (D1021). Only drawing Staff accounts moves it, so lines are never used up by a page that doesn't show them. `panel_staff` gains `seen_at` and `visit_since`.
- The Status column's "N trusted devices" is shown only for the staff an Owner looks after, not their own row or another Owner's.
- The setup guide sets Cloudflare Access's session to 1 month (part 8), says how to change one set up with 1 week, explains trusted devices for staff (part 12), names the 0.16.0 jar, and has "Updating to panel 0.16.0" under Running it (SU-234; D1000).

### Fixed
- More on a computer: in a window shorter than the page, the "Your login" card and the More list were squeezed to fit, cutting off most of the list (Graves, Bans, Items and those after them). They keep their height and the page scrolls.

## [0.15.0] - 2026-12-13

The KITS item browser in ARENAS › RAID KITS and GIVE BACK (SU-197). Works with BSP-Server Utilities 0.30.0 or 0.31.0 on the game servers: they already take an item's data, a raid kit's icon and data on GIVE BACK, so nothing on them changed for it.

### Changed
- ARENAS › RAID KITS: EDIT on a raid kit opens it as its own page, laid out as KITS › EDIT (SU-197; D927, D932 to D934): the item browser on the left (search by English name or id, a chip per creative tab; an item with data keeps it), the contents in the middle as a 9-wide grid up to the network's limit, and the kit's name, description, price and paid in, icon and DELETE beside them (under them when the chat column leaves too little room). An item is dropped between stacks or on an empty slot, or clicked to add it at the end; a stack is dragged to move it; the wheel or the count box sets a count; the bin takes a stack out on a second press. The items still go together with SAVE ITEMS, UNDO puts back the list as read, and leaving with items not saved asks again within three seconds. A raid kit's stack may hold up to 9,999 (a kit's up to 64, as before). If the kit was changed elsewhere after the first edit, SAVE ITEMS is refused and says so; a second press puts the list over that change. An edit made while SAVE ITEMS is on its way stays, marked not saved. The cards on RAID KITS show the kit's icon, strip, price, switch and EDIT.
- A raid kit's icon can be set: MAKE IT THE ICON on a chosen stack, an item dropped on the icon box, or FIRST ITEM to show slot 1 again (D934).
- GIVE BACK… on each stash of a player's RAIDS section opens a window with the same item browser, the chosen item with its id and data, and a count from 1 to 6,400; an item with data keeps it; a refusal stays in the window (D935).
- On a phone, a raid kit's items and GIVE BACK use the browser as a search list: type part of a name or id, tap a row (D936). KITS is still changed on a computer only.
- The KITS editor's item browser, contents grid and bin are one shared piece (`itemedit.js`) used by KITS, RAID KITS and GIVE BACK; KITS looks and works as before, except that the bin's second press removes only the stack it was pressed for (choosing, moving or counting a stack in between asks again). RAID KITS asks for the item pictures itself instead of waiting for KITS to be opened.

## [0.14.0] - 2026-12-10

The ARENAS tab. Needs BSP-Server Utilities 0.30.0 on the game servers, with BSP Region Guard 0.11.0 or newer and BSP-Core 1.31.0 for the keys that change anything; a server on older versions shows its arenas read only, and the rest of the panel works as in 0.13.0.

### Added
- An ARENAS tab (SU-190; D895 to D919), after KITS (in More on a phone). The board: the next starts on a 12-hour line (a phone: the next eight as a row), each with a card saying when, how long, who is told and the fewest players; running battles and raids as cards counting down, with who is in them; quiet arenas as rows with their state and next start; and the live feed beside them (FEED on a phone): every start, end, death, sign-up, extraction, exit and announcement, and raid kit purchases and changes, in plain words, the last 500 since the panel started. An arena's page: its map (BlueMap where the panel shows that world, else a plain grid of 16-block squares) with its outline, exit, podium, cameras, pins and raid points, a window with each page of its settings as they are, and a LIVE window with who is in it and its own feed, read every 2 seconds. Every rank reads; Admins and Owners START, STOP (two presses) or cancel a raid that is starting, mark a player who logged out as CRASHED, and SIGN UP a player on the arena's own server or CANCEL a sign-up. A server on Region Guard or BSP-Core older than 0.11.0 and 1.31.0 shows its arenas read only. Times are in the network's arena time zone.
- WORLDS' ARENAS › and the region editor's and the map card's OPEN IN ARENAS › open the arena's page (D922).
- ARENAS: RAID KITS (SU-193; D896 to D898, D911 to D913), from the board's RAID KITS key: the base slots for the whole network (or back to each server's own config), every raid kit (name, description, price in pieces or coins, its stacks added by item id and taken out, the switch, DELETE on a second press) and every extraction pack (name, slots, price, the switch), with new ones made switched off, and a search that opens a player's card. A player's card has a RAIDS section: the kit and pack waiting for their next raid, each with CANCEL AND REFUND or CANCEL, NO REFUND (a second press), a free gift of a kit or a pack, and their stash and raid record on each server: GIVE BACK an item, remove a stack (a second press) with UNDO for a minute, CLEAR. A stamp that moved brings the thing back as it is. Every rank reads; Admins and Owners change; an older server's stash is read only.
- ARENAS: SCHEDULE (SU-192; D908 to D910). On an arena's page the SCHEDULE page widens the window: the week with each start as a block, the start times as a list (EDIT, DELETE on a second press), a form for a new start (time, days, length), REPEAT (a start every 15, 30 or 60 minutes between two times on chosen days, shown dashed on the week before they are added, counted against the 200 a schedule holds, added in one save), and who is told: the warnings at 30, 10, 5 and 1 minutes and at the start, nobody, the server or the network, and the fewest players for a scheduled start. SCHEDULE on the board lists the network's arena events of the next 7 days by day; one opens its arena's SCHEDULE page, as does SCHEDULE on an event's card. Times are in the network's arena time zone.
- ARENAS: an arena's settings are changed from its page (SU-191; D899, D900, D904, D906, D911). BATTLE, EXTRACT, PODIUM (with the sky timer), CAMERAS, INSURE, TERRAIN and PLAN each have their keys: a typed or switched setting turns gold and waits for SAVE (UNDO puts it back); adding, deleting, MODE, REROLL and REGENERATE go at once, the ones that cannot be undone on a second press. An exit, a podium spot, a camera, a pin and a raid point are placed by a press on the map (on BlueMap: the middle of the view), then the height and facing typed. Every save carries the version the page read: when the arena was changed in game meanwhile nothing is saved and the page shows it as it is now under a gold line; a refusal part way says what was and was not saved. TERRAIN also holds that server's terrain profiles (make, copy, delete, a setting as the game's command takes it) and loot tiers (name, chest kind), marked as belonging to that server. + ARENA on the board makes a plain region of a chosen server an arena. Admins and Owners only; everyone else sees the keys greyed.
- WORLDS and the map's Regions window know arenas (SU-195; D922 to D926): a kind of their own in orange, counted on the tiles and in the chips; an arena is drawn in its shape on BlueMap (a circle as the ellipse inside its box, a hexagon with corners at the middle of the east and west sides), dashed while a battle runs, and the chosen one at its real heights in that shape. Size reads "circle, radius 42" or "hexagon, radius 60". The table's last column, the editor and the map card show the battle (running, time left, fighters left; battle length; PvP now; the terrain last grown). In the editor an arena's Kind is fixed with "Change it on the ARENAS tab."; everything else edits as for any region. Needs BSP-Server Utilities with SU-195 on the game servers, and BSP Region Guard 0.10.0 or newer there.
- WORLDS shows BSP-Core's no-totem server rule (SU-196, D925): a red "No totems" chip on the server's tile and page, and a read-only SERVER RULE card on each world default's page there: "No Shatter Totem placement anywhere on this server".

## [0.13.0] - 2026-11-29

Needs BSP-Server Utilities 0.29.0 and BSP-Core 1.29.1 on the game servers for the new KITS parts; with older ones the tab works as in 0.11.0. With mod 0.29.0 each server also says where it can be reached, so server alerts can tell frozen from crashed without an `ALERT_SERVERS` entry. Includes 0.12.0's times without alerts.

### Added
- KITS: a stack the game refuses is outlined in red in the editor, with a "Not saved" line naming the slot and item and PUT BACK AS SAVED; the list is kept to fix (take the stack out or change it) and never sent again as it was. A refused icon outlines the icon box. (D871, D872)
- KITS: when another server changed a kit at the same moment as your change, so yours did not land, the kit is read again and a gold line says so on its page and in the editor ("Changed on another server at the same moment: this is the kit now; your change did not land."), or on the grid for a delete that did not land or a kit deleted meanwhile. It is shown to whoever made the change for ten minutes or until OK, and the panel's log has a line by them. (D874)
- A player's KITS: the next time reads "Again in 4 d 23 h · 3 Dec, 14:00", from BSP-Core's own reckoning. (D873)

### Changed
- KITS and SHOPS: while the game servers are still reading after a restart, the line says the tab tries again every minute and that a failed first read can take up to five minutes to catch up. (D878)

### Fixed
- Server alerts: the "back on after 6 hours of maintenance" email went missing when a page noticed the end of maintenance before the watch did.
- Server alerts: a server that stopped on purpose and never came back lost its open alert (and its back email) when the panel restarted.
- Server alerts: a server with an open "very slow" alert that was restarted and never came back raised no alert.
- Server alerts: an alert whose email had not gone yet (waiting to be grouped, or retrying) was lost on a panel restart; one waiting when alerts were turned off stayed open, so the server was never checked again. Now the first is sent after the restart, and the second is ended so the server is checked again once alerts are on.
- Server alerts: the test email and an alert email sent at the same moment could break each other's connection.
- Server alerts: an old row read again from the servers' table could end the "cannot hear any server" alert.
- Server alerts: one-date restart windows are removed once their date has passed, so they never fill the limit of 50.
- KITS: for 15 seconds after a change, reads go through the server that took it, and a read older than your own last change is read again, so a stale copy is never built on and saved over that change.
- KITS: a list of stacks queued behind another save was sent twice.
- KITS: a refused change by one admin no longer hides who made the change before it, so a clash still reaches the right person; a gift or a reset no longer hides the next change made in game.
- KITS: an old clash no longer clears a later "Saved." or "Deleted."; saving the contents no longer clears a refused icon's mark.

## [0.12.0] - 2026-11-29

Times without alert emails: restart windows, maintenance mode and pausing alerts. Nothing new on the game servers and
no new grant (the panel makes its two new tables in `bsp_panel`).

### Added
- Times without alerts, on WORLDS: a switch in the header (ON, MAINTENANCE with the time left, PAUSED after a confirm
  window), a strip on every tab while alerts are off with ALERTS ON or RESUME ALERTS for Admins and Owners, RESTART
  WINDOWS under the tiles with + ADD WINDOW and a form in place (servers, Every day or weekdays or One date, from and to
  to the minute with the length shown, a note; SAVE greyed with the reason), CHANGE and REMOVE (SURE? for 3 seconds),
  blue tiles and a strip for servers in their window, and WINDOW rows in RECENT ALERTS. Moderators see it all greyed
  with "Admin". While alerts are off no line promises an alert. Restart windows: servers (or all), every day,
  some weekdays or one date, from and to in UK time to the minute, past midnight allowed. Inside its window a server is
  not checked and a grey WINDOW row (no email) records it being down; still down when the window ends, it is checked
  then. Maintenance mode: no alerts for 6 hours (pressed again, 6 more), then on again by itself with an email saying
  so. Pause: no alerts until resumed, only with a confirm, with an email when paused and when resumed. Alerts already
  open stay open and still send their back email. Admins and Owners change them (`/api/alerts/mode`,
  `/api/alerts/window/save`, `/api/alerts/window/remove`), every change in the panel's log; kept in `panel_alert_windows`
  and `panel_alert_mode`, so a pause survives a restart.

### Changed
- A server whose last word was a planned stop more than 5 minutes before the panel started is not alerted for at the
  start; it is watched again once heard.
- A refused sign-in at the mail service says whether the service refused the panel's internet address (allow it in the
  service's settings, Brevo's Authorised IPs) or the login and key; it no longer mentions Gmail.

## [0.11.0] - 2026-11-27

The KITS tab. Works with BSP-Server Utilities 0.28.0 and BSP-Core 1.27.1 or newer (1.27.2 for the answering server's
readiness, kits switched off and waiting counts) on the game servers.

### Added
- KITS, after SHOPS (in More on a phone): every kit as a tile in the kit browser's order, with its icon, first eight
  items, price, how often it can be taken, hidden or first-join, the ranks, servers and conditions it needs, and who took
  it last; OFF kits striped; filters and a search by name, id or item. Servers with kits switched off are named above.
- A kit's page: its contents, the card players see in the kit browser, its rules and its record (taken, last taker,
  players still waiting for it as the answering server counts them, made, last edited).
- For Admins and Owners: NEW KIT and COPY (made off), the on and off switch, GIVE TO… any player the panel knows (through
  the player's own server when kits are on there), DELETE with SURE? and the number still owed it. Each change names the
  kit's stamp; one changed in game since is refused and read again. Every change is a line in the panel's log.
- The editor on a computer: the item browser, the contents as a list of stacks (drop between stacks, drag to move, the
  wheel or the count box for a stack's count, the bin with SURE? to take one out; changes made close together are saved
  as one), and a drawer with KIT (name, description, icon, shown in the browser, price, taken again) and WHO AND WHERE
  (ranks from RankUp's ladder or LuckPerms' groups, servers, conditions, first join). A kit holding items from a mod the
  answering server lacks is only deleted there.
- A KITS section on a player's card: each kit taken, how often and when last, how many wait for them, when they may take
  it again (or never, for a once-only kit), first-join grants by server, kits deleted since; RESET per kit and RESET ALL
  with two confirms.

### Changed
- SHOPS and KITS say when the game servers are still reading the network's shops or kits after a restart, instead of
  saying no server is sending.

## [0.10.1] - 2026-11-27

Sections whose shop is gone, as BSP-Core 1.27.0 keeps them. Works with BSP-Server Utilities 0.27.1 on the game servers
(0.27.0 too, with its older wording).

### Added
- A section whose shop is gone (left by a delete before BSP-Core 1.26.0, or a delete half heard on the network) is
  marked on its tile, "Its shop is gone: off until it is moved". Its page has a MOVE TO TOP LEVEL key, its settings
  offer Top level in INSIDE (the gone shop is named "(gone)"), and once moved it chooses a kind and turns on like any
  shop. Until then its switch and COPY are greyed with "Move it to Top level first".

### Changed
- The demo has such a section (Jams) and, as BSP-Core 1.27.0, no opening time for a shop that is off.

## [0.10.0] - 2026-11-27

Server alerts: an email and a strip on every tab when a game server freezes or crashes. Nothing new on the game servers
(they send their own address in a later mod release; until then the panel's `ALERT_SERVERS` variable gives it).

### Added
- Server alerts. The panel watches every game server's snapshots. A server silent for 20 seconds is checked three times,
  20 seconds apart, with a plain connection to its game port; after the third it is frozen (the port answers),
  crashed (closed), not answering (no answer) or not sending (no address to check). A server that said it was stopping
  has 5 minutes to come back before it is "not back after its restart". One email per outage and one when it is back,
  saying how long it was out; servers silent within a minute of each other share an email. When the panel hears no
  server at all it says so in one email instead of one per server. Slow servers (above `ALERT_SLOW_MSPT` ms a tick for
  5 minutes) only when that variable is set. The alerts are kept 30 days in the panel's database (`panel_alerts`).
- The email settings come only from the panel server's variables in Pterodactyl: `SMTP_HOST`, `SMTP_PORT` (587 or
  465), `SMTP_USER`, `SMTP_PASSWORD`, `ALERT_EMAIL_TO`, optionally `ALERT_EMAIL_FROM`, `ALERT_SERVERS`
  (`Name=host:port`, for the port check) and `ALERT_SLOW_MSPT`. Nothing prints their values. The console's `alerts`
  and `test-email`, and an Owner's test email from the panel (once in 30 seconds, logged).
- The alerts on the pages: a strip above every tab while a server is out (red, with a WORLDS key), restarting on
  schedule (blue) or, on WORLDS, being checked (gold); each WORLDS tile shows its state; RECENT ALERTS under the WORLDS
  grid lists the last 7 days, with the email line and SEND TEST EMAIL for Owners. Pages are told within a second when
  the alerts change.

## [0.9.0] - 2026-11-27

The SHOPS tab. With BSP-Server Utilities 0.27.0 and BSP-Core 1.26.0 on the game servers.

### Added
- The SHOPS tab, after WORLDS (in More on a phone). Every shop on the network as a tile, A to Z: its name and id, on or off, its kind, its cards and sections, whether it is on the Shopping Network, its first four cards, open now or when it opens, what it needs, and one chip per server with its stalls (Market Stalls, Vendor Posts and Stall Displays, counted on the shop at the top of their section; hovering a chip splits them by kind). A search finds shops and sections; chips filter On, Off, Network, Rotating and Offer.
- A shop's page: its sections as a tree (a dropdown on a phone), and three tabs. Cards draws the shop as players see it, by its own cards a row, rows and pages, with section cards that open the section, hidden cards dimmed, locked cards with a padlock, and each card's full settings on hover. A rotating shop shows its whole pool with each card's weight, the cards on show lit, when it changes and its last draws. Stalls lists every server's stalls for the shop or the section, with their own opening hours; a server that has stopped keeps its rows, greyed. Sales gives what players paid in and were paid out over 1, 7 or 30 days, card by card.
- Every rank reads the tab. What is read is kept a minute for everyone and read again when a server says a shop or a stall changed.
- Making and changing shops (Admins and Owners; Moderators see every key greyed with "Admin"). + NEW SHOP asks a name, an id filled from it (said free or taken as it is typed) and the kind, and makes the shop off, opened at its settings. + SECTION on a shop's page asks a name, an id and the item its card shows (searched in the item pictures, or typed), and puts the card at the end of the page. COPY asks a new name and id and lists the sections it copies with the ids asked for them; the copy is made off. The switch on each tile and page turns a shop off (asking once, naming its sections) or on; a section is on and off with its shop. SETTINGS holds every setting on one page: name, kind, where it sits, the Shopping Network, buy only, the style, cards a row and rows, opening hours (always, the real clock or the Minecraft day, with a 24-hour strip), a rotating shop's draw, a special offer's discount and end, what the whole shop needs, and DELETE with two confirms. Each change goes as it is made; changes made quickly one after another wait their turn; a shop changed in game since it was read is not overwritten (the change is refused and the shop shown as it is). Every change is a line in the panel's log.
- The card editor (EDIT on a shop's page or its settings; a computer only). The item pictures down the left, searched by name or id with a chip per creative tab; drag an item onto a card to put it there (the cards after it move along), or click it to add it at the end; without a picture export, an item id is typed. Drag a card onto another to move it, or onto the bin under the page, which asks SURE? REMOVE for three seconds; the drawer's MOVE keys and REMOVE (two taps) do the same without dragging. Clicking a card opens its drawer: CARD (lot size, buy and sell with an empty box for off, paid in pieces or a coin, the price as players see it, instant, hidden, what selling takes, the weight on a rotating shop, a three-line note), LIMITS (stock and sell room for everyone and each player, when each fills again as chips with the number, unit, day and time beside, what is left now, REFILL NOW) and NEEDS (permission, hours played, locked or hidden, the reason). A section's card can be hidden or given needs, and opens its section's editor. Changes that start a card's counts again say so, as in game.
- With BSP-Core 1.26.0 on the game servers and BSP-Server Utilities 0.27.0, the tab works with real shops. Sales show coins in and out per tier beside the pieces, the ten players paid most, and a line when the bank log keeps fewer days than asked; a rotating shop says since when its draw is on show; COPY is greyed on a section (a section is copied with its shop); a server's own stalls are read again only when they change (its `stallsAt`).
- EXPORT on a shop's page downloads the shop with its sections as BSP-Core's import file (format 1), named `<id>-<date>.json`, ready for `config/bsp_core/shops/` and `/bsp shop import`. Every rank.
- From the audit of the SHOPS tab: a text "true" or a 1 sent as on or off is refused (it used to turn the shop off); a price in coins is at most 10,000 coins, also when a card's currency changes; a game server's answer can never write the panel's log; a server whose clock differs from the panel's no longer makes pages read too often or too little; one staff member's reads allowance is never shown to the others; names, notes and log lines lose C1 control characters, line separators and § colour codes; what is being typed is kept when the page is read again (also the card NEEDS tab); a card change waits for the last one, so a double click never moves or removes a second card; windows opened before a change send the shop's newest stamp; a shop's delete warning counts only its own sections; the sales are read once per shop and span; a refill rule clicked again is not sent again.

## [0.8.1] - 2026-11-26

Panel 0.8.1, for the game servers' regions (BSP-Server Utilities 0.26.0 with BSP Region Guard 0.8.0).

### Changed
- The region editor's coin tier is a row of chips, Default then each of BSP Core's Shatter Coin tiers, as the SALE tab in game, in place of a number box. A plot's or open area's "Claims a player may hold here" takes -1 for no limit.
- The global settings' "plots and claims in PvP worlds" has Region Guard's three settings, Follow the config, Allow and Refuse, in place of an on/off box.
- Drawing a plot for sale or an open area on the map says when Region Guard refuses them in that world and why (a PvP world, the world's global region, or the server's config), from what the game server says rather than from PvP alone.
- A save that Region Guard refuses part way (some settings saved, then one refused) shows its message naming what was and was not saved, and the editor reads the region again so the next save is not refused as stale.

### Added
- The WORLDS tab and the map's Regions window read a server's regions again within seconds when they change on that server, in game or from another staff member's page (the game server's `regionsAt`), instead of only every minute. Unsaved edits in the editor are kept.

## [0.8.0] - 2026-11-26

The WORLDS tab: every server's dimensions and its BSP Region Guard regions, and an editor for every setting and flag; the regions on the Map tab, outlined in their colours, with a Regions window; drawing a new region on the map from two points. Tried against `--demo` only: the game servers answer for their regions once BSP Region Guard has its new api (requests SU-RG3 to SU-RG5) and BSP-Server Utilities its region actions; until then a live server's tile says its Region Guard does not answer for regions. Needs no new database grant and nothing new on the game servers to install (`docs/STAFF_PANEL_SETUP.md`, Running it › Updating to panel 0.8.0).

### Added
- The WORLDS tab, between Map and Totems in the menu on a computer, and the first line of More on a phone (the bottom bar keeps its six): every server as a tile with whether it is online (or when it was last heard from, greyed), its players and tick time, PvP worlds marked, its dimensions and its regions counted by kind in their colours (region red, mine gold, plot for sale light green, claim green, open area blue). "Find a region on any server" finds a region by any part of its id or name and opens its server there.
- A server's page: one card per dimension it has loaded, with its counts and GLOBAL SETTINGS ›; the kind chips (kept in this browser); a search by id, name or claim owner; the regions as a table sorted by kind then priority, any column sortable by its heading, with MAP › (the Map tab on that server and world, centred on the region) and EDIT ›; a list on a phone. A narrow page drops the heights, then the parent and the name, so the keys stay in view. A mine's shell is edited with its mine.
- The region editor, a drawer from the right (a full sheet on a phone): its name, id, priority, parent (never one of its own children), kind (between a region, a plot for sale and an open area), both corners, owners and members by name; a plot's price, coin tier and limit, an open area's cost and sizes, a claim's purchase, a mine's block mix (it must add up to 100%), reset time, where players go and RESET NOW ("Sure? Reset"), the global region's world border; then every flag Region Guard lists, by its groups, set ones first, with a search, SET ONLY, and what Inherit gives (a parent's value, the global region's, or the default). Plots, open areas and claims switch the player flags between Visitors, Members and Owners. Changes wait in gold until SAVE, UNDO CHANGES drops them, closing with changes asks "Discard changes?" for three seconds, REMOVE asks "Sure? Remove" for three seconds. A save refused because the region changed in game shows it as it is now; one refused for anything else keeps the changes to put right.
- Admins and Owners change regions; Moderators see every value with the keys dimmed and marked Admin; removing a player's claim is for Owners (the panel reads the region first when it holds no fresh read, so the rule never passes for want of one); a claim, a mine and the global region keep their kind; a mine's shell is removed only with its mine; the global region is never removed. A field that does not read is marked red and holds SAVE back; unsaved changes are never replaced by a read. Every save, removal and mine reset is a line in the panel's log.
- The panel's server side: `POST /api/regions/servers` (the grid), `/api/regions/server` (`server`, `refresh`), `/api/regions/save`, `/api/regions/remove` and `/api/regions/reset`, through the game servers' `regions_list`, `region_save`, `region_remove` and `region_mine_reset` actions (BSP-Server Utilities' `docs/API.md`). Each server's answer is kept a minute and shared by every staff member (a server whose read failed is asked again after 20 s, its error shown meanwhile; a read begun before a change is not kept); the grid asks every server at once, counted as one read. Every field of a change is checked before anything is signed.
- The Map tab's Regions window, beside the players window with its look (see-through, dragged by its strip, sized from its corner, folded with "–", where it is kept in this browser apart from the players window; whichever was touched last is on top; first shown folded at the players window's right edge): the regions of the map shown, by kind, each with its size; a search; kind chips that show or hide a kind's outlines; an eye on every row that shows or hides that region's outline; all kept in this browser. REGIONS in the map's bar shows or hides every outline at once. On a phone the window is a sheet behind its own button under the Players button.
- Each region of the map shown is drawn on BlueMap as a flat see-through rectangle in its kind's colour, seen through the ground (the global region and mines' shells are not drawn). Choosing a region, from its row or by clicking its rectangle, stops following, zooms the map to fit it, draws it as a box of its real heights and opens its card: corners, size and heights, priority, parent, owner, price, cost or next reset, with ZOOM TO FIT, RESET NOW for a mine ("Sure? Reset", Admins and Owners) and EDIT › (the region's editor on the WORLDS tab). The chosen region's box stays while its card is open, even with outlines hidden. Following a player or choosing an offline player closes the card.
- MAP › on the WORLDS tab opens the Map tab on that region's server and world, zoomed to it with its card. A save on the WORLDS tab reads the map's regions again.
- Drawing a new region on the map (Admins and Owners, on a computer): + NEW REGION in the Regions window, or + NEW REGION ON THE MAP on the WORLDS tab (the Map tab opens on that dimension). The window turns into the form (solid, at its full height while drawing): the kind first (a region, a mine, a plot for sale or an open area; claims and the global region are not drawn), then a click on the map for each corner, with the block under the pointer shown as it moves and the outline following it from the first corner. Then handles on the corners and edges move the outline, with its size shown under it; typed corners move it too. The form asks for the id (the next free one is offered: region_1, mine_1, plot_5, …), the name, the priority (10 for a region, 15 a mine, 30 a plot, 5 an open area), the parent (offered: the highest-priority region holding the whole outline) and what the kind needs (a plot's price; an open area's cost a block and its smallest and largest side; a mine's reset time and block mix). Its height is typed (Y from, Y to) or set with FULL HEIGHT (the world's bottom to top) or CLICKED BLOCKS (the two blocks clicked, when BlueMap has drawn the ground there); a mine starts at the clicked blocks, the others at full height. Region Guard's check runs a moment after each change and says why it refuses (an id in use, past the world's height, a plot over another plot, plots in a PvP world); CREATE stays dim until it passes. Esc or CANCEL stops; following a player or opening another map stops too. After CREATE the window is the list again with the new region chosen and its card open. BlueMap's own block popup stays shut on the corners.
- The panel's server side: `POST /api/regions/check` (Region Guard's dry run, counted as a read) and `/api/regions/create` (a line in the panel's log), Admins and Owners, through the game servers' `region_check` and `region_create` actions; every field checked before anything is signed.
- `--demo` has made-up regions of every kind on each demo server, a server that is off (SafeRoom), and the flags Region Guard declares (`tools/gen_demo_region_flags.py`); saves, removals and resets change the made-up regions, with their versions checked; checks and creations follow Region Guard's rules for ids, heights, plots over plots and PvP worlds.

## [0.7.0] - 2026-11-22

Offline players on the Players tab and the Map tab. Needs BSP-Server Utilities 0.18.0 on the game servers and one more database grant (`docs/STAFF_PANEL_SETUP.md`, Running it › Updating to panel 0.7.0).

### Added
- Offline players, the panel's server side: `POST /api/players/offline` (`q` any part of a name, `offset`, `limit` up to 50: everyone who ever joined and is not online now, the most recently seen first, then those with no record by name, with how many in all) and `POST /api/players/seen` (`player`: one player with whether they are online), for every rank. Each comes with where they were last seen (server, world, block, when, and whether it was a logout or the server's last 5-minute record) from the game servers' `bsp_su_seen` (BSP-Server Utilities 0.18.0), which needs one more grant: `GRANT SELECT ON bsp.bsp_su_seen TO 'bsp_panel'@'<host>';`. A place is shown only through a signed copy of that very row (the player, their name, the time, the server, world, block and kind), and an `actionKey` the panel cannot read shows no place at all; a row dated more than a day ahead never holds the top. Without the grant the players are still listed by name, and with game servers older than 0.18.0 the panel says to update them.
- An offline player's head is drawn from the skin last seen while the panel ran.
- Offline players on the Players tab: a grey OFFLINE group under the online groups, the most recently seen first, each with a faded head, the name in light grey, their tags, the server and world they logged off on and how long ago ("12 min", "3 h", "yest.", "4 d", "18 Oct"); "not recorded" last, by name. An Offline tile (a chip on a phone) and "· 1,284 offline" in the count; SHOW 50 MORE (20 at a time on a phone); the group folds and stays folded in this browser. The search box finds offline players by any part of the name too.
- An offline player's card: the same card as an online player's, greyed, with OFFLINE and when they were last seen; where they logged off with MAP ›, said when the server recorded no logout (its last 5-minute record), when nothing is recorded yet, when the record could not be checked, or when that world's map is not shown; Graves, Bank & Market, Message and Ban (no Kick or Teleport); messages, market, bounties, the items from their newest save and notes. A player who leaves while their card is open keeps it, now offline.
- The offline players are read again a few seconds after anyone leaves the network and every minute while shown; someone who logs on moves to their online group at once.
- `--demo` has 90 made-up offline players with places, one crash record and three never recorded.
- Offline players on the Map tab: "Show offline players" under the players window's search (in the list sheet on a phone), kept in this browser, adds a grey OFFLINE part under the servers: the most recently seen first with how long ago ("12m", "3h", "1d") and their world, MORE for the next ones, found by the window's search. Choosing one stops following, switches to the server and world where they logged off, centres on the block and puts their head there in grey, labelled "Name · logged off", until another player is chosen or their card is closed; their card in the corner (a small sheet on a phone) shows when and where, the hotbar from their last save, ITEMS, NOTES and OPEN CARD. A world whose map is not shown leaves the map where it was and says so; a player with no record gets the card without a pin; one who logs on is followed live.
- MAP › on an offline player's card opens the Map tab the same way.

### Changed
- More › Find a player opens an offline player's card on the Players tab (the separate offline page is gone), as do a name tapped in chat, the TOTEMS tab, the market, Bank & Market and Player messages.

## [0.6.0] - 2026-11-22

Private messages to players. Needs BSP-Server Utilities 0.17.0 on the game servers (players need its new modpack: protocol 10) and two more database grants (`docs/STAFF_PANEL_SETUP.md`, Running it › Updating to panel 0.6.0).

### Added
- Private messages to players, the page: a MESSAGES section in every player's card (the Players tab) and on an offline player's page (More › Find a player), under the keys. Staff lines on the right in violet with their writer, the player's on the left, the newest at the foot, a line arriving live lit for 10 seconds; earlier conversations of the last 90 days folded behind "Ended by …" (tap to show); a box of up to 256 characters with SEND (Enter), which keeps the words and says why when a line is refused; "Open since …, started by … · not seen yet" and END CONVERSATION, which asks "Sure? End" for 3 seconds. A MESSAGE key among the player's keys goes to the section, with a red dot while their reply waits.
- More › Player messages: the open conversations, replies waiting on staff first (lit red, with how long), then the rest ("sent 2 h", "offline · not seen it yet"); a tap opens the player at MESSAGES. A red count on More says how many replies wait on staff, kept live.
- `--demo` shows three made-up conversations, and SEND and END work in it.
- Private messages to players, the panel's server side: `POST /api/pmsg` (`id`, `name`: a player's conversations of the last 90 days, the open one with who started it, who is waiting and since when, and whether the player was told), `POST /api/pmsg/list` (the open conversations, those waiting on staff first, the longest wait first, with the count of waiting replies), `POST /api/pmsg/send` (`id`, `name`, `text`, up to 256 characters) and `POST /api/pmsg/end` (`id`, `name`), for every rank. Sends and ends go to the player's own game server, else to the busiest that takes them, and have their own allowance of 30 a minute for each staff member, as in game. An end is in the panel's log.
- The messages are read from the game servers' `bsp_su_talks` and `bsp_su_talk_lines`, which need two more grants: `GRANT SELECT ON bsp.bsp_su_talks TO 'bsp_panel'@'<host>';` and `GRANT SELECT ON bsp.bsp_su_talk_lines TO 'bsp_panel'@'<host>';`. A line is shown only through its signed copy, so nobody with the database alone can put words in anyone's mouth. New lines arrive live on every open page (a `pmsg` event with the waiting count).

## [0.5.0] - 2026-11-21

The TOTEMS tab: who is stealing which totems and how fast. Needs BSP-Server Utilities 0.16.0 on the game servers and one more database grant (`docs/STAFF_PANEL_SETUP.md`, Running it › Updating to panel 0.5.0).

### Added
- The TOTEMS tab, between Map and Staff, for every rank:
  - "Stealing now", counting down each second.
  - The players flagged in the window (FAST or BURST), each with their fastest steal against BSP-Core's time, the shortest gap between two steals and their last steal.
  - BSP-Core's board with the points each player gained or lost in the window (the top 20, then ALL).
  - Every steal with where (MAP › opens the Map tab there, with a pin), when, from whom, the time taken against BSP-Core's time, and the gap since that player's last steal. Failed steals are shown dimmed, with BSP-Core's reason in words.
  - Windows of 24 hours, 7, 30 or 90 days, remembered on each device.
  - A player opens under their row: their points line (a red dot for a FAST steal, gold for a burst, hollow for a failed one), their newest steals, NOTES and PLAYER ›.
- `--demo` shows the tab with made-up steals and points, and a steal every two minutes.
- A steal is FAST when it took fewer server ticks than BSP-Core allows, so lag on a game server never flags an honest steal. A steal is shown only when its row matches its signed copy (the same steal, thief and end), so nobody with the database alone can put a steal under another player.
- The TOTEMS page's server side (the page itself follows): `POST /api/totems` (`days` 1, 7, 30 or 90) and `POST /api/totems/player` (`id`, `days`) for every rank. They give BSP-Core's network board with each player's points gained and lost in the window, the steals running now, every recorded steal (where, who from whom, tier, points, when, how long it took against what BSP-Core gave it, the time since that player's previous steal) and a line per thief. A steal that finished more than 2 s sooner than BSP-Core allows is `fast`, and three completed steals by one player within 10 minutes are a `burst`.
- The board is read from one game server every 30 s (BSP-Server Utilities 0.16.0's `totem_board`), and every change of a player's points is kept in the panel's own new `panel_points` table for 90 days (made by itself on start). Steals are read from the game servers' `bsp_su_steals`, which needs one more grant: `GRANT SELECT ON bsp.bsp_su_steals TO 'bsp_panel'@'<host>';`. Without it the page says so.
- Steals starting and ending anywhere reach open pages at once as `totems` events.
- The board is read from the same server while it answers, from the next able one when it cannot, and never from a server that has only just started. Nobody's points are set to 0 from an empty or cut board. A points save is all or none and never counted twice. Points gained and lost are summed by the database.
- Steals are shown only through each row's signed copy; rows without one are counted as "could not be verified". A steal whose end was missed leaves "stealing now" once its time has run out or a later board does not list it. Bursts and the time between steals also look at the day before the window. The page's answer is kept for 5 seconds, and made once for all open pages after a change. Database errors go to the panel's console, and the page says what to check in plain words.

## [0.4.2] - 2026-11-19

Which maps each server shows on the Map tab, chosen by an Owner. Only the panel changes: the game servers stay on BSP-Server Utilities 0.14.0, nothing in the modpack.

### Added
- `GET /api/maps` and `POST /api/maps/set` (Owners only): every map BlueMap has drawn, by server, shown or hidden; a change of one map or a whole server's (ALL, NONE) saved together, with the last change's who and when. Every change, refusal and failed save is in the panel's log.
- `/map/settings.json` leaves the hidden maps off its list, and a hidden map's files are refused, so a hidden map is not reachable by its address. Open pages get a `maps` event after a change. A map nobody chose is shown.
- The panel's database makes a `panel_maps` table by itself on start.
- `/map/` refuses an address with a `.` segment, so a hidden map cannot be reached that way either.
- Map tab, for Owners: a violet MAPS key on the bar opens a sheet over the map's right side (from the bottom on a phone) listing every server with a chip per map; a tap hides or shows that map at once, ALL and NONE do a whole server, the line under the list says what was saved with UNDO for that change, a failed save turns the line red and leaves the map as it was, and the foot names the last change. With every map hidden the Map tab says "No maps are shown.", with the MAPS key for Owners.

### Changed
- Map tab: an Owner's change reaches every open page within moments, without a reload. Anyone on a map that gets hidden moves to that server's Overworld (or the first map shown) with the line "That map was hidden by an Owner."; the Owner who hid it reads it in the sheet's saved line. A map shown again is on the keys at once.
- Map tab: choosing another server in the picker keeps the dimension when that server shows it (Nether to Nether), else its Overworld.
- Map tab: opens on the map you looked at last in this browser.
- Map tab: following a player into a dimension with no map shown says "which has no map shown".

## [0.4.1] - 2026-11-19

The Map tab's players window and the chat's width. Only the panel's pages change: the game servers stay on BSP-Server Utilities 0.14.0, nothing in the modpack.

### Changed
- Map tab on a computer: the players float over the map in a see-through window instead of a column beside it, so the map has the room. It starts top-left under the bar, a third of the page high; drag it by its PLAYERS strip, size it from its corner (a fifth to two-thirds of the page high, the size shown while dragging), fold it to the strip with "–". It turns solid while over the followed player's card, and the last of the two touched is on top. Its place, size and fold are kept in the browser; a smaller browser window keeps it inside the map. Phones are as before.
- The chat beside the pages, on a computer: drag the dotted grip on its left edge to make it wider or narrower (280 px to half the window, the width shown while dragging; a double-click puts it back to 360 px); the width is kept in the browser and is the same on every tab. Dragged under 280 px it folds away into the CHAT tab, on wide screens too, and the page takes the room; CHAT brings it back at its width. The CHAT tab sits on the chat's edge on every computer screen, and the followed player's card on the Map tab starts a little further in so the tab never covers it. A smaller browser window narrows the chat to half the window without forgetting its width.

### Fixed
- Map tab: after choosing another server in the picker, the Overworld, Nether, End… keys stayed those of the server before (the picker kept the keyboard's focus and the bar was not drawn again while it had it), so the lit key was wrong and a key switched back to the other server's map. The bar is drawn for the chosen server at once, and a key always opens that dimension of the server shown.

## [0.4.0] - 2026-11-19

The Bounty Board (with BSP-Server Utilities 0.14.0 on the game servers, and BSP-Core 1.19.0 there).

### Added
- More › Bounties (with BSP-Server Utilities' bounty actions on the game servers, and BSP-Core 1.19.0 there): the Bounty Board as wanted posters, newest first, with chips (Ending within a day, Staff bounties, With a bonus) and a search by target, placer or hunter; each bounty's screen with its reward, the bonus counting down, the end, the placer, the fee, the hunters and the private notes; BLANK NOTES, +1 HOUR, +1 DAY, +7 DAYS, DAYS… and REMOVE + REFUND / REMOVE, NO REFUND behind one reason; HISTORY of the newest 500 closed bounties with coloured ending chips; + ADD, a bounty paid by the server. A player's sheet shows their bounties and opens the board filtered to them. Every rank reads, notes included; Admins, Owners and Moderators with the BOUNTY power change.
- The BOUNTY power: an Owner gives it to a Moderator from the staff menu ("May add and remove bounties"); a 48-hour login as with the other powers; ended by a change of rank; shown as BOUNTY.
- `/api/bounties`, `/api/bounties/history`, `/api/bounties/players`, `/api/bounties/add`, `/remove`, `/extend`, `/blank`: who may is checked before anything is signed (403 without the power), a reason is required, a change goes to the server the page read from (refused when it has gone) and waits 15 s, every change tried is in the panel's log.
- The panel's database adds a `bounty_power` column to its staff table by itself on start.
- The demo has a made-up Bounty Board.

## [0.3.0] - 2026-11-18

A player's Bank & Market (with BSP-Server Utilities 0.13.0 on the game servers, and BSP-Core 1.18.0 there for the bank calls).

### Added
- A player's Bank & Market page, opened by the Bank & Market key on their sheet (the Players tab, or Find a player for someone offline): their pieces and the coins in their bank; LOG (every row the bank keeps, newest first, 50 at a time, filter chips Payments, Market, Shops, Coins, Staff & refunds; amounts signed from the player's side; a part refund shown with a bar; deposits and withdrawals marked as never refunded), LOTS and REQUESTS. A row opens its refund under it: FULL REFUND or AN AMOUNT, a conversion's coins and pieces apart, a payment also on the other player (on to start; refused for them, the page offers the refund without them), a reason, and a SURE? within 3 s naming what goes out. Lots and requests have CANCEL the same way. Read when opened, on REFRESH and after every answer.
- CANCEL on More › Market for every lot and request, with the same reason and SURE?.
- The BANK power: an Owner gives it to a Moderator from the staff menu ("May refund and cancel"); a 48-hour login as with ITEMS; ended by a change of rank; shown as BANK. Admins and Owners always may; other Moderators look only.
- `/api/bank`, `/api/bank/refund`, `/api/bank/cancel`: who may is checked before anything is signed (403 without the power), a reason is required, a refund or cancel goes to the server the page read from (refused when it has gone) and waits 15 s, one at a time from a page, and every attempt is in the panel's log.
- The panel's database adds a `bank_power` column to its staff table by itself on start.
- The demo (`--demo`) has a made-up bank and market for every player.

## [0.2.1] - 2026-11-11

### Fixed
- Audit of the whole staff panel (2026-11-11, the repository's docs/TESTING.md):
  - The Redis listener took a refused SUBSCRIBE (a wrong password, a Redis user without the channels) as listening, and nothing about Redis was ever printed: every action then said "No answer". It now checks Redis's replies, says each change of state once in the console (`status` shows it any time), never stops for good, and refuses a message over 8 MB.
  - An action is sent only while the panel's Redis listener is subscribed and Redis took it (not through the table alone, which reached listening servers only every 30 s), and not to a game server whose snapshot says its answers cannot reach the panel: each refusal says why and nothing is sent.
  - Each action carries `until`, the moment the panel stops waiting; an UNDO taking items back, a market REFRESH and bans wait 15 s instead of 6.
  - An answer is taken only from the server asked; an action's own fields (an UNDO's, from a game server's answer) never replace who asked, their rank or the server; an UNDO is only ever an items change.
  - Item data typed into an add is taken only when the item pictures list it for that item (the picker's potions and books).
  - The live view goes to the pages at most every 5 s (D251; seven servers' snapshots redrew every page every second), with a named `ping` the page can watch.
  - A server is held by its own snapshot interval and dropped at once when it says it is stopping; a server whose snapshots are not signed with the panel's key is named in the console once an hour; the servers' table error is printed once, not every 5 s; the reason Cloudflare's token was refused is printed once a minute.
  - The database fails a request after 15 s instead of hanging every page; a database that cannot be used at start is said in one sentence.
  - Graves and items are asked of a server whose BSP-InventorySync can answer when the player's own cannot.
  - Chat: a stored row whose uid is not the signed line's is dropped; a signed line sent again live over 10 minutes late is not shown live; the table is read with an overlap so a line written out of order is not missed; invisible format characters become spaces, as in game.
  - Over https the login cookie is `__Host-bsp_panel`, which no other page of the domain can set.
  - `panel.properties` is written for a container: `listen.host=0.0.0.0`, `listen.port` empty for Pterodactyl's allocation, the database and Redis hosts asked for (localhost is the container itself); the action key's comment says all it can do.
  - A request that sends its headers slowly is closed after 15 s.
- The panel's own database (D425): accounts, logins, notes and the staff room in `database.panelName` (`bsp_panel`) with a user only the panel has; the shared tables are read through `database.name`. Anyone with the game servers' database password could make themselves Owner before. The guide gives the SQL.
- The panel's own signing key (D426): `signingKey` (Ed25519, only in `panel.properties`) signs every action and the notes counts; game servers check them with `panelKey` (public). Both are written on the first start (or added to an older file). The console's `action-key` prints `panelKey` only.
- Only the Owner lifts a ban on staff (D427); on More › Bans an Admin sees UNBAN and EDIT on a staff member's ban dimmed with "Owner".
- A Moderator with the items power logs in for 48 hours, as Admins do; giving or taking the power ends their open logins (D428).
- Note cards get their author's rank (D320).
- The pages after the audit: nothing redraws under a field being typed in or a chooser being used (the Players tab, the sheet, Teleport, Find a player, the tag picker, chat search, the item picker, the map card); the ban form's BAN works after the reason is typed; chat adds new lines without rebuilding, and scrolls back past 1,500 lines; a watchdog says "Not live" after 45 s without a word from the panel; after a reconnect the notes, chat and staff room are read again; every request gives up after 20 s and says what went wrong in plain words (never a raw error page); sends cannot be done twice; 16 px fields and a ± key for coordinates on phones; the staff ⋯ menu is not cut off on a phone; the gold line no longer covers the "Not live" banner; cosmetic Curios slots are shown; a SURE? keeps the keyboard's focus.
- The setup guides, read step by step against the code: Redis follows BSP-Core's settings; the `[webPanel]` lines edited in place (a second section stops a server); addresses as seen from a container; the allocation on 127.0.0.1 with cloudflared as a service; a Java egg to import; the jar under one name; the setup link opened again after Cloudflare's login; utf8mb4; the full BSP-Core jar; serverIds the same as BSP-InventorySync's and Velocity's; a "Running it" part (the off switch, a leaked key, backups, updates, restarts); BlueMap's resource packs kept by `rsync`.

## [0.2.0] - 2026-11-11

### Added
- Hardened in the audit of phase 5 (2026-11-11): a game server that does not answer is asked once, not by every page in turn (failures remembered 8 s; REFRESH at most once in 5 s); a page never stays on "Counting" after missing a draw's end; a server stuck saying a draw runs never blocks DRAW; the winner card counts the players who were in; the end of a draw always tells the pages once; the live feed never stops for the lottery watch.
- The whole setup, step by step (D333): `docs/STAFF_PANEL_SETUP.md` (also in the vault's User Notes): what to install where and in what order (BSP-Velocity Additions 0.2.0 on the proxy; BSP-Server Utilities, BSP-Core 1.16+, BSP-InventorySync 0.7.0 and BSP-Teleport API 2 on the game servers), the game servers' settings and the action key, the panel's Pterodactyl server with `panel.properties` line by line, Cloudflare Access (Zero Trust Free, One-time PIN, the staff policy, the application, the team domain and AUD tag) before the tunnel (Networking › Tunnels, cloudflared on the node, the published application route), the first Owner, the staff and their ranks, the item pictures and the map, a check list and what to do when something does not work. The README points to it.
- More › Market and More › Lottery (SU-52; D400 to D415, look A of set Y): the Market Board and the Wanted Board on one page under a switch, with the count of each; a lot as a card on a phone (seller with their head and a teal dot when online, the price in pieces, its stacks as slots with their pictures, listed and ends, the server it was listed on) and as one wide row on a computer; a tapped slot shows the item as in the game (a shulker box with what it holds); orders with the item, how many still to go with a bar, the price each and in all, the buyer; a search over item and player names, four sorts, "market read 40 s ago" and REFRESH; BSP-Core's database down said as such, never an empty board. "On the market: 1 lot, 2 orders" on a player's sheet and their Find a player page opens the market filtered to them (a chip with ✕); a seller's or buyer's name opens their sheet, or their Find a player page when offline. The Lottery page: the pot in large gold figures with DRAW beside it (SURE? within 3 s; dimmed with "Admin" for Moderators; dimmed with the reason when the pot is empty or nobody is in), the names in (search, online in teal), the last 10 wins; on a computer in two columns. A draw anywhere counts 5 to 1 in the pot card's corner on every open panel, then the card shows the winner and the pieces for a minute, and a gold line at the top of every page says who drew and who won until it is closed.
- The market and the lottery, the panel's side (SU-51; D400 to D415): `POST /api/market` (every rank; asked of a live server with BSP-Core 1.16, one whose database is connected first, then the busiest; kept 30 s for every page; `refresh` asks again at once with BSP-Core reading its database first; BSP-Core's database down answered as such, never as an empty market), `POST /api/lottery` (every rank; kept 3 s; with the network's draw when one is counting), `POST /api/lottery/draw` (Admins and Owners; 403 for Moderators; on the busiest server whose database is connected; in the panel's log). The live feed carries each server's `market` and, while a draw counts anywhere, `lottery` (phase, since, server); a draw beginning and its end (the winner and pieces, or that it ended without one) go to every open page as `lottery` events, with who drew when it was drawn from the panel. `--demo` has a made-up market, lottery and a draw that counts down.
- Hardened in the audit of phase 4 (2026-11-11): the map's card keeps what is being typed and its scroll through live updates; following survives BlueMap replacing a marker; map switches can never hang; pins and their box as intended; BSP-Teleport asked at most every 30 s for the pins; only BlueMap's own page and scripts run at `/map/`; the setup's config copy replaces instead of nesting (the repository's docs/TESTING.md).
- The map's setup (SU-49; D379 to D385, D388, D397, D398): `docs/STAFF_MAP_SETUP.md` (BlueMap 5.29's own Pterodactyl server on Java 25, the read-only mounts, the panel's `map.root`, the first run as the trial, what to do afterwards) and `tools/gen_bluemap.py`, which writes BlueMap's whole configuration: a flat map of every server's overworld, Nether and End and of other modded dimensions in use (never the storage grids), everything generated drawn, BlueMap's own web server off. Map names are `<server>__<dimension>` with only letters, digits and `_` (BlueMap turns anything else in a map's name into `_`).
- The Map tab on a phone (SU-48; D393, D395 R4): the map fills the screen between the top and the tabs, with the server and its dimensions above it; a players button opens everyone online as a sheet (a tap follows them); the followed player is a sheet from the bottom, small at first (where they are, stats, Items, Notes, Stop following), a tap on its bar pulls it up for everything (hotbar or items, Teleport, Graves, Kick, Ban, notes).
- The Map tab on a computer (SU-47; D389 to D395): everyone online by server on the left (a search; the one you follow in gold), BlueMap's map in the middle with the panel's own bar over it (the server, its dimensions, the pins to show, "Following …" with ✕ and "centre" after you move the map yourself); a tap on a name or a head follows that player, across servers and dimensions (the map goes with them and a gold line says so), with a dotted gold trail of their last 2 minutes; their card over the map, to drag: where they are ("underground" below y 50), stats, effects, the hotbar, ITEMS for everything (as on the Players tab), NOTES, STOP FOLLOWING, TELEPORT, GRAVES, KICK, BAN. A tapped warp or spawn pin opens a box with "Move <player> here" for the player followed. A followed player who leaves shows greyed where they were last with the time, and is followed again if back within 10 minutes. The panel's pages may frame only the panel itself.
- The map's live data (SU-46; D259, D386): BlueMap's page at `/map/` gets everyone online from the panel's own feed, each on the map of their server and dimension (map ids `<server>_<dimension>`, docs/API.md), with their heads from their skins, moving every few seconds; warps and spawns as pins (portal warps in a set hidden at first), labels made safe; BlueMap's live stream refused so its page keeps asking. Graves as pins wait for BSP-InventorySync to list every grave (request SU-IS4).
- The map's files (SU-45; D259, D381, D382, D397): with `map.root` in `panel.properties` set to BlueMap's web folder (mounted read-only from BlueMap's own server), the panel serves BlueMap's page and map at `/map/`, behind the panel's login: BlueMap's `.gz` files sent as gzip, tiles not drawn yet answered with nothing (204), unchanged files not sent again; looser page rules on `/map/` only (BlueMap's page needs them), framed only by the panel itself; no path out of the folder, links leading outside refused. A login is believed for 30 seconds on map files (forgotten at logout), so a view's hundreds of tiles do not each read the database.
- Chat (D304 to D313): every game server's public chat, live, with each server's name and colour, a divider for each day, the player's name to tap for their sheet; lines naming you or asking for staff ("staff", "admin", "mod", "help") marked red and counted on the Chat tab's badge (a dot for other new lines); older lines when scrolled to the top, back to 30 days; search by words, player, server and day, a result shown among the lines around it. Speaking as "[Staff] <name>" (every rank) or "[Server]" (Admins and Owners), to one server or the network: one signed action per server, the line shown at once with "✓ N servers", and a server that did not answer named with RETRY. 256 characters of plain text. Lines arrive through Redis and are read from `<prefix>web_chat` every 3 seconds for anything Redis missed; lines older than 30 days are dropped every hour. On a phone the Chat tab; on a computer the column on the right (over 1300 px always open, 900 to 1300 px behind the CHAT button). Every line said is in the panel's log.
- The Staff tab (D314 to D319, D327 to D329): one live staff room for everyone on the panel, with each person's rank and a divider for each day, "@Name" lit when it names you; your own line can be deleted for 5 minutes (a long press or right click; "deleted" stays in its place), an Owner deletes any. Messages to one staff member or to all staff, waiting until they next open the panel: unread ones with a teal edge, GOT IT, REPLY under the message (which marks it read), + NEW MESSAGE (up to 1000 characters); your own show "Read 21:40" or "Read by 4 of 6" with the names on a tap; your own deleted within 5 minutes, an Owner's any time. The Staff tab's badge counts unread messages and room lines naming you (a dot for other new lines). On a phone ROOM and MESSAGES under one switch; on a computer side by side. Kept 30 days; a message somebody has not read is kept until they have (or their account is removed). New tables `<prefix>panel_room`, `<prefix>panel_messages`, `<prefix>panel_reads`. Deletions are in the panel's log. Nothing of it reaches the game.
- A player's items (SU-39; D256, D279, D336 to D338, D360, D372): in the sheet or card, laid out as the game's inventory screen (armour on the left, the player's head, Curios and the offhand on the right, the 27 slots and the hotbar), the ender chest, Curios beyond three, backpacks and danks folded below with where each sits ("on Curios Back", "inside Shulker Box"), "removals only while offline" or "read only (linked)" where BSP-InventorySync says so; a locked Shatter Totem marked. Live, with its age, and read again every 15 seconds while the sheet is open (and on ↻); an offline player's items from their last save, with its age and server. A tapped slot opens a game-style tooltip (name, enchantments, durability, lore, a shulker box's contents, the item's id and slot). Until the picture export exists, items are grey tiles with two letters and names made from their ids. More › Find a player: anyone who ever joined by the start of their name, online ones first; an online player opens on the Players tab, an offline one on the page with their items, Graves and notes. Reads have their own allowance, 30 a minute per staff member, apart from the 10 actions.
- Adding and removing items (SU-40; D257, D335, D339, D342, D343, D361, D363, D371): + ADD on the inventory and on the ender chest, backpacks and danks that take items (an item id such as `create:brass_ingot` or just `diamond`, and 1, 16, 32, 64 or a typed count up to 6400), REMOVE in a slot's tooltip (1, half or ALL), each with a second tap (SURE?). The game server's answer shows under INVENTORY with UNDO and the minutes left (5 minutes; the same staff member only; an UNDO cannot put back a removed backpack, and a re-added item may land in another slot); the changed slots are outlined gold until the next read; an offline player's view says changes reach them at their next login. Admins and Owners always; Moderators when an Owner ticks "May add and remove items" in their ⋯ menu on the staff page (a gold ITEMS mark beside their rank; new column `items_power` in `<prefix>panel_staff`, added to an older table at start). Others see the keys dimmed with "Admin or ITEMS". Every change and every power given or taken is in the panel's log. Sent to the player's server, once more to the server named if they moved.
- Item pictures and the picker (SU-41; D271, D340, D341, D360, D373): the newest export from an admin's `/su icons`, read from the shared database every minute, checked whole (SHA-256), unpacked in memory (only its two lists and its pictures, size-limited). Items show as their game pictures with their English names and enchantment names (two-letter tiles and names made from ids when an item is not in it, or before any export); + ADD opens the creative picker: the tabs along the top, a search by name or `@mod`, slots, the chosen item with its count, ADD with a second tap; potions and other variants keep their data. More › Items: the export in use (items, tabs, who made it, when, mods, size), a row of pictures, how to make a fresh one, the last five exports. The browser keeps the pictures (a day for the list, a week for the sheets, a new address for each export). `--demo` has made-up pictures.
- A grave's items on the Graves page (SU-42; D298, D301, D302): each grave's stacks as slots like a chest with their pictures, a tap for the name, enchantments, durability and what a shulker box holds; backpacks and danks inside the grave below it with the slot they are in. Read as the page opens (every rank); the counts with a reason when they cannot be listed.
- Teleports (SU-43; D258, D344 to D349, D364 to D366, D374): TELEPORT in a player's sheet or card opens SPAWN (each server's `/setspawn` point), WARP (by server, restricted ones marked, portal warps folded at the end), PLAYER (everyone online by server, with a search) and COORDS (server, world, x, y, z filled with where they stand; "on the ground" on their own server only; the middle of the block). One tap moves them; the answer below. GO TO THEM and BRING THEM TO ME at the top when your own account is in game. TELEPORT greyed with "arriving on <server>" while they arrive, or where BSP-Teleport does not answer. Every rank; each move in the panel's log. The warps and spawns are read from a game server and kept 30 seconds.
- Network bans (SU-44; D255, D350 to D359, D367 to D370, D375, D376): BAN in a player's sheet or card for Admins and Owners (dimmed with "Admin" for Moderators; with "Owner" on a staff member for an Admin): the screen the player will get, previewed as you type; 1 hour, 1 day, 7 days, 30 days, custom days and hours, or permanent; the reason they read (160 characters) and a note only staff read; their earlier bans in gold. BAN, then SURE?, then LAST CHECK with their name typed (checked again by the panel). Staff (a panel account or a staff role in game) are banned by the Owner alone; an Owner by nobody. More › Bans: ACTIVE and PAST, a search by name, + BAN for any name who joined, UNBAN with SURE?, EDIT (keep the end or a new length, the reason, the note); past bans kept for good with who lifted them. Every ban, change and lift in the panel's log. `--demo` has made-up bans.
- Hardened in the audit of phase 3 (2026-11-10): a ban on staff is changed by the Owner alone, and the ban form says before the two checks when a player is staff; an UNDO is spent at once (never twice) and kept when the game server changed nothing; a grave's items read one grave at a time; a broken picture export read once, on its own thread; a rank change ends the items power (the repository's docs/TESTING.md).
- Player notes and tags (D266, D267, D320 to D326, D330 to D332): tags beside names on the Players list, the sheet and card, chat lines, search results and the Graves page (two, then "+1"; all in the sheet), + TAG in the sheet opening a picker (tick from the list, or type a new one, which joins the list grey until an admin colours it); any staff member puts tags on and takes them off. Notes as a section of the player's sheet, seen by every staff member with author and time; the author or an Admin edits ("edited", the earlier words kept in the panel's log) or deletes (a second tap); plain text up to 1000 characters. More › Tags: the tags typed by staff waiting for a colour, then the list with how many players carry each; Admins and Owners colour, rename and remove (a second tap). Every note and tag change is in the panel's log. Each online player's notes count goes to the game servers (signed `web_notes`, about every 30 seconds and at once on a change) for the hover in game. New tables `<prefix>panel_notes`, `<prefix>panel_tags`, `<prefix>panel_player_tags`.

## [0.1.0] - 2026-11-09

### Added
- The panel program (0.1.0, not released): Cloudflare Access checked on every request; staff accounts with three ranks; the first Owner from the console; one-time setup links (15 minutes) with a password, an authenticator QR code and ten backup codes; logins of 7 days (Moderators) or 48 hours (Admins, Owners); five wrong tries lock for 15 minutes; Owner resets; the live feed of the game servers' players from Redis, or the database when Redis is down; the login, setup and More pages; the phone layout with tabs at the bottom and, from 900 pixels wide, the menu on the left with staff online; `--demo` for a look on one computer.
- The Players tab: on a phone the servers as chips, the players grouped by team (or by server) in cards that fold, each with their head, AFK, staff and game-mode marks, where they are, ten hearts and their armour and hunger (LOW at 3 hearts or less), and a sheet from the bottom with the stats as the game's icons, XP, air under water and potion effects; on a computer the server tiles, the teams in one to three columns by width, compact rows and the player as a card to drag that keeps its place. A search box. Players' heads cut from their skins, fetched from Mojang by the panel and served from its own address.
- Actions: Kick in a player's sheet or card (every rank; a reason, then a second tap within 3 seconds) and the Broadcast page under More (Admins and Owners: chat line or title with `|` for the subtitle, colour, one player or everyone, one server or all, `&` codes; the line or title drawn as the game shows it while typing; SEND with a second tap). Signed with `actionKey` (made on the first start, added to an older `panel.properties`; the console's `action-key` prints it for the game servers), sent through Redis and the notices table, the game server's own answer shown. Every action in the panel's log.
- Graves (D295 to D302): a Graves page under More (any player who ever joined, by name, online or not) and a Graves key in a player's sheet or card; each grave from every server, newest first, marked in the world, not placed or put away, with its place, age, XP and its stacks as slots; RETURN (Admins and Owners, a second tap) on graves that may be returned, sent to the server the player is on (once more to the one named if they moved); the items once BSP-InventorySync can list them (SU-IS3).
- A second audit the same day: snapshots must name the server they came from and be under a minute old; graves are asked of a server whose BSP-InventorySync can answer; a return is sent on only to a server sending to the panel; a page replaced by a newer one stops and offers to reconnect (no loop); pages still closing count against the limits; the Graves page never draws over another tab; heads fetched within 10 s in all, any case of hex, no other port; the panel's tables in utf8mb4.
- Hardened in the audit of 2026-11-09: one change at a time per account, live pages that stop reading dropped, action limits, signed snapshots and answers only, head fetch caching, the reconnect banner, and more (the repository's docs/TESTING.md).
