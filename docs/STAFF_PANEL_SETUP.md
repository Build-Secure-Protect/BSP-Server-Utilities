# Setting up the BSP staff web panel

Every step, in order, from nothing to staff using the panel on their phones. Each step says where to click or what
to type, and what you should see. Nothing is assumed: words that may be new are explained in **Words used here**. The
map (BlueMap) has its own guide, [STAFF_MAP_SETUP.md](STAFF_MAP_SETUP.md), for later (part 13).

Set aside **an evening**. Part 3 restarts every game server, so choose a quiet hour for that part.

## How it fits together
- Each game server runs **BSP-Server Utilities** (this mod). Every 5 seconds it sends its players (where they are,
  their health and so on) to the panel through the network's **Redis**, and it carries out what the panel asks (kick,
  ban, teleport, items, chat, the lottery draw) once it has checked the panel's signature.
- The **staff panel** is a small Java program that runs as its own server in **Pterodactyl**, like a game server but
  without Minecraft. It keeps its staff accounts, notes and staff chat in a **database of its own** on the network's
  **MariaDB**.
- Nobody reaches the panel directly. **Cloudflare** carries `https://staff.buildsecureprotect.com` to it through a
  **tunnel**, and **Cloudflare Access** lets through only the staff emails you list. Then the panel asks for its own
  password and a code from an **authenticator app**. No port is opened on your router.

```
phone / computer ──https──> Cloudflare (Access: staff emails only) ──tunnel──> cloudflared (on 192.168.1.25)
                                                                                     │
                                                            the panel (Pterodactyl, 172.18.0.1:8100 on 192.168.1.25)
                                                                                     │ MariaDB and Redis (192.168.1.25)
                                                  game servers (BSP-Server Utilities) ┘
```

## Words used here
- **Pterodactyl panel**: the website where you manage your servers (create, start, stop, files, console).
  **Admin area**: the part only you see, through the cog or "Admin" link at the top right of the Pterodactyl panel.
- **Node**: one physical machine that runs servers for Pterodactyl (its program there is called **Wings**). Your
  network has servers on four machines: `192.168.1.25`, `.26`, `.27` and `.28`. MariaDB and Redis are on
  `192.168.1.25`, so the panel goes there too.
- **Allocation**: an address and port Pterodactyl gives a server, such as `127.0.0.1:8100`.
- **pterodactyl0**: the small private network Pterodactyl makes on each machine for its containers, normally
  `172.18.0.1` for the machine itself and `172.18.0.x` for the containers. Pterodactyl puts a server with a
  `127.0.0.1` allocation on `172.18.0.1` instead: only that machine and its containers can reach it.
- **Egg**: a Pterodactyl template saying how to start a kind of server (which program, which Java).
- **Container**: the closed box Pterodactyl runs each server in. Inside it, `localhost` means the box itself, not the
  machine around it. That is why addresses here are written out (`192.168.1.25`).
- **Console**: the black text window on a server's page in Pterodactyl. You can type commands into it.
- **File manager**: the Files tab on a server's page in Pterodactyl, where you upload, edit and delete files.
- **SSH / shell / terminal**: typing commands on a machine from another one. On your Mac: open **Terminal**
  (Applications › Utilities › Terminal) and type `ssh <your user>@192.168.1.25`, where `<your user>` is the login
  you use on that machine (the one you installed Pterodactyl with). It asks for that user's password. Type `exit` to
  leave.
- **sudo**: put in front of a command on the node to run it as the machine's administrator. It asks for your password.
- **MariaDB**: the network's database (the same thing as MySQL for our purposes). **Redis**: the network's fast message
  service, which the servers use to tell each other things at once.
- **Cloudflare Zero Trust** (also called **Cloudflare One**): the part of Cloudflare that controls who may open an
  address. **Access application**: one protected address. **Policy**: the list of who may come in.
- **cloudflared**: Cloudflare's small program that holds the tunnel open from your node to Cloudflare.
- **Authenticator app**: a phone app that shows a new 6-digit code every 30 seconds (Google Authenticator,
  Microsoft Authenticator, 1Password, Aegis...).

## Your network's values
The steps use these values. They were read from older copies of your servers' files, so **check each against the live
servers before you start** (the right-hand column says where), and use the live value wherever it differs.

| What | Value | Where to check it on the live servers |
|---|---|---|
| Machine for the panel, MariaDB and Redis | `192.168.1.25` | where MariaDB and Redis run (the next two rows) |
| MariaDB | `192.168.1.25`, port `3306`, shared database `bsp`, the game servers' user `bsp` | a game server's `config/bsp_core-network.toml`, `[database]` (host, port, database, user) |
| BSP-Server Utilities' table prefix | `bsp_su_` | a game server's `config/bsp_server_utilities-network.toml`, `[database]` `tablePrefix` (part 3, step 4's `su status` shows it too) |
| Redis | `192.168.1.25`, port `6379`, no TLS; its password is in every game server's `config/bsp_core-network.toml`, `[redis]` `password` | the same file, `[redis]` |
| Redis channel | `network` | a game server's world folder › `serverconfig/bsp_server_utilities-server.toml`, `[storage.redis]` `channel` (not BSP-Core's `bsp_core` channel); `su status` in part 3 shows `channel bsp_su:<this>` |
| The panel's address | `https://staff.buildsecureprotect.com` | your choice |
| Pterodactyl's address (the MODS tab's `PTERO_URL`, part 15) | `https://panel.buildsecureprotect.com` (through Cloudflare, no Cloudflare login on it; `.25` does not serve it on `http://` or `https://192.168.1.25`) | the address you open Pterodactyl at; part 15, step 7's `curl` must answer `401` |
| The panel's port on the machine | `8100`, on pterodactyl0's address (normally `172.18.0.1`; part 6, step 2 checks it) | part 5, step 3 |
| Server names | `BSP-Spawn`, `BSP-SafeRoom`, `BSP-Sanctuary`, `BSP-Frostwarf`, `BSP-Boulderbrook`, `BSP-Moongrove`, `BSP-Stormfall` | the proxy's `velocity.toml`, `[servers]`; each must equal BSP-Core's `serverId` on that server (part 3, step 4) |

If a value differs (another host, user or channel), use the live one everywhere the steps show this one.

Keep a private note open (not a chat, not a screenshot you share) for the passwords and keys you will make: the
panel's database password (part 5), the two keys (part 7), and your panel password and backup codes (part 11).

## 1. Get the jars ready (on your Mac)
You need these files. They are already built on your Mac:

| File | Where it is on your Mac | Where it goes |
|---|---|---|
| `bsp-server-utilities-0.19.0.jar` | `Github/BSP-Server Utilities/build/libs/` | every game server's `mods/`, and the players' modpack (**a new modpack**: 0.19.0 speaks protocol 11, so 0.18.0 and older no longer join) |
| `bsp-core-1.19.2.jar` (**not** the `-slim` one: it has no database driver) | `Github/BSP-Core/build/libs/` | every game server's `mods/`, and the modpack |
| `bsp-inventorysync-0.8.1.jar` | `Github/BSP-InventorySync/build/libs/` | every game server's `mods/`, and the modpack |
| `bsp-teleport-3.9.0.jar` | `Github/BSP-Teleport/build/libs/` | every game server's `mods/` |
| `bsp-staff-panel-0.19.0.jar` (the panel's newest) | `Github/BSP-Server Utilities/staff-panel/build/libs/` | the panel's own server (part 6) |

1. **The players' modpack.** A player can join only when their game's BSP-Server Utilities and BSP-Core speak the
   same network protocol as the server, exactly: BSP-Server Utilities 0.19.0 and newer speak protocol 11 (0.17.0 to 0.18.x: 10; 0.15.0 to 0.16.x: 9; 0.12.0 to 0.14.x: 8), BSP-Core
   1.19.0 and newer protocol 15 (1.18.x: 14). Anyone else is turned away, told the mod's version differs.
   - First look at what you have now: the `bsp-` file names in a game server's `mods/` and in the published pack.
     If both already have these versions (or others with the same protocols), there is nothing to do here.
   - If the servers' protocols are the same as these jars', put the new jars (the first three rows) into the
     modpack and publish it now, so players update before the servers change.
   - If they differ, publish the pack in the same quiet hour as part 3: a player who updates before their server
     does is turned away from it, as is one who has not updated after.
2. **Velocity Additions on the proxy.** A kick from the panel needs Velocity Additions' **network kick**, which
   needs **BSP-Velocity Additions 0.2.1 or newer** on the proxy (every jar from 0.2.1 to 0.3.4 has it; a jar named
   `bsp_velocity_additions-0.2.0.jar` may not). Check: open the proxy's server in Pterodactyl, then **Console**, and
   look at its start (or restart it at a quiet moment). Three cases:
   - It says `Network kicks: on, listening on bsp_server_utilities:proxy (BSP-Server Utilities)`: nothing to do.
   - It says `networkKick.enabled is false; ...`: **Files** › `plugins/bsp_velocity_additions/config.toml`, set
     `enabled = true` under `[networkKick]`, **Save Content**, restart the proxy.
   - It says neither: the proxy runs a build older than 0.2.1, without the network kick.
     A newer one is on your Mac in `Github/BSP-Velocity Additions/build/libs/` (the `bsp_velocity_additions-*.jar`
     there, 0.2.1 or newer). Proxy › **Files** › `plugins/`: delete the old `bsp_velocity_additions-*.jar`, upload
     that one, restart the proxy, and check for the `Network kicks: on` line. It also brings Velocity Additions'
     other changes since the old jar (its `CHANGELOG.md` lists them), untested on your proxy.
   Without this, a kick may move a player to another server instead of off the network.

## 2. Back up first
On each game server, before changing anything: Pterodactyl › the server › **Backups** › **Create Backup** (if your
servers have backups enabled), or at least download its `config/` folder and its world's `serverconfig/` folder from
**Files**. And the database: on `192.168.1.25` (part 5, step 1 says how to get there),
`umask 077` (so only you can read the files you make next), then `sudo mariadb-dump --single-transaction bsp > bsp-before-panel.sql`
(if `mariadb-dump` is not found: the same with `mysqldump`; if `sudo mariadb` needs a password in part 5, step 2, add
`-u root -p` after `mariadb-dump`; if MariaDB runs in Docker,
`sudo docker exec <its name> sh -c 'exec mariadb-dump -uroot -p"$MARIADB_ROOT_PASSWORD" --single-transaction bsp' > bsp-before-panel.sql`,
which reads the root password inside the container so it is never typed).
The file holds the shared tables: keep it private. Check it: `ls -l bsp-before-panel.sql` must start `-rw-------`
(only you); if it shows more letters (`-rw-rw-r--`: `umask 077` was not typed in this window first),
`chmod 600 bsp-before-panel.sql`. And `tail -n 1 bsp-before-panel.sql` must say `-- Dump completed on ...`, or the
dump stopped part way.

## 3. Update every game server (quiet hour)
Do this for each of the seven servers. One at a time is fine: the others keep running. A server whose `mods/`
already holds every jar of part 1 at that version needs no stop: start it at step 4. If the proxy's
`velocity.toml` lists any other server (a test server, for example) that runs the BSP mods on the same database,
update its jars the same way (steps 1 to 3) so it matches the others, and leave its `webPanel` off (skip step 5)
unless you want it in the panel too.

1. Pterodactyl › the server › **Console** › **Stop**. Wait until it says it is offline.
2. **Files** › `mods/`. Tick the old `bsp-server-utilities-*.jar`, `bsp-core-*.jar`, `bsp-inventorysync-*.jar` and
   `bsp-teleport-*.jar` and **Delete**. Then **Upload** the four new jars from part 1 (the panel's jar never goes here).
3. **Console** › **Start**. Wait until it says `Done`. This first start writes the new settings into the config files.
4. Type in the console (no slash in the console): `su status`. It prints about twenty lines; the ones that matter
   here are its first two (`This server:` and `Shared storage:`) and its last two (`Staff web panel:`). If the console
   is hard to read, **Files** › `logs/latest.log` holds the same lines: search it (⌘F) for `This server:`. Find these lines:
   - `Shared storage: mysql 192.168.1.25:3306/bsp as bsp, prefix bsp_su_, this server 'BSP-Frostwarf', ...` and, at its
     end, `redis 192.168.1.25:6379, channel bsp_su:network: connected; sent N, received N, not sent N`. The name in quotes must be this server's
     Velocity name. If it says `Records are kept on this server only`, or Redis is `down` or missing, stop here: see
     **When something does not work**.
   - `Staff web panel: off (webPanel.enabled in config/bsp_server_utilities-network.toml).` That is expected for now.
5. **Files** › `config/` › `bsp_server_utilities-network.toml` (click it to edit). Find the section that starts with
   the line `[webPanel]`. **Edit the lines in that section; never add a second `[webPanel]` line**, because a file
   with two stops the server from starting. Change `enabled = false` to `enabled = true`. Leave `actionKey` and
   `panelKey` empty for now (part 7). Optional: `banAppeal = "Appeal on our Discord: discord.gg/..."` (one line shown
   to banned players; use the same on every server). **Save Content**.
6. Within a few seconds the server reads the file again by itself (no restart). `su status` now says
   `Staff web panel: on, sending this server's players every 5 s; nothing sent yet.` and
   `Staff web panel: nothing is sent and no action is taken until webPanel.actionKey is set.` Expected until part 7.

## 4. The proxy's server list (nothing to change, a check)
The proxy's `velocity.toml` `[servers]` names (`BSP-Spawn`, `BSP-Frostwarf`, ...) must be the same as each server's
name in the `su status` line of part 3 (BSP-Core's `storage.serverId`), and the same as BSP-InventorySync's
`serverId` (empty means BSP-Core's; its start line `BSP-InventorySync: sync started as "BSP-Frostwarf"` in
`logs/latest.log` shows the one it uses). They are on your network today; this is only to know why it matters: the
panel follows a player who moved by those names.

## 5. The panel's own database (on 192.168.1.25)
The panel keeps its staff accounts, logins, notes and staff chat in a database of its own, with a database user only
the panel has. The game servers' database password sits in every game server's files; whoever has it must not be able
to make themselves Owner of the panel.

1. On your Mac, **Terminal**: `ssh <your user>@192.168.1.25`.
2. Open MariaDB's own command line as its administrator: `sudo mariadb`. You see `MariaDB [(none)]>`.
   - If it says `command not found`, try `sudo mysql`.
   - If that is not found either, MariaDB runs in Docker: `sudo docker ps` lists the containers; find the one whose
     IMAGE says `mariadb` and copy its NAME; then `sudo docker exec -it <that name> mariadb -u root -p` and type the
     MariaDB root password.
   - If `sudo mariadb` says `Access denied`, use `sudo mariadb -u root -p` and type the MariaDB root password.
3. **Where the panel connects from.** The panel runs in a container on this machine, so MariaDB sees it coming from
   pterodactyl0's network, not from `192.168.1.25`. In a second Terminal window, `ssh` to `192.168.1.25` again and
   type `ip -4 addr show pterodactyl0`. The line with `inet` shows an address like `172.18.0.1/16`. Take its first two
   numbers and add `.%`: normally **`172.18.%`**. That is `<host>` below. (If the command says the device does not
   exist, Wings uses another name: `ip -4 addr | grep 172.` shows it.)
   Then check that no login written in the game servers' files is allowed everything: `bsp` (BSP-Core and this mod)
   and any other a plugin or mod on them uses, such as LuckPerms' (`username` under `data:` in a game server's
   `config/luckperms/config.yml`; often `luckperms`). Back in MariaDB, every login there is:
   ```sql
   SELECT user, host FROM mysql.user;
   ```
   Leave out `root`, `mariadb.sys`, `mysql` and `bsp_panel` (if you are doing this again). A `pterodactyl` login
   (host `127.0.0.1`) and a database named `panel` are Pterodactyl's own: never change or drop them (the staff panel's
   database is `bsp_panel`, a different one). For **each** other row, with that row's user and host in place of
   `<user>` and `<its host>` (a user listed with two hosts is two rows); in the answer, replace what is inside
   `IDENTIFIED BY PASSWORD '...'` with `<hidden>` before you share it anywhere (it is the password's hash):
   ```sql
   SHOW GRANTS FOR '<user>'@'<its host>';
   ```
   If a line says `ON *.*` with `ALL PRIVILEGES`, that login can reach every database, the panel's too, and anyone
   who reads a game server's files could make themselves Owner. Change it at a quiet moment (game servers stopped is
   safest). First see which databases exist: `SHOW DATABASES;`. Then, for that login:
   ```sql
   REVOKE ALL PRIVILEGES, GRANT OPTION FROM '<user>'@'<its host>';
   GRANT ALL PRIVILEGES ON <its database>.* TO '<user>'@'<its host>';
   ```
   where `<its database>` is the database that login's config names (`bsp` for `bsp`; for LuckPerms, `database:` in
   the same file). If the list showed other databases
   (not `information_schema`, `mysql`, `performance_schema`, `sys`) that a plugin may use with the same login, add
   one more `GRANT ALL PRIVILEGES ON <name>.* TO ...` line for each, so nothing else loses its access.
4. Make a long new password for the panel (for example, on your Mac in another Terminal window: `openssl rand -base64 24`).
   Note it in your private note. Then, in MariaDB, one line at a time (each ends with `;`), putting your password and
   `<host>` in:
   ```sql
   CREATE DATABASE bsp_panel CHARACTER SET utf8mb4;
   CREATE USER 'bsp_panel'@'<host>' IDENTIFIED BY '<the new password>';
   GRANT ALL PRIVILEGES ON bsp_panel.* TO 'bsp_panel'@'<host>';
   GRANT SELECT ON bsp.bsp_su_players TO 'bsp_panel'@'<host>';
   GRANT SELECT ON bsp.bsp_su_bans TO 'bsp_panel'@'<host>';
   GRANT SELECT ON bsp.bsp_su_web_servers TO 'bsp_panel'@'<host>';
   GRANT SELECT ON bsp.bsp_su_web_items TO 'bsp_panel'@'<host>';
   GRANT SELECT ON bsp.bsp_su_web_item_parts TO 'bsp_panel'@'<host>';
   GRANT SELECT ON bsp.bsp_su_steals TO 'bsp_panel'@'<host>';
   GRANT SELECT ON bsp.bsp_su_talks TO 'bsp_panel'@'<host>';
   GRANT SELECT ON bsp.bsp_su_talk_lines TO 'bsp_panel'@'<host>';
   GRANT SELECT ON bsp.bsp_su_seen TO 'bsp_panel'@'<host>';
   GRANT SELECT, INSERT ON bsp.bsp_su_notices TO 'bsp_panel'@'<host>';
   GRANT SELECT, INSERT, DELETE ON bsp.bsp_su_web_chat TO 'bsp_panel'@'<host>';
   GRANT SELECT ON bsp.bsp_su_web_mods TO 'bsp_panel'@'<host>';
   GRANT SELECT ON bsp.bsp_su_check_setup TO 'bsp_panel'@'<host>';
   GRANT INSERT ON bsp.bsp_su_log TO 'bsp_panel'@'<host>';
   ```
   Each answers `Query OK`. A `GRANT` that says `Table 'bsp.bsp_su_...' doesn't exist` means no game server has run
   0.14.0 yet (`bsp_su_steals`: 0.16.0; `bsp_su_talks` and `bsp_su_talk_lines`: 0.17.0; `bsp_su_seen`: 0.18.0;
   `bsp_su_web_mods`: 0.34.0) (part 3): do part 3 first, then run that line again. The last three are for the MODS tab
   (part 15): reading the servers' mod lists and TRUST MY SETUP, and writing its steps into the Action Log.
   **Paste the password from your note; never retype it** (a missed `/` or `+` is easy). Then check that MariaDB has
   exactly the password in your note (the answer shows nothing secret; paste the password between the quotes):
   ```sql
   SELECT PASSWORD('<the new password>') = authentication_string AS same FROM mysql.user WHERE user='bsp_panel';
   ```
   `1` is right. `0`: set it again, `ALTER USER 'bsp_panel'@'<host>' IDENTIFIED BY '<the new password>';`, and check
   again. (A test login from the machine's own shell, `mariadb -h ... -u bsp_panel -p`, is always refused: MariaDB
   sees it coming from `192.168.1.25`, not from the containers' `<host>` the panel uses.)
5. **Emoji** (a ban reason typed on a phone may hold one). First look at the shared database's character set:
   ```sql
   SHOW CREATE DATABASE bsp;
   ```
   If it already says `CHARACTER SET utf8mb4`, leave it as it is (changing it again would also change its `COLLATE`
   part, the sort order new tables take). Otherwise make it store them:
   ```sql
   ALTER DATABASE bsp CHARACTER SET utf8mb4;
   ```
   Then see whether any of this mod's tables is still in an older character set (an empty answer, `Empty set`, means
   none is):
   ```sql
   SELECT TABLE_NAME, TABLE_COLLATION FROM information_schema.TABLES WHERE TABLE_SCHEMA = 'bsp' AND TABLE_NAME LIKE 'bsp\_su\_%' AND TABLE_COLLATION NOT LIKE 'utf8mb4%';
   ```
   (A game server's start log says the same: `shared tables are not utf8mb4 ... Once, with the servers stopped:
   ALTER TABLE ...`.) If it lists tables, run the `ALTER TABLE` lines from that log line here at a quiet hour with the game servers stopped (they can take a
   minute on a big Action Log): first `USE bsp;` (the lines name the tables without their database), then paste
   those `ALTER TABLE` lines.
6. Type `exit` to leave MariaDB. Stay logged in to the machine for part 9.

## 6. The panel's server in Pterodactyl
1. **A Java egg** (once). Pterodactyl does not come with a plain "run this Java program" egg.
   - In a browser, open <https://github.com/pelican-eggs/generic>, then the `java` folder, then the file
     `egg-pterodactyl-java-generic.json` (the `.json` one; the `.yaml` beside it is for another panel and does not
     import), then **Download raw file**.
   - A nest to put it in: Pterodactyl › Admin area › **Nests** › **Create New**, name `Programs`, **Save**.
   - Admin area › **Nests** › **Import Egg**: choose that file, **Associated Nest** `Programs`, **Import**.
   - Open the imported egg › **Configuration**: set **Stop Command** to `stop`, and under **Start Configuration** the
     started text to `BSP staff panel listening` (the field reads like `{"done": "..."}`: put that text where the dots
     are). This tells Pterodactyl when the panel is up and how to stop it cleanly.
   - In the same tab, **Configuration Files** and **Log Configuration** come in as `[]`: change each to `{}` (curly
     brackets). Pterodactyl 1.x refuses `[]` there, and creating the server in step 3 then fails with "Could not
     establish a connection to the machine running this server". **Save**.
2. **An allocation on 127.0.0.1** (once). Admin area › **Nodes** › the node for `192.168.1.25` (the **FQDN** column
   shows each node's address) › **Allocation**. On the right, **Assign New Allocations**: **IP Address** `127.0.0.1`,
   **Ports** `8100`, **Submit**. Pterodactyl puts such a server on pterodactyl0's address (normally `172.18.0.1`, the
   one you found in part 5, step 3, without the `/16`): it can be reached from that machine (where cloudflared will
   run) and from the containers on it, not from your network or the internet. Note that address: part 9 uses it.
3. **Create the server.** Admin area › **Servers** › **Create New**:
   - **Server Name** `BSP-Staff-Panel`, **Server Owner** you.
   - **Node**: the one for `192.168.1.25`. **Default Allocation**: `127.0.0.1:8100`.
   - **Memory** `1024` MB, **Disk** `2048` MB, **CPU** `100` (one core). Database and backup limits as you like.
   - **Nest** `Programs`, **Egg** the one from step 1. **Docker Image**: choose **Java 17** from the list.
   - **Startup Command**: replace it with
     `java -Xms128M -Xmx512M -Dterminal.jline=false -Dterminal.ansi=true -jar {{JARFILE}}` (without `-Xmx` Java would
     use only a quarter of the memory). The jar's name (**JARFILE** or "Jar File") below it: `bsp-staff-panel.jar`.
   - Untick **Start Server when Installed** (there is no jar to start yet).
   - **Create Server**. Wait until its install finishes (the server page shows it).
   - **Subusers**: none on this server, ever. Whoever can read its files or console can read its keys. And no staff
     member is ever a Pterodactyl admin: every admin can read every server's files, this one's keys included.
4. **Upload the jar.** The server's page (not the admin area) › **Files** › **Upload**: `bsp-staff-panel-0.19.0.jar`.
   Then on the uploaded file, the **⋯** menu › **Rename** to `bsp-staff-panel.jar` (one fixed name, so a later
   update is only a new file with the same name).
5. **First start.** **Console** › **Start**. It prints a few lines and stops by itself with
   `Wrote /home/container/panel.properties: fill in the Cloudflare, database and Redis settings, then start the panel again.`
   That is right: it has written its settings file and made its keys. Pterodactyl then says `Detected server process
   in a crashed state!`, starts it once more by itself, and that run stops with `Fill in cloudflare.teamDomain,
   cloudflare.aud in /home/container/panel.properties, then start the panel again.` and `Aborting automatic restart`.
   That is right too: the panel will not run until part 8 gives it Cloudflare's two values, and the file and its keys
   from the first run are kept.
6. **Back up `panel.properties` now.** **Files** › `panel.properties` › **⋯** › **Download**. Keep the download
   somewhere private (it holds the keys that seal every staff authenticator and sign every action). If it is ever
   lost, every staff member sets up their authenticator again and every game server needs the new key.

## 7. Fill in the panel's settings, and the keys to the game servers
1. **Files** › `panel.properties` (click to edit). Each line is `name=value`. Lines starting with `#` are notes. Set:

   | Line | Set it to |
   |---|---|
   | `listen.host` | `0.0.0.0` (already) |
   | `listen.port` | leave empty: the panel uses the allocation's port, 8100 |
   | `publicUrl` | `https://staff.buildsecureprotect.com` (already) |
   | `cloudflare.teamDomain`, `cloudflare.aud` | **leave empty for now** (part 8 gives them) |
   | `database.host` | `192.168.1.25` |
   | `database.port` | `3306` (already) |
   | `database.name` | `bsp` (already) |
   | `database.panelName` | `bsp_panel` (already) |
   | `database.user` | `bsp_panel` (already) |
   | `database.password` | the password you made in part 5 |
   | `database.ssl` | `false` (already) |
   | `database.tablePrefix` | `bsp_su_` (already) |
   | `redis.host` | `192.168.1.25` |
   | `redis.port` | `6379` (already) |
   | `redis.username` | leave empty |
   | `redis.password` | the Redis password from a game server's `config/bsp_core-network.toml`, `[redis]` section |
   | `redis.channel` | `network` (already) |
   | `map.root` | leave empty (the map comes later) |
   | `secretKey`, `actionKey`, `signingKey`, `panelKey` | made by the panel: **never change them** |

   Each line is `name=value`: no spaces around the `=`, no quotes, nothing after the value. Paste the passwords; never
   retype them. **Save Content**. Do not start the panel yet (it only says Cloudflare is missing).

   **Check the two passwords without showing them.** The panel's files are on `192.168.1.25` under
   `/var/lib/pterodactyl/volumes/<the server's UUID>/` (the UUID is on its page in the admin area), and BSP-SafeRoom's
   copy of the Redis password is on the same machine. In Terminal on `.25`, `sudo -s` (root), then paste, with the UUID
   put in the first line:
   ```bash
   P=/var/lib/pterodactyl/volumes/<the server's UUID>/panel.properties
   T=$(ls /var/lib/pterodactyl/volumes/*/config/bsp_core-network.toml | head -n 1)
   grep -E '^(listen\.|publicUrl|cloudflare\.|database\.(host|port|name|panelName|user|ssl|tablePrefix)|redis\.(host|port|username|channel)|map\.root)' "$P"
   dp=$(sed -n 's/^database.password=//p' "$P")
   printf "SELECT IF(PASSWORD('%s') = authentication_string, 'database password: same', 'database password: DIFFERENT') FROM mysql.user WHERE user='bsp_panel';\n" "$dp" | mariadb -N
   rp=$(sed -n 's/^redis.password=//p' "$P")
   rt=$(sed -n '/^\[redis\]/,/^\[/s/^[[:space:]]*password = "\(.*\)"$/\1/p' "$T")
   if [ -n "$rp" ] && [ "$rp" = "$rt" ]; then echo "redis password: same"; else echo "redis password: DIFFERENT or empty"; fi
   unset dp rp rt
   ```
   then `exit`. It prints the settings without any password or key, then `database password: same` and
   `redis password: same`. `DIFFERENT`: paste that password into `panel.properties` again.
2. **The two keys to every game server.** In `panel.properties`, copy the value after `actionKey=` and the value after
   `panelKey=` (everything after the first `=`, nothing else; a key often ends with one or two `=` of its own, and they
   belong to it: copy them too) into your private note. Never copy `signingKey` anywhere.
   (The panel's console command `action-key` prints `panelKey` only; `actionKey` is read from this file.)
3. On **each** of the seven game servers: **Files** › `config/bsp_server_utilities-network.toml`, in the existing
   `[webPanel]` section, set the two lines (keep the quotes):
   ```toml
   actionKey = "<the actionKey value>"
   panelKey = "<the panelKey value>"
   ```
   **Save Content**. Within a few seconds the server reads the file again by itself. Its `su status` now says
   `Staff web panel: this server's players are sent every 5 s; last sent 2 s ago (N players).` and
   `Staff web panel: what this server sends is signed, and the panel's actions are taken (webPanel.actionKey).`
   If it says a key "is not a key the panel made" or "is not the panel's public key", the copy lost or gained a
   character: copy it again.
4. What the two keys do: `panelKey` is **public**. It can only check the panel's signature, and the panel signs every
   action with `signingKey`, which never leaves `panel.properties`. So nothing on a game server (its files, a mod
   there) can order a kick, a ban or a give. `actionKey` signs what the game servers send to the panel. With it
   someone could show the panel made-up players, so it still stays in these files only.

## 8. Cloudflare Access (who may open the address)
Do this **before** the tunnel (part 9), so the address is never open to anyone. Cloudflare's screens as of November
2026 are below; a label may differ slightly on the day.

1. **Open Zero Trust.** Log in at <https://dash.cloudflare.com> with the account that holds `buildsecureprotect.com`.
   In the left menu, **Zero Trust**.
   - The first time, it asks for a **team name**: any short name nobody else has taken (for example `bsp-staff`; if
     it is taken, it says so: try another). Your **team domain** becomes `<team name>.cloudflareaccess.com`. Note it.
   - It asks for a plan: choose **Zero Trust Free** (up to 50 users). It asks for payment details even for Free;
     nothing is charged.
   - Later the team name is under **Zero Trust › Settings**.
2. **How staff prove who they are: One-time PIN.** **Zero Trust › Integrations › Identity providers › Add new
   identity provider › One-time PIN** › **Save**. Staff then type their email and get a code from
   `noreply@notify.cloudflare.com`, valid 10 minutes. (New Cloudflare accounts no longer add this by themselves.)
3. **Who may come in: a policy.** **Zero Trust › Access controls › Policies › Add a policy**:
   - **Policy name** `BSP staff`, **Action** **Allow**, **Session duration** `1 month`. This is how often Cloudflare
     asks for its emailed code. The panel's own login comes after it: 48 hours or 7 days by rank, or 30 days on a
     device the staff member trusts. So on a trusted device each asks about once a month, not always on the same day:
     the two run on separate clocks.
   - **Add include** (or **Include**) › selector **Emails** › type every staff email (yours too), one per entry.
   - **Save**. Adding a staff member later: come back here and add their email.
   **If you already use Zero Trust for other addresses** (an admin tool, Grafana...): never add staff emails to a
   policy those applications use, or staff could open them too. `BSP staff` is a policy of its own, used only by the
   panel's application.
4. **The application (the protected address).** If **Access controls › Applications** already lists one for
   `staff.buildsecureprotect.com` (made earlier), use it instead of a second one: open it, check the points below,
   add `BSP staff` under its **Policies** and **remove** (from this application only; never delete) any other policy
   there, such as one your other applications share, then **Save**. Otherwise: **Zero Trust › Access controls › Applications › Create new
   application** (or **Add an application**) › **Self-hosted** (may read "Self-hosted and private"):
   - **Application name** `BSP Staff Panel`.
   - **Add public hostname**: **Subdomain** `staff`, **Domain** `buildsecureprotect.com` (from the drop-down), no path.
   - **Access policies**: select `BSP staff`.
   - **Login methods**: tick **One-time PIN** only (untick anything you do not use).
   - **Session Duration** `1 month`, as the policy's.
   - **Create** (or **Save**). Anything not allowed is refused.
   **Set up earlier, with `1 week`?** Open the policy `BSP staff` (**Access controls › Policies**) and
   the application (**Access controls › Applications** › `BSP Staff Panel` › **Edit**), set **Session duration** to
   `1 month` in both, and **Save** each. Staff already signed in keep their week; the next sign-in lasts a month.
5. **The two values the panel needs.**
   - The **team domain**, like `bsp-staff.cloudflareaccess.com` (step 1).
   - The **Application Audience (AUD) Tag**: **Access controls › Applications** › on `BSP Staff Panel` **Edit** (or
     **Configure**) › **Additional settings** (or **Overview**) › copy **Application Audience (AUD) Tag** (a long
     row of letters and digits).
   - In Pterodactyl › BSP-Staff-Panel › **Files** › `panel.properties`: `cloudflare.teamDomain=<your team domain>`
     and `cloudflare.aud=<the tag>`. **Save Content**.

## 9. The tunnel (Cloudflare to the panel)
The tunnel is Cloudflare's program **cloudflared**, running on `192.168.1.25`. It keeps an outgoing connection to
Cloudflare and passes the address's visitors to the panel. Nothing comes in through your router.

**First check whether a tunnel already runs on `192.168.1.25`** (for other addresses you reach through Cloudflare):
`systemctl status cloudflared --no-pager | head -n 5` there. `active (running)`: **skip steps 1 to 3** and add the route
(step 4) to the tunnel that runs there (**Networking › Tunnels**, the one whose connector is that machine). A second
`cloudflared service install` on the same machine fails or replaces the tunnel already there.

1. **Make the tunnel.** Cloudflare dashboard (the main one, not Zero Trust) › **Networking › Tunnels** › **Create a
   tunnel** (if asked for a type: **Cloudflared**). Name `bsp-staff` › **Save tunnel** (or **Create Tunnel**).
2. **Install cloudflared on 192.168.1.25.** The next page, **Setup Environment** (or "Install and run a connector"):
   choose **Debian** (choose this for Ubuntu too) and **64-bit**. It shows commands in two boxes.
   - In your Terminal, logged in to `192.168.1.25` (part 5), paste the first box (it adds Cloudflare's package
     source and installs `cloudflared`) and press Enter. It asks for your password (sudo).
   - Then the second box, `sudo cloudflared service install <token>`: type **one space first**, then paste it (a
     command that starts with a space is not kept in the machine's command history). This makes cloudflared start
     by itself after a reboot.
   - The `<token>` (a long `eyJ…` text) **is the key to your tunnel**: anyone with it can run it. Keep it out of
     chats and screenshots. If it ever leaks: on `.25`, `sudo cloudflared service uninstall`; in the dashboard,
     **delete** the tunnel and make a new one (this part again, steps 1 to 4). Only deleting it stops a copy someone
     else already runs.
   - Check: `sudo systemctl status cloudflared` says `active (running)`. Press `q` to leave that view.
3. Back on the dashboard, the connector appears: **Continue**. The tunnel shows **Healthy**.
4. **The route to the panel.** **Networking › Tunnels** › `bsp-staff` › **Routes** (or **Public Hostname**) › **Add
   route** › **Published application**:
   - **Subdomain** `staff`, **Domain** `buildsecureprotect.com`, no path.
   - **Service URL**: `http://172.18.0.1:8100` (the address you noted in part 6, step 2; if a form has a separate
     type box, **HTTP** and `172.18.0.1:8100`). Not `127.0.0.1`: nothing listens there. Plain http is right: the
     tunnel encrypts everything between Cloudflare and the machine, and this last step never leaves the machine.
   - **Add route** (or **Save**). Cloudflare makes the address's DNS record itself.

## 10. Start the panel
1. Pterodactyl › BSP-Staff-Panel › **Console** › **Start**. Within a few seconds it shows these lines (the Redis
   line may come before or after the last two):
   - `Starting the panel on 0.0.0.0:8100 for https://staff.buildsecureprotect.com, ...`
   - `Cloudflare Access: 2 signing keys read.` (the number may differ)
   - `[panel] Redis 192.168.1.25:6379: listening on bsp_su:network:web`
   - `[panel] Redis 192.168.1.25:6379: listening on bsp_velocity_additions:access_state` (from panel 0.19.0: the
     ACCESS page, part 16; it shows whether or not the proxy has the feature on)
   - `BSP staff panel listening on 0.0.0.0:8100 for https://staff.buildsecureprotect.com`
   - `Type help for the console's commands.`
   - a few seconds later: `[panel] the proxy is reporting its access state`, `... is not reporting ...` (normal
     until part 16 is done), or `[panel] the proxy's state key could not be read: ...` (part 16, step 2)

   Three lines starting `SLF4J:` (`No SLF4J providers were found` ...) may come in between: a library the panel uses
   looking for a logger it does not need. They are harmless. Pterodactyl then says `Server marked as running`.
2. Type `status` in its console: it lists Redis as listening and the game servers sending (`Game servers sending:
   BSP-Boulderbrook, BSP-Frostwarf, ...`).
3. Anything else is a sentence saying what to fix (a missing line, the database not reachable, Redis refused with its
   reason). Fix it in `panel.properties` and **Start** again.

## 11. You, the first Owner
1. In the panel's console: `create-owner <your email> <your Minecraft name>`. Use the email you put in the Access
   policy (part 8) and your Minecraft name exactly as in game. Example: `create-owner you@example.com Mrgregles`.
2. It prints `Owner ... made. Their setup link, valid 15 minutes, works once:` and a link
   (`https://staff.buildsecureprotect.com/setup#...`). Open it on your phone or computer.
3. Cloudflare asks for your email: type it, then the code it emails you. The panel's setup page opens.
   If the page says "Open the link you were sent", Cloudflare's login dropped the end of the link: **open the same
   link again** (now that Cloudflare knows you, it goes straight through).
4. On the setup page:
   - choose a password (at least 12 characters);
   - in your authenticator app, add an account by scanning the QR code (on a phone, **Add to app** does the same);
   - type the 6-digit code the app shows;
   - the page shows **ten backup codes**: **Copy all** or **Save as file**, keep them somewhere safe (each works
     once if your phone is lost), tick "I have saved these somewhere safe", **Go to the panel**.
5. You are in. If the link ran out before you used it: `reset-login <your email>` in the console prints a new one.

## 12. The other staff
1. On the panel: **More › Staff accounts › + Add staff**: their email (the one Cloudflare will see), their Minecraft
   name, the rank (Moderator or Admin). Add the same email to the Access policy (part 8, step 3) if it is not there.
2. The panel shows a link valid 15 minutes: send it to them privately. They open it, Cloudflare asks for their email
   and code, then they do part 11, step 4 for themselves (if their page says to open the link they were sent, they
   open the same link again).
3. What each rank does: **Moderators** see everything and kick, teleport, chat, write notes and tags; **Admins** also
   ban, add and remove items, return graves, broadcast, speak as [Server] and draw the lottery; **Owners** also add
   and remove staff, and are the only ones who ban staff or lift or change a ban on staff. Refunds and cancels on a
   player's **Bank & Market** and adding, removing, extending and blanking **Bounties** are for Admins and Owners too.
   Everyone sees those pages. In a Moderator's **⋯** menu an Owner can give one they trust any of three powers:
   "May add and remove items", "May refund and cancel (bank & market)" and "May add and remove bounties". A Moderator
   with any of them has logins that last 48 hours, as Admins' do, and a change of rank ends the powers.
   On their own phone or computer, anyone can tick **Trust this device for 30 days** when logging in: that login
   then lasts 30 days, whatever the rank. Each person can have 3 trusted devices at most. They see and forget theirs on
   **More › Your login**. An Owner sees and forgets those of the staff they look after (not their own, which are on
   their own More tab, nor another Owner's) through that person's **⋯** › **Trusted devices**. Logging out ends the
   trust on that device; any reset, change of rank or power, and **Remove** forget them all.
4. Someone leaves the team: their **⋯** › **Remove** on the panel, and take their email out of the Access policy
   (then **Revoke existing tokens**, as in **Running it**, if they should be out at once).

## 13. Afterwards (optional)
- **Item pictures**: an Admin or Owner types `/su icons` once in their own game with the full modpack; the panel then
  shows every item with its picture and English name, and the item picker works. Again after a pack update. From
  BSP-Server Utilities 0.35.0 it also takes everything JEI and EMI list (every enchanted book level, potion and modded
  variant), so have JEI or EMI in that game and let it finish loading first. The
  panel takes the new pictures within a minute; a page already open keeps grey tiles with two letters until it is
  reloaded.
- **The map**: [STAFF_MAP_SETUP.md](STAFF_MAP_SETUP.md) (BlueMap's own server, the mounts, `map.root`).
- **The MODS tab** (Owners update mod jars on the game servers from the panel): part 15.

## 14. Checking it works
1. On every game server, `su status`: players sent every 5 s, signed, the panel's actions taken, Redis connected.
2. On the panel, **Players**: every server that is up, with its players, moving every few seconds.
3. With a second account of yours (or a willing player): **Kick** with a reason: they leave the network (not just the
   server) and see the reason. **Teleport** them to a warp. **Items**: their inventory as in the game.
4. **Chat**: say something in game: it shows on the panel within a second; send a line from the panel as [Staff].
5. **More › Market**: the lots and orders as on a Trade Post's boards. **More › Lottery**: the pot and who is in
   (draw only when you mean it: it pays out).
6. **Ban** your second account for 1 hour, try to join: refused on every server with the reason; **Unban**.
7. Open the address in a private window: Cloudflare's login page, never the panel.
8. **A player's Bank & Market** (Admins and Owners; BSP-Core 1.18.0 or newer on the servers). With a test player
   who has some bank history: their sheet (Players tab or Find a player) › **Bank & Market** beside Graves: their
   pieces, their coins and **LOG**, newest first; the chips filter it, **MORE** shows 50 more, **REFRESH** reads again.
   - Tap a payment row: **FULL REFUND** is filled with what is left and "Also take it back from <the other player>"
     is on; **REFUND** stays dimmed until you type a reason. Tap it, then **SURE? REFUND** within 3 seconds: the answer
     is green, a REFUND row appears, both players are told in game, and the Action log (kind "Refunds & cancels")
     names you and the reason.
   - If the other player has spent it: "The other player no longer has that much…" and **REFUND WITHOUT <name>**,
     which refunds only your player.
   - A coin conversion: **AN AMOUNT**, give some coins back and take some pieces back; the bank shows both.
   - **LOTS**: **CANCEL** a lot with a reason: the items wait in the seller's Collect box at any Trade Post.
     **REQUESTS**: **CANCEL** a request: the held pieces are back in their bank.
   - As a Moderator without the bank power: a gold line, rows do not open, no CANCEL. The Owner gives them "May refund
     and cancel" (part 12): after logging in again they see BANK beside their rank and can do the above.
9. **Bounties** (Admins and Owners; BSP-Core 1.19.0 or newer). **More › Bounties**: the posters, newest first; the
   chips and the search narrow them.
   - **+ ADD**: search a test player, a reward and a time, a reason, **PLACE IT** twice within 3 seconds: the poster
     appears, the target is told in game, the Action log (kind "Bounties") names you and the reason.
   - Open it, type a reason: **+1 HOUR** moves the end an hour; **BLANK NOTES** empties the notes; **DAYS…** `2`,
     **EXTEND** twice: two days more (never past 30 days from now).
   - Place a bounty as a player in game and accept it as another; on the panel **REMOVE + REFUND** twice: the placer
     has the reward and bonus back (the fee stays in the pot), placer, hunter and target are told, and it shows in
     **HISTORY** as REMOVED by you.
   - As a Moderator without the bounty power: everything readable, no keys. The Owner gives them "May add and remove
     bounties": after logging in again they see BOUNTY beside their rank and can do the above.
10. The checks after the audit, in [TESTING.md](TESTING.md), section "2026-11-11: audit of the whole staff panel"
   (Redis stopped for a minute, a server restarted, a phone in airplane mode, and so on). This setup is the first
   time the panel meets your real Redis and MariaDB: do those checks before staff rely on it.

## 15. The MODS tab (optional: updating mods from the panel)
On the **MODS** tab an Owner uploads new mod jars, sees one plan for the whole network (which old jar leaves `mods`
on which server, which new one goes in), and applies it, now with an in-game countdown and the servers stopped and
started, or for the next restart. Old jars go to `mods-old/<date>/` on each server, never deleted, and UNDO puts the
last update back. Every step is in the Action Log (kind Mods).

It works through Pterodactyl's own Client API with a Pterodactyl user of its own, **bsp-deployer**, that can read,
upload and move files and start and stop the game servers, and nothing else: it cannot delete a file, use SFTP or
make an archive, and it is never on BSP-Staff-Panel itself. Its key is a variable on BSP-Staff-Panel, never in a
file. It needs **BSP-Server Utilities 0.34.0** on every game server (each tells the panel its jars when it starts)
and **panel 0.18.0**.

1. **The grants** (if you set up the panel before 0.18.0). Once one game server has started with 0.34.0
   (`SHOW TABLES IN bsp LIKE 'bsp_su_web_mods';` then shows one row), on `192.168.1.25` in `sudo mariadb`, one line
   at a time, with the same `<host>` as in part 5:
   ```sql
   GRANT SELECT ON bsp.bsp_su_web_mods TO 'bsp_panel'@'<host>';
   GRANT SELECT ON bsp.bsp_su_check_setup TO 'bsp_panel'@'<host>';
   GRANT INSERT ON bsp.bsp_su_log TO 'bsp_panel'@'<host>';
   ```
2. **Room for the jars.** The batch waits in the panel's own folder (`mods-staging/`, up to 1.5 GB). Admin area ›
   **Servers** › BSP-Staff-Panel › **Build Configuration** › **Disk Space**: at least `4096` MB (leave a bigger value,
   or `0` for no limit, as it is), **Update Build Configuration**.
3. **The user.** Pterodactyl › Admin area › **Users** › **Create New**:
   - **Username** `bsp-deployer`, **First Name** `BSP`, **Last Name** `Deployer`.
   - **Email**: an address of yours that no other Pterodactyl user has (a `+deployer` alias of your own works).
   - **Administrator**: **No**. Never make it an administrator: the MODS tab refuses an administrator's key.
   - **Password**: a long new one (`openssl rand -base64 24` on your Mac), into your private note.
   - **Create User**.
4. **A subuser on each game server** (the seven, and nothing else: never BSP-Staff-Panel or BlueMap's server). On
   each game server's page (not the admin area) › **Users** › **New User**: bsp-deployer's email, then tick only:
   - **Control**: **Console**, **Start**, **Stop**.
   - **File**: **Create**, **Read**, **Read Content**, **Update**.

   Leave everything else unticked. **Delete**, **Archive** and **SFTP** in particular make the MODS tab refuse that
   server. **Invite User**. (Restart is harmless but unused: the tab stops and starts, never restarts.)
5. **Its key.** In a private browser window, log in to Pterodactyl as bsp-deployer (its email and password). It sees
   the seven game servers only. Top right, the account icon › **API Credentials**: **Description**
   `BSP staff panel MODS tab`, **Allowed IPs** empty, **Create**. The key (`ptlc_...`) is shown once: copy it into
   your private note. Then the same account page › **Two-Step Verification**, on, with your authenticator, so its
   password alone cannot log in. (If your Pterodactyl requires two-step verification for every user, it must be on:
   without it the key is refused.) Log out and close the window.
6. **Two variables on the panel's egg** (once). Admin area › **Nests** › `Programs` › the panel's egg › **Variables** ›
   **Create New Variable**, twice, **Create Variable** each:

   | Name | Environment Variable | Default Value | Users Can View | Users Can Edit | Input Rules |
   |---|---|---|---|---|---|
   | `Pterodactyl address` | `PTERO_URL` | empty | ticked | **not** ticked | `nullable\|string\|max:200` |
   | `MODS deploy key` | `PTERO_DEPLOY_KEY` | empty | **not** ticked | **not** ticked | `nullable\|string\|max:200` |

   Neither is editable by users: the panel sends the key only to `PTERO_URL`, so whoever could change that address
   could take the key.
7. **Fill them in.** Admin area › **Servers** › BSP-Staff-Panel › **Startup**:
   - `PTERO_URL`: the address Pterodactyl answers at, `http://` or `https://` and the machine (and a port if it has
     one), nothing after it. On this network that is `https://panel.buildsecureprotect.com` (see **Your network's
     values**); a home-network address such as `http://192.168.1.25` only if Pterodactyl's web server answers there.
     Never an address behind Cloudflare Access (the panel cannot pass its login page), and never an `https://` address
     whose certificate does not match its name (an IP with the domain's certificate is refused). To check it from
     `.25`: `curl -s -o /dev/null -w '%{http_code}\n' -H 'Accept: application/json' <that address>/api/client`
     answers `401` (Pterodactyl asking for a key); `000` means nothing answers there.
   - `PTERO_DEPLOY_KEY`: the key from step 5 (paste it; never retype it).

   **Save Modifications**, then **Restart** BSP-Staff-Panel. Its console says
   `MODS tab: Pterodactyl at http://... with PTERO_DEPLOY_KEY set`, or `MODS tab: Pterodactyl not set up: ...`
   with the variable to fix. Never an Application API key (`ptla_`, from the admin area): the panel refuses it.
8. **CHECK.** On the panel, as an Owner: **MODS** (on a phone: **More › Mods**) › **CHECK**. It says
   `The key works: bsp-deployer sees 7 servers, 7 matched to a BSP server's mod list; Wings 4 of 4.` and lists each
   server with its state and the age of its mod list, each machine's Wings, and what the key may do (it must say
   "delete files ✗ cannot, as it should be").
   Anything it marks red is a sentence saying what to fix (**When something does not work** has the common ones).
9. **The first time**: one jar on one quiet server, **NEXT RESTART**, then **UNDO**; then the same with
   **MAINTENANCE NOW**. [TESTING.md](TESTING.md) has the checks, the sections "2026-12-17: the MODS tab, ..." (SU-246
   to SU-251, and the audit, SU-252).
   - A jar over 95 MB (Cloudflare's limit for one upload) is refused: put it on the servers by SFTP.
   - A jar with no mod in it (a library) is refused too: SFTP.
   - A mod that is also in players' games is marked CLIENT: update the modpack, then **TRUST MY SETUP** in game.

## 16. ACCESS: network maintenance and the whitelist (optional)
On **More › Access** staff see, and Admins and Owners switch, the proxy's **network maintenance** (players not on the
allow list and without bypass get a 60 s warning, then are disconnected, and cannot join until it ends) and the
**network whitelist** (only the allow list and staff with bypass can join; players online stay), and the **allow
list** both use. Only Owners switch the whitelist; Moderators see it all, greyed. While either is on, every staff
member sees a gold line above every tab. It needs **BSP-Velocity Additions 0.4.0** on the proxy (it replaces the
VelocityWhitelist plugin) and **panel 0.19.0**. Nothing changes on the game servers.

1. **On the proxy**, as BSP-Velocity Additions' own `docs/ACCESS.md` says ("Moving over from VelocityWhitelist" and
   "Redis for the Staff Panel"); in short:
   - **Staff get in:** give your staff groups `bspva.access.bypass` in LuckPerms on the proxy (and
     `bspva.access.admin` for `/maintenance` and `/netwhitelist`). Without bypass, a staff member not on the allow
     list is warned and disconnected by maintenance like any player.
   - **Switch it on:** `enabled = true` and `[redis] enabled = true` in `plugins/bsp_velocity_additions/access.toml`,
     then **restart the proxy** (both are read only at start).
   - **The same Redis, and a user that may use it:** with `access.toml` `[redis]` `redisHost` and `redisUser` empty,
     the proxy takes the host and user of its Discord settings in `config.toml` (`[discord]`; the host's default is
     `127.0.0.1`), and the password only from its `BSP_ACCESS_REDIS_PASSWORD` or else `BSP_REDIS_PASSWORD` variable.
     It must reach the network's Redis (`192.168.1.25`), or the panel never hears it. The Discord bot's Redis user is
     usually limited to its own channel (`bsp_core:discord`): then set `[redis]` `redisHost` and `redisUser` to a
     user that may use
     `&bsp_velocity_additions:access &bsp_velocity_additions:access_state ~bsp_velocity_additions:access_state +subscribe +publish +set +ping`,
     with its password in `BSP_ACCESS_REDIS_PASSWORD` on the proxy's server. The proxy's console should show
     `Access: Staff Panel link on Redis 192.168.1.25:6379, ...` with no `NOPERM` or `WRONGPASS` line after it.
   - **Remove VelocityWhitelist** once it works (delete its jar, restart), or both refuse joins.

   Within about a minute of the proxy starting, the panel's console says `[panel] the proxy is reporting its access
   state`.
2. **On the panel**: nothing to set. It uses the Redis login of part 7 (`redis.username` empty: Redis' default user,
   which normally may use every channel and key). If your Redis has its own ACL users and the panel logs in as one, that user
   also needs, in `users.acl` or `ACL SETUSER`:
   `&bsp_velocity_additions:access_state &bsp_velocity_additions:access ~bsp_velocity_additions:access_state +subscribe +publish +get`
   (leave out the `&…` parts if the user already has `&*`, and the `~…` part if it has `~*`: Redis refuses a pattern
   after `*`). After `ACL SETUSER`, run `ACL SAVE` (or `CONFIG REWRITE` if your users are in `redis.conf`), or it is
   lost at Redis' next restart; after editing `users.acl`, run `ACL LOAD` to apply it now. Without them the console says which: `the Redis user needs the channel:
   &bsp_velocity_additions:access_state`, or `the Redis user needs to read the key bsp_velocity_additions:access_state`;
   a missing PUBLISH shows on the page instead, as "Redis did not take the command (… NOPERM …)".
3. **The panel's signature (read this).** Every command the panel sends the proxy is signed with the panel's
   `signingKey`; the proxy can check it with `panelKey`, the public key the game servers have. BSP-Velocity
   Additions 0.4.0 does **not check it yet**
   (asked as request SU-VA4): until it does, anyone who can publish on the network's Redis, which every game server's
   files can, could switch maintenance or add themselves to the allow list, or show staff a false state. Keeping
   Redis on the home network does not stop that (the game servers are on it). Until the proxy checks the signature,
   one of:
   - **leave `[redis] enabled = false`** in the proxy's `access.toml` (ACCESS then says the proxy isn't reporting,
     and `/maintenance` and `/netwhitelist` still work on the proxy's console), or
   - **give each its own Redis user** (Redis ACLs): the proxy one with the line in step 1, the panel one with the line
     in step 2, and the game servers one that may not use `bsp_velocity_additions:*` (no `&bsp_velocity_additions:*`,
     no `~bsp_velocity_additions:*`), then turn the shared default user off. This is the stronger setup, and it also
     protects the panel's own state channel.
   - or **switch it on and accept the risk** until then (the choice made for this network, D1078): step 1 as it is,
     on the shared login. Anyone with the Redis password could then switch maintenance, change the allow list, or
     show staff a false state on ACCESS; the proxy's console logs every change it makes, with the name the command gave (which a forged command can make up).

   When a BSP-Velocity Additions version says it checks the panel's signature, copy `panelKey` from
   `panel.properties` into its `access.toml` as it says, and restart the proxy.
4. **Check it**: **More › Access** shows `Proxy reporting · N online · 0 locked out`. Then, at a quiet time, as an
   Admin: maintenance for 30 min with "Also pause server alerts" ticked, **TURN ON**, then **SURE? TURN ON** within
   3 seconds. The gold line shows on every tab; a player not on the allow list sees the proxy's warning and is
   disconnected after 60 seconds; the alerts on WORLDS say MAINTENANCE. **TURN OFF**: the line goes and the alerts are
   on again. [TESTING.md](TESTING.md), the sections "2026-12-17: the ACCESS ..." (SU-253 to SU-255), has every check.

## When something does not work
| What you see | Why, and what to do |
|---|---|
| A game server's `su status` says `Records are kept on this server only` | BSP-Server Utilities is not using the shared database: in the world's `serverconfig/bsp_server_utilities-server.toml`, `[storage] mode` should be `auto` (it follows BSP-Core's `mysql`); BSP-Core must be the **full** jar (not `-slim`) |
| `su status`: Redis `down`, or no Redis in the storage line | BSP-Server Utilities uses BSP-Core's Redis settings: in the world's `serverconfig/bsp_core-server.toml`, `[storage.redis] enabled = true`; in `config/bsp_core-network.toml`, `[redis]` host, port and password, no TLS; and in the world's `serverconfig/bsp_server_utilities-server.toml`, `useBspCoreRedis = true`. Without Redis the panel's actions are not taken on that server |
| `su status`: "Redis is not connected here, so the panel's actions are not taken" | the same as above |
| A game server will not start after editing the network file | a second `[webPanel]` line was added: open the file, keep one `[webPanel]` section with all its lines, delete the copy |
| The panel stops with `Fill in cloudflare.teamDomain, cloudflare.aud ...` | part 8, step 5 |
| The panel stops with `database.host and redis.host are empty` | part 7, step 1 |
| The panel's console: `[panel] reading the servers' table: ...` or `[panel] reading the chat table: ...` with `command denied` | a grant on the shared `bsp` tables is missing (part 5, step 4): run the `GRANT` lines again |
| `The panel cannot use its database: ...` | the address, user or password in `panel.properties` (part 7), or a grant missing (part 5); `Access denied for user 'bsp_panel'@'172.18.0.5'` (some address) means the user's `<host>` in part 5 does not cover that address: in MariaDB, `RENAME USER 'bsp_panel'@'<old host>' TO 'bsp_panel'@'<first two numbers of that address>.%';` |
| The panel's console: `Redis ...: not listening (Redis refused to subscribe: NOAUTH ...)` or `(Redis refused the login: WRONGPASS ...)` | `redis.password` is empty (NOAUTH) or wrong (WRONGPASS) (part 7). Actions answer "the panel is not connected to Redis" until it listens |
| Cloudflare's "Error 1015, You are being rate limited" (often on the Map tab, which loads hundreds of map pieces at once) | a rate limiting rule on the domain counts staff's requests: Cloudflare dashboard › `buildsecureprotect.com` › **Security › Security rules** (or **WAF › Rate limiting rules**): leave the panel's address out of that rule (add `and http.host ne "staff.buildsecureprotect.com"` to its expression, or the condition Hostname does not equal `staff.buildsecureprotect.com`). If the rule belongs to another service (named "DO NOT EDIT", as a web shop's), do not edit it: **Create rule › Custom rule**, expression `(http.host in {"staff.buildsecureprotect.com"})` (add Pterodactyl's and Wings' addresses if they go through Cloudflare too: everyone at home shares one IP), action **Skip** › **All rate limiting rules** only, placed **first**. Cloudflare Access already lets only staff in. The block lifts by itself after the rule's time |
| Cloudflare's error 1033 | cloudflared is not running on `192.168.1.25`: `sudo systemctl status cloudflared`, and `sudo journalctl -u cloudflared -n 50` for why |
| Cloudflare's page "Bad gateway" (502) | cloudflared cannot reach the panel: the panel is stopped, or the route is not `http://172.18.0.1:8100` (part 9, step 4). On `.25`, `curl -sI http://172.18.0.1:8100` must answer `HTTP/1.1 403` (the panel refusing a visitor without Cloudflare); `Connection refused` means the panel is not there; `sudo journalctl -u cloudflared -n 50` shows the address cloudflared tried |
| "Access denied" from Cloudflare, or no code arrives | the email is not in the policy, or One-time PIN is not added or not ticked on the application (part 8) |
| The panel answers "Open this panel through its address, signed in to Cloudflare." | `cloudflare.teamDomain` or `cloudflare.aud` is not this application's; the panel's console says which once a minute; fix `panel.properties` and restart the panel |
| More › Access: "The proxy isn't reporting" | BSP-Velocity Additions 0.4.0 is not on the proxy, `access.toml` has `enabled` or `[redis] enabled` off, the proxy is stopped, it uses another Redis, or its Redis user may not use the access channels (its console shows `NOPERM`) (part 16, step 1). The panel's console says once when it starts or stops hearing it |
| The panel's console: `the Redis user needs the channel: &bsp_velocity_additions:access_state`, or `needs to read the key bsp_velocity_additions:access_state` | the panel logs in as a Redis ACL user without them: part 16, step 2 |
| More › Access: "The proxy didn't answer within 5 s" | the proxy is busy or its Redis link dropped. It may still have done it: the page shows what it reports next. Try again in a moment; the proxy's console says what it did, as "<staff name> (Staff Panel)". Once the proxy checks the panel's signature (part 16, step 3), a wrong `panelKey` in its `access.toml`, or a clock more than a minute off, also looks like this: it refuses without answering |
| More › Access: "Redis did not take the command (… NOPERM …)" | the panel's Redis ACL user may not publish on `bsp_velocity_additions:access`: part 16, step 2 |
| More › Access: a red line starting `[Access]` | the proxy's own refusal, in its words (for example "<name> is already on the allow list.", or "<name> is not on the allow list."): nothing changed |
| The alerts' MAINTENANCE line ends "(<name> · ACCESS)" | network maintenance started it with "Also pause server alerts": it ends when the proxy reports network maintenance off, even across a panel restart. Pressing **ALERTS ON** ends it sooner; switching it by hand afterwards makes it yours (ACCESS no longer ends it) |
| The panel opens but no servers show | a game server's `webPanel.enabled` is off, its `actionKey` differs (the panel's console names a server whose snapshots are not signed with its key), or Redis is not connected (`status` in the panel's console) |
| An action answers "<server> cannot answer the panel: its Redis is not connected" | that game server's Redis (its `su status`); nothing was sent |
| An action answers "No answer from <server> in 6 seconds" | that server did not hear the panel or its answer was lost; it may still have happened (check the LOG tab in game). An action that reaches a server after the panel stopped waiting is refused there |
| `su status`: "no action from the panel is taken until webPanel.panelKey ... is set", or "is not the panel's public key" | part 7, step 3 (`panelKey`) |
| `su status`: "webPanel.actionKey is not a key the panel made" | part 7, step 3 (`actionKey`) |
| A kicked player lands on another server | the proxy's Velocity Additions is older than 0.2.1, or its network kick is off (part 1, step 2) |
| The map's Graves switch is grey | no game server has BSP-Server Utilities 0.33.0 with BSP-InventorySync 0.10.0 (the map's own guide, If something is wrong) |
| "Items need BSP-InventorySync 0.7.0" / "Teleports need BSP-Teleport (its API 2)" / "need BSP-Core 1.16.0" (the market and lottery) / "need BSP-Core 1.18.0" (a player's Bank & Market) / "Bounties need BSP-Core 1.19.0" (the Bounty Board) | that jar is missing or older on the server the panel asked (part 3) |
| Creating the panel's server (part 6, step 3): "Could not establish a connection to the machine running this server", and Pterodactyl's log (`/var/www/pterodactyl/storage/logs/laravel-<date>.log`) says `replacePlaceholders(): Argument #2 ($configs) must be of type object, array given` (Wings' log: `could not get server configuration from remote API`) | the egg's **Configuration Files** is `[]`: make it `{}` (and **Log Configuration** too), **Save**, create the server again (part 6, step 1) |
| An emoji is missing from the Action Log | part 5, step 5 |
| MODS › CHECK: "The MODS tab cannot reach Pterodactyl: PTERO_URL is empty" (or `PTERO_DEPLOY_KEY`) | part 15, steps 6 and 7; restart the panel after saving |
| MODS › CHECK: "Pterodactyl refused bsp-deployer's key (401)" or `(403)` | the key was typed wrong, deleted, or has Allowed IPs that leave the panel out: make a new one (part 15, step 5) and paste it into `PTERO_DEPLOY_KEY` |
| MODS: every tile says "Its /mods could not be listed: Pterodactyl answered 500 … error while communicating with the machine running this server" | panel 0.19.0 on a server that never had an update (no `mods-old` folder yet; Wings answers 500 for it): update the panel to 0.19.1, or make empty `mods-old` and `mods-new` folders in each game server's main folder (Pterodactyl › Files › Create Directory) |
| MODS › CHECK: "Pterodactyl could not be asked: ..." | the panel's container cannot reach `PTERO_URL`: an address behind Cloudflare Access, an `https://` address whose certificate is self-signed (use the `http://` home-network address), or the wrong port. The `curl` in part 15, step 7 must answer `401` |
| MODS › CHECK: "The game servers' mod lists could not be read (... command denied ...)" | the `bsp_su_web_mods` grant (part 15, step 1) |
| MODS: no CLIENT mark on a mod that is in TRUST MY SETUP | the `bsp_su_check_setup` grant (part 15, step 1) |
| A MODS batch's lines say the Action Log table could not be written (`INSERT command denied`) | the `bsp_su_log` grant (part 15, step 1). The files were still changed; the panel's own log has every step |
| MODS: a server says "No mod list names this server" | it has no BSP-Server Utilities 0.34.0 yet, has not started since, or its `webPanel` is off, has no `actionKey` or no shared storage (`su status`). Once those are right, it writes its list within 30 seconds, with no restart |
| MODS: "bsp-deployer cannot see <server>'s Pterodactyl server" | bsp-deployer is not a subuser there (part 15, step 4) |
| MODS: "bsp-deployer lacks ..." or "has file.delete ... more than the MODS tab allows" | that server's **Users** page › bsp-deployer: tick or untick as part 15, step 4 says |
| MODS › CHECK: a machine's Wings does not answer | the panel's container cannot reach that node's Wings at the address Pterodactyl gives (Admin area › **Nodes** › the node: **FQDN** and **Daemon Port**), or Wings is down there (`sudo systemctl status wings` on that machine) |
| MODS: a server stays red with WAIT 5 MORE and KILL | it did not stop within 5 minutes (a mod hanging on shutdown). **WAIT 5 MORE**, or **KILL** twice (the world may lose the last minutes). The panel never kills a server by itself |
| MODS: a server's tile says LEFT STOPPED · check /mods | a file step failed and its moves could not all be put back, so the panel did not start it. By SFTP, look at its `mods`, `mods-old/<date>/` and `mods-new/<batch>/` (the batch's lines in the Action Log name every move), put the jars as they should be, then **Start** it on Pterodactyl |
| A staff member lost their phone | they log in with a backup code; or an Owner uses their **⋯** › **Reset authenticator**; an Owner's own: `reset-owner <email>` in the panel's console |
| Locked out after 5 wrong tries | wait 15 minutes, or an Owner uses **⋯** › **Unlock now** |
| `secretKey is not a key this panel made` or `signingKey is not a key this panel made` | `panel.properties` was edited or replaced: restore it from your backup (part 6, step 6) |

## Running it
- **Turning it off at once.** One game server: `webPanel.enabled = false` in its network file (read again by itself
  within seconds): it sends nothing and takes no action. The whole panel: **Stop** BSP-Staff-Panel. Nobody at all:
  in Cloudflare, remove the emails from the `BSP staff` policy **and** end the logins already made: Zero Trust ›
  Access controls › Applications › `BSP Staff Panel` › **Edit** › **Revoke existing tokens** (without it, someone
  already in keeps Cloudflare's pass for up to a week).
- **A key leaked** (a file shared, a screenshot):
  - `signingKey` (the serious one: it can order actions): in `panel.properties` empty both `signingKey=` and
    `panelKey=`, **Restart** the panel (it writes a new pair and says so), then put the new `panelKey` on every game
    server (part 7, step 3). Each server refuses the old signature the moment it has the new key. If the proxy
    checks the panel's signature (part 16, step 3), put the new `panelKey` in its `access.toml` too.
  - `actionKey` (it can only make the panel show made-up things): empty `actionKey=`, restart the panel (it writes a
    new one), put it on every game server.
  - The tunnel's token: part 9, step 2.
- **Backups.** `panel.properties` (keep the copy as private as the file). The panel's whole database `bsp_panel`
  (`umask 077`, then `sudo mariadb-dump --single-transaction bsp_panel > bsp_panel.sql` on `192.168.1.25`, in the same
  forms as part 2; private, as it holds password hashes and the sealed authenticator secrets), and in `bsp` the tables `bsp_su_bans`,
  `bsp_su_log` and `bsp_su_players`. `bsp_su_web_item_parts` is large and need not be backed up: `/su icons` makes it
  again.
- **Updating the panel.** **Stop** it, **Upload** the new jar, delete the old `bsp-staff-panel.jar`, rename the new
  one to `bsp-staff-panel.jar`, **Start**. The mod and the panel are released together when their messages change:
  update both at once.
- **Updating to panel 0.5.0 (the TOTEMS tab).** First BSP-Server Utilities 0.16.0 on every game server (it makes the
  table `bsp_su_steals` when it starts; players need no new modpack for it, the protocol is still 9). Once one game
  server has started with it, give the panel's user read access to that table, on `192.168.1.25` in `sudo mariadb`:
  `GRANT SELECT ON bsp.bsp_su_steals TO 'bsp_panel'@'<host>';` (the same `<host>` as in part 5; `SHOW TABLES IN bsp
  LIKE 'bsp_su_steals';` shows one row first). Then update the panel as above. Without the grant the tab still shows
  the board and says the steal history cannot be read.
- **Updating to panel 0.6.0 (private messages to players).** First BSP-Server Utilities 0.17.0 on every game server
  (it makes the tables `bsp_su_talks` and `bsp_su_talk_lines` when it starts; **players need the new modpack**: the
  protocol is 10). Once one game server has started with it, give the panel's user read access to both tables, on
  `192.168.1.25` in `sudo mariadb`, one line at a time:
  `GRANT SELECT ON bsp.bsp_su_talks TO 'bsp_panel'@'<host>';` and
  `GRANT SELECT ON bsp.bsp_su_talk_lines TO 'bsp_panel'@'<host>';` (the same `<host>` as in part 5;
  `SHOW TABLES IN bsp LIKE 'bsp_su_talk%';` shows two rows first). Then update the panel as above. Without the grants
  a player's MESSAGES section says the messages cannot be read; sending still works.
- **Updating to panel 0.7.0 (offline players).** First BSP-Server Utilities 0.18.0 on every game server (it makes the
  table `bsp_su_seen` when it starts; players need no new modpack for it, the protocol is still 10). Once one game
  server has started with it, give the panel's user read access to that table, on `192.168.1.25` in `sudo mariadb`:
  `GRANT SELECT ON bsp.bsp_su_seen TO 'bsp_panel'@'<host>';` (the same `<host>` as in part 5; `SHOW TABLES IN bsp
  LIKE 'bsp_su_seen';` shows one row first). Then update the panel as above. Without the grant the offline players are
  still listed by name, with a line saying where they logged off cannot be read. Players who last left before 0.18.0
  show "not recorded" until their next logout.
- **Updating to panel 0.8.1 with BSP-Server Utilities 0.26.0 (regions answered by the game servers).** For the
  WORLDS tab and the map's regions to show real regions, each game server needs **BSP Region Guard 0.8.0 or newer**
  and **BSP-Server Utilities 0.26.0**; no new grant and no config change. Players need nothing new (the protocol is
  still 14), but the jar also adds three Action Log kinds the in-game Logs tab names (region edits, regions made,
  regions removed), so put `bsp-server-utilities-0.26.0.jar` in the modpack too when convenient. Update the panel to
  0.8.1 as above at the same time: 0.8.0's coin tier and plots-in-PvP fields do not match what the game servers
  send. A server with an older Region Guard, or none, keeps working and its tile says Region Guard does not answer
  for regions.
- **Updating to panel 0.8.0 (the WORLDS tab and regions on the map).** Nothing new on the game servers and no new grant:
  update the panel as above. The WORLDS tab, the map's Regions window and drawing regions show each server's BSP Region
  Guard regions only once BSP Region Guard has its new api and BSP-Server Utilities answers for regions (a later
  release); until then every live server's tile says its Region Guard does not answer for regions, and the Regions
  window says the same.
- **Updating to BSP-Server Utilities 0.19.0 (last seen in the in-game staff window).** No panel change and no new
  grant: the panel stays 0.7.0. **Players need the new modpack** (the protocol is 11), so put
  `bsp-server-utilities-0.19.0.jar` into the modpack and on every game server at the same time, as in part 1.
- **Updating to panel 0.10.0 (server alerts).** Nothing new on the game servers and no new grant: the panel makes its
  table `panel_alerts` in `bsp_panel` when it starts. Make the variables below on the panel's egg first, fill them in on
  BSP-Staff-Panel's Startup tab, then update the panel as above. Its console then says "Server alerts: watching the game
  servers; email alerts on, to 1 address" (or which variable is missing); `test-email` sends a test.
- **Updating to panel 0.11.0 with BSP-Server Utilities 0.28.0 (the KITS tab).** Each game server needs **BSP-Core
  1.27.2** (1.27.1 at least; its network protocol is 26, so every server and every player moves to it at once: put it in
  the modpack and on every server together) and **BSP-Server Utilities 0.28.0**; no new grant and no config change. The
  0.28.0 jar adds eight Action Log kinds the in-game Logs tab names, so put it in the modpack too. Then update the panel
  to 0.11.0 as above. A server with BSP-Core 1.27.0 or older says kits need 1.27.1; the SHOPS tab keeps working with
  BSP-Core 1.26.0 or newer.
- **Server alerts by email.** The panel emails when a game server freezes or crashes, and again when it is back. Its
  settings are variables on the BSP-Staff-Panel server in Pterodactyl, never in a file: `SMTP_HOST` (Brevo:
  `smtp-relay.brevo.com`), `SMTP_PORT` (587), `SMTP_USER` (Brevo's SMTP login from its SMTP & API page), `SMTP_PASSWORD` (Brevo's
  SMTP key; never the account's password; its variable not viewable by users), `ALERT_EMAIL_FROM`
  (`alerts@buildsecureprotect.com`, a sender verified in Brevo on the authenticated domain), `ALERT_EMAIL_TO` (who gets them, separated by commas), and
  `ALERT_SERVERS` (each game server as `Name=host:port`, so the panel can tell frozen from crashed). The panel's console
  `alerts` says whether email is on and which variable is missing; `test-email` sends a test. The panel needs no new
  grant: its table `panel_alerts` is made in `bsp_panel` when it starts.
- **Updating to panel 0.12.0 (times without alert emails).** Nothing new on the game servers, no new grant and no new
  variable: update the panel as above.
- **Updating to panel 0.13.0 with BSP-Server Utilities 0.29.0 (KITS on BSP-Core 1.29.1).** For the new KITS parts
  (a refused stack named by its slot, the next time from BSP-Core, the note when another server's change at the same
  moment won) each game server needs **BSP-Core 1.29.1** and **BSP-Server Utilities 0.29.0**. Both can go on one
  server at a time (BSP-Core's protocol is still 26, this mod's still 14) and need no new modpack, grant or config
  change. Then update the panel to 0.13.0 as above. A server still on older ones answers the KITS tab as 0.11.0 did.
  Mod 0.29.0 also puts the server's address in its snapshot (Pterodactyl's `SERVER_IP` and `SERVER_PORT`), so server
  alerts can check its port without an `ALERT_SERVERS` entry. A server whose allocation is 0.0.0.0 or 127.0.0.1 sends
  none: keep it in `ALERT_SERVERS`, which always wins. Panel 0.13.0 also has 0.12.0's times without alerts.
- **Updating to panel 0.16.0 (trusted devices).** Nothing new on the game servers, no new grant and no new variable:
  the panel adds columns to its own tables `panel_sessions` and `panel_staff` in `bsp_panel` when it starts. Update the
  panel as above, then raise Cloudflare's session to `1 month` (part 8, "Set up earlier, with `1 week`?").
- **Updating to panel 0.18.0 with BSP-Server Utilities 0.34.0 (the MODS tab).** First BSP-Server Utilities 0.34.0 on
  every game server (it makes the table `bsp_su_web_mods` when it starts and writes its jars there; players need no new
  modpack for it, the protocol is still 16, but put the jar in the modpack when convenient: it adds the Action Log kind
  Mods to the in-game Logs tab). Then update the panel as above. Without part 15 the MODS tab only says what is missing;
  everything else works as before.
- **Updating to panel 0.19.0 (ACCESS; the panel's 0.19.0, not BSP-Server Utilities' 0.19.0 above).** Only the panel changes; BSP-Server Utilities stays 0.34.0 and the game
  servers need nothing. Update the panel as above. Without BSP-Velocity Additions 0.4.0 reporting, More › Access
  says the proxy isn't reporting and everything else works as before. Part 16 has the rest.
- **Times without alert emails.** On WORLDS, Admins and Owners add RESTART WINDOWS (for the scheduled restarts: the
  servers, the days, from and to in UK time), switch to MAINTENANCE (no alerts for 6 hours, then on again by itself
  with an email) or PAUSED (no alerts until someone presses RESUME ALERTS; asks first; emails when paused and resumed).
  Kept in `bsp_panel` (`panel_alert_windows`, `panel_alert_mode`), so a pause survives a panel restart.
- **Restarts.** The panel, Redis, MariaDB and the game servers can each be restarted on their own: each reconnects by
  itself (Redis within 30 seconds). A game server that starts before MariaDB answers waits for it (its console says
  `storage connected` when it does) and refuses banned players from its own copy of the bans meanwhile.
