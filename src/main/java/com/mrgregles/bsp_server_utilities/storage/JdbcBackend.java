package com.mrgregles.bsp_server_utilities.storage;

import com.mrgregles.bsp_server_utilities.access.Staff;
import com.mrgregles.bsp_server_utilities.access.StaffData;
import com.mrgregles.bsp_server_utilities.access.StaffGroups;
import com.mrgregles.bsp_server_utilities.log.LogEntry;
import com.mrgregles.bsp_server_utilities.rules.Agreement;
import com.mrgregles.bsp_server_utilities.rules.RuleSet;
import org.jetbrains.annotations.Nullable;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * MySQL through plain JDBC, as BSP RankUp and BSP Region Guard do it. No driver is bundled: the usual MySQL driver is
 * used when the server has it, else the one BSP-Core's full jar carries (not its -slim jar); the driver is loaded before
 * connecting, so it does not matter which mod reaches the database first. One connection, reopened when it fails; used only from the
 * storage's worker thread. Tables: {@code <prefix>notices}; {@code <prefix>rules} (one row), {@code <prefix>rule_items},
 * {@code <prefix>rules_agreed}; {@code <prefix>staff_settings} (one row), {@code <prefix>staff_groups}, {@code <prefix>staff_seen}; {@code <prefix>log}, {@code <prefix>log_switches}; {@code <prefix>afk_settings} (one row); {@code <prefix>chunk_settings} (one row); {@code <prefix>despawn_settings} (one row); {@code <prefix>mob_settings} (one row); {@code <prefix>check_rules} (one row), {@code <prefix>check_setup} (one row); {@code <prefix>setup_state} (one row); {@code <prefix>players}, {@code <prefix>players_settings} (one row); {@code <prefix>support_settings} (one row); {@code <prefix>server_images} (one row), {@code <prefix>server_image_bytes}; {@code <prefix>web_servers} (a row per server, the staff web panel's snapshots), {@code <prefix>web_chat} (public chat for the panel, 30 days); {@code <prefix>web_mods} (a row per server, its jars in {@code mods} for the panel's MODS tab); {@code <prefix>tutorials} (a row per tutorial copy: draft or published), {@code <prefix>tutorial_progress} (a row per player and tutorial); {@code <prefix>referral_settings} (one row), {@code <prefix>referral_codes}, {@code <prefix>referrals} (SU-236).
 */
public final class JdbcBackend implements StorageBackend {
    /** The MySQL drivers looked for, in order: the usual one, then the copy inside BSP-Core's full jar. */
    public static final List<String> DRIVERS = List.of("com.mysql.cj.jdbc.Driver", "com.mrgregles.bsp_core.shaded.mysql.cj.jdbc.Driver");
    @Nullable
    private static volatile String driver;
    private final StorageSettings.Database settings;
    private final String url, prefix;
    private Connection connection;

    public JdbcBackend(StorageSettings.Database settings) {
        this.settings = settings;
        this.url = "jdbc:mysql://" + settings.host() + ":" + settings.port() + "/" + settings.database()
                + "?useSSL=" + settings.ssl() + "&allowPublicKeyRetrieval=true&characterEncoding=utf8&connectTimeout=5000&socketTimeout=15000";
        this.prefix = settings.tablePrefix();
    }

    private Connection conn() throws SQLException {
        if (connection == null || connection.isClosed() || !connection.isValid(2)) {
            if (connection != null) {
                try {
                    connection.close();
                } catch (SQLException ignored) {
                    // reopening anyway
                }
            }
            if (loadDriver() == null) {
                throw new SQLException("No MySQL driver: install BSP-Core's full jar (not the -slim one) or a MySQL connector");
            }
            connection = DriverManager.getConnection(url, settings.user(), settings.password());
        }
        return connection;
    }

    /** Loads the first MySQL driver this server has (a driver registers itself when loaded); its class name, or null. */
    @Nullable
    public static String loadDriver() {
        String d = driver;
        if (d != null) {
            return d;
        }
        for (String name : DRIVERS) {
            try {
                Class.forName(name, true, JdbcBackend.class.getClassLoader());
                driver = name;
                return name;
            } catch (ClassNotFoundException | LinkageError ignored) {
                // not on this server
            }
        }
        return null;
    }

    @Override
    public void init() throws SQLException {
        try (Statement st = conn().createStatement()) {
            st.executeUpdate("CREATE TABLE IF NOT EXISTS " + prefix + "notices (id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY, uid VARCHAR(36) NOT NULL, created_at BIGINT NOT NULL, source VARCHAR(64) NOT NULL, kind VARCHAR(32) NOT NULL, payload MEDIUMTEXT, KEY created (created_at)) DEFAULT CHARSET=utf8mb4");
            st.executeUpdate("CREATE TABLE IF NOT EXISTS " + prefix + "rules (id INT NOT NULL PRIMARY KEY, heading VARCHAR(64) NOT NULL, intro VARCHAR(320) NOT NULL, leave_message VARCHAR(320) NOT NULL, version INT NOT NULL, revision BIGINT NOT NULL) DEFAULT CHARSET=utf8mb4");
            st.executeUpdate("CREATE TABLE IF NOT EXISTS " + prefix + "rule_items (pos INT NOT NULL PRIMARY KEY, title VARCHAR(96) NOT NULL, text TEXT NOT NULL) DEFAULT CHARSET=utf8mb4");
            st.executeUpdate("CREATE TABLE IF NOT EXISTS " + prefix + "rules_agreed (uuid CHAR(36) NOT NULL PRIMARY KEY, name VARCHAR(32) NOT NULL, version INT NOT NULL, agreed_at BIGINT NOT NULL, server VARCHAR(64) NOT NULL, KEY version (version)) DEFAULT CHARSET=utf8mb4");
            st.executeUpdate("CREATE TABLE IF NOT EXISTS " + prefix + "staff_settings (id INT NOT NULL PRIMARY KEY, operators BOOLEAN NOT NULL, revision BIGINT NOT NULL) DEFAULT CHARSET=utf8mb4");
            st.executeUpdate("CREATE TABLE IF NOT EXISTS " + prefix + "staff_groups (pos INT NOT NULL PRIMARY KEY, grp VARCHAR(64) NOT NULL, label VARCHAR(48) NOT NULL, colour INT NOT NULL) DEFAULT CHARSET=utf8mb4");
            st.executeUpdate("CREATE TABLE IF NOT EXISTS " + prefix + "staff_seen (uuid CHAR(36) NOT NULL PRIMARY KEY, name VARCHAR(32) NOT NULL, seen_at BIGINT NOT NULL, server VARCHAR(64) NOT NULL) DEFAULT CHARSET=utf8mb4");
            st.executeUpdate("CREATE TABLE IF NOT EXISTS " + prefix + "log (id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY, uid VARCHAR(36) NOT NULL, at_ms BIGINT NOT NULL, server VARCHAR(64) NOT NULL, actor_id VARCHAR(36) NOT NULL, actor VARCHAR(32) NOT NULL, role_group VARCHAR(64) NOT NULL, role_label VARCHAR(48) NOT NULL, colour INT NOT NULL, kind VARCHAR(16) NOT NULL, text TEXT NOT NULL, UNIQUE KEY uid (uid), KEY at (at_ms)) DEFAULT CHARSET=utf8mb4");
            st.executeUpdate("CREATE TABLE IF NOT EXISTS " + prefix + "log_switches (cmd VARCHAR(64) NOT NULL PRIMARY KEY, enabled BOOLEAN NOT NULL) DEFAULT CHARSET=utf8mb4");
            st.executeUpdate("CREATE TABLE IF NOT EXISTS " + prefix + "despawn_settings (id INT NOT NULL PRIMARY KEY, settings MEDIUMTEXT NOT NULL, revision BIGINT NOT NULL) DEFAULT CHARSET=utf8mb4");
            st.executeUpdate("CREATE TABLE IF NOT EXISTS " + prefix + "mob_settings (id INT NOT NULL PRIMARY KEY, settings MEDIUMTEXT NOT NULL, revision BIGINT NOT NULL) DEFAULT CHARSET=utf8mb4");
            st.executeUpdate("CREATE TABLE IF NOT EXISTS " + prefix + "check_rules (id INT NOT NULL PRIMARY KEY, rules MEDIUMTEXT NOT NULL, revision BIGINT NOT NULL) DEFAULT CHARSET=utf8mb4");
            st.executeUpdate("CREATE TABLE IF NOT EXISTS " + prefix + "check_setup (id INT NOT NULL PRIMARY KEY, setup MEDIUMTEXT NOT NULL, revision BIGINT NOT NULL) DEFAULT CHARSET=utf8mb4");
            st.executeUpdate("CREATE TABLE IF NOT EXISTS " + prefix + "setup_state (id INT NOT NULL PRIMARY KEY, state MEDIUMTEXT NOT NULL, revision BIGINT NOT NULL) DEFAULT CHARSET=utf8mb4");
            st.executeUpdate("CREATE TABLE IF NOT EXISTS " + prefix + "players (uuid CHAR(36) NOT NULL PRIMARY KEY, name VARCHAR(32) NOT NULL, first_at BIGINT NOT NULL, first_server VARCHAR(64) NOT NULL, KEY first_at (first_at)) DEFAULT CHARSET=utf8mb4");
            st.executeUpdate("CREATE TABLE IF NOT EXISTS " + prefix + "players_settings (id INT NOT NULL PRIMARY KEY, settings TEXT NOT NULL, revision BIGINT NOT NULL) DEFAULT CHARSET=utf8mb4");
            st.executeUpdate("CREATE TABLE IF NOT EXISTS " + prefix + "support_settings (id INT NOT NULL PRIMARY KEY, settings TEXT NOT NULL, revision BIGINT NOT NULL) DEFAULT CHARSET=utf8mb4");
            st.executeUpdate("CREATE TABLE IF NOT EXISTS " + prefix + "server_images (id INT NOT NULL PRIMARY KEY, images MEDIUMTEXT NOT NULL, revision BIGINT NOT NULL) DEFAULT CHARSET=utf8mb4");
            st.executeUpdate("CREATE TABLE IF NOT EXISTS " + prefix + "server_image_bytes (id CHAR(40) NOT NULL PRIMARY KEY, png MEDIUMBLOB NOT NULL) DEFAULT CHARSET=utf8mb4");
            st.executeUpdate("CREATE TABLE IF NOT EXISTS " + prefix + "web_servers (server VARCHAR(64) NOT NULL PRIMARY KEY, at_ms BIGINT NOT NULL, snapshot MEDIUMTEXT NOT NULL) DEFAULT CHARSET=utf8mb4");
            st.executeUpdate(WEB_CHAT_TABLE.replace("<prefix>", prefix)); // the staff web panel's chat (SU-36); the panel makes the same table
            st.executeUpdate(WEB_MODS_TABLE.replace("<prefix>", prefix)); // the MODS tab (SU-246): each server's jars in mods, written at start
            // network bans (SU-44): kept for good, read by every server at start, every minute and on a notice; the panel lists them
            st.executeUpdate("CREATE TABLE IF NOT EXISTS " + prefix + "bans (id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY, uuid CHAR(36) NOT NULL, name VARCHAR(32) NOT NULL,"
                    + " reason VARCHAR(200) NOT NULL, note VARCHAR(600) NOT NULL, by_name VARCHAR(32) NOT NULL, at_ms BIGINT NOT NULL, until_ms BIGINT NOT NULL,"
                    + " lifted_at BIGINT NOT NULL DEFAULT 0, lifted_by VARCHAR(32) NOT NULL DEFAULT '', edited_at BIGINT NOT NULL DEFAULT 0, KEY uuid (uuid), KEY at (at_ms)) DEFAULT CHARSET=utf8mb4");
            // the staff web panel's item pictures (SU-41): one row per export, the newest one's zip in parts
            st.executeUpdate("CREATE TABLE IF NOT EXISTS " + prefix + "web_items (id BIGINT NOT NULL PRIMARY KEY, at_ms BIGINT NOT NULL, made_by VARCHAR(32) NOT NULL,"
                    + " server VARCHAR(64) NOT NULL, items INT NOT NULL, tabs INT NOT NULL, mods INT NOT NULL, size INT NOT NULL, parts INT NOT NULL, sha256 CHAR(64) NOT NULL) DEFAULT CHARSET=utf8mb4");
            st.executeUpdate("CREATE TABLE IF NOT EXISTS " + prefix + "web_item_parts (export BIGINT NOT NULL, part INT NOT NULL, data MEDIUMBLOB NOT NULL, PRIMARY KEY (export, part)) DEFAULT CHARSET=utf8mb4");
            st.executeUpdate("CREATE TABLE IF NOT EXISTS " + prefix + "chunk_settings (id INT NOT NULL PRIMARY KEY, settings TEXT NOT NULL, revision BIGINT NOT NULL) DEFAULT CHARSET=utf8mb4");
            st.executeUpdate("CREATE TABLE IF NOT EXISTS " + prefix + "afk_settings (id INT NOT NULL PRIMARY KEY, enabled BOOLEAN NOT NULL, afk_minutes INT NOT NULL, kick BOOLEAN NOT NULL, kick_minutes INT NOT NULL, message VARCHAR(320) NOT NULL, revision BIGINT NOT NULL, macros BOOLEAN NOT NULL DEFAULT TRUE) DEFAULT CHARSET=utf8mb4");
            // Compact Machines rooms (SU-54): one row per room per server; a room is (server, x, z), never the chunk alone
            st.executeUpdate("CREATE TABLE IF NOT EXISTS " + prefix + "cm_rooms (server VARCHAR(64) NOT NULL, x INT NOT NULL, z INT NOT NULL, owner CHAR(36) NOT NULL,"
                    + " size INT NOT NULL, name VARCHAR(64) NOT NULL, machine VARCHAR(160) NOT NULL, machines INT NOT NULL, state VARCHAR(16) NOT NULL,"
                    + " grace_until BIGINT NOT NULL, reason VARCHAR(32) NOT NULL, told BOOLEAN NOT NULL, owner_name VARCHAR(16) NOT NULL DEFAULT '', PRIMARY KEY (server, x, z), KEY owner (owner)) DEFAULT CHARSET=utf8mb4");
            st.executeUpdate("CREATE TABLE IF NOT EXISTS " + prefix + "cm_servers (server VARCHAR(64) NOT NULL PRIMARY KEY, heard_at BIGINT NOT NULL) DEFAULT CHARSET=utf8mb4");
            st.executeUpdate(STEALS_TABLE.replace("<prefix>", prefix)); // totem steals for the staff panel (SU-95), kept 90 days
            st.executeUpdate(TALKS_TABLE.replace("<prefix>", prefix)); // private staff messages (SU-105), lines kept 90 days
            st.executeUpdate(TALK_LINES_TABLE.replace("<prefix>", prefix));
            st.executeUpdate("CREATE TABLE IF NOT EXISTS " + prefix + "tutorials (id CHAR(36) NOT NULL, stage VARCHAR(9) NOT NULL, name VARCHAR(64) NOT NULL, revision BIGINT NOT NULL,"
                    + " deleted BOOLEAN NOT NULL, body MEDIUMTEXT NOT NULL, PRIMARY KEY (id, stage)) DEFAULT CHARSET=utf8mb4"); // tutorials (SU-137): the copy as SNBT
            st.executeUpdate("CREATE TABLE IF NOT EXISTS " + prefix + "tutorial_progress (uuid CHAR(36) NOT NULL, tutorial CHAR(36) NOT NULL, state VARCHAR(9) NOT NULL, point INT NOT NULL,"
                    + " reached BOOLEAN NOT NULL, history TEXT NOT NULL, at_ms BIGINT NOT NULL, PRIMARY KEY (uuid, tutorial), KEY tutorial (tutorial)) DEFAULT CHARSET=utf8mb4"); // players' places (SU-138)
            st.executeUpdate(SEEN_TABLE.replace("<prefix>", prefix)); // where each player was last seen, for the staff panel (SU-114); one row per player
            // referrals (SU-236): the network's settings, one code per player (a code belongs to one player), one row per player new to the network
            st.executeUpdate("CREATE TABLE IF NOT EXISTS " + prefix + "referral_settings (id INT NOT NULL PRIMARY KEY, settings TEXT NOT NULL, revision BIGINT NOT NULL) DEFAULT CHARSET=utf8mb4");
            st.executeUpdate("CREATE TABLE IF NOT EXISTS " + prefix + "referral_codes (uuid CHAR(36) NOT NULL PRIMARY KEY, name VARCHAR(32) NOT NULL, code CHAR(6) NOT NULL,"
                    + " made_at BIGINT NOT NULL, UNIQUE KEY code (code)) DEFAULT CHARSET=utf8mb4");
            st.executeUpdate("CREATE TABLE IF NOT EXISTS " + prefix + "referrals (uuid CHAR(36) NOT NULL PRIMARY KEY, name VARCHAR(32) NOT NULL, referrer CHAR(36) NULL,"
                    + " referrer_name VARCHAR(32) NOT NULL DEFAULT '', code VARCHAR(6) NOT NULL DEFAULT '', asked_at BIGINT NOT NULL, used_at BIGINT NOT NULL DEFAULT 0,"
                    + " minutes INT NOT NULL DEFAULT 0, state VARCHAR(9) NOT NULL, tries INT NOT NULL DEFAULT 0, paid_at BIGINT NOT NULL DEFAULT 0,"
                    + " cancelled_by VARCHAR(32) NOT NULL DEFAULT '', rewards MEDIUMTEXT NULL, handed INT NOT NULL DEFAULT 0, KEY referrer (referrer), KEY state (state)) DEFAULT CHARSET=utf8mb4");
            if (!hasColumn(prefix + "referrals", "rewards")) { // a referrals table from before the payout (SU-238; never released: development databases)
                st.executeUpdate("ALTER TABLE " + prefix + "referrals ADD COLUMN rewards MEDIUMTEXT NULL");
            }
            if (!hasColumn(prefix + "referrals", "told_referrer")) { // the payout popups shown (SU-239; never released: development databases)
                st.executeUpdate("ALTER TABLE " + prefix + "referrals ADD COLUMN told_referrer BOOLEAN NOT NULL DEFAULT FALSE, ADD COLUMN told_new BOOLEAN NOT NULL DEFAULT FALSE");
            }
            if (!hasColumn(prefix + "referrals", "handed")) { // what each payout's handover did (SU-241; never released: development databases, whose payouts count as handed over)
                st.executeUpdate("ALTER TABLE " + prefix + "referrals ADD COLUMN handed INT NOT NULL DEFAULT 0");
                st.executeUpdate("UPDATE " + prefix + "referrals SET handed = " + com.mrgregles.bsp_server_utilities.referral.ReferralStore.HANDED_ALL + " WHERE state = 'paid'");
            }
            // the stacks owed from paid referrals, one row per stack, taken once only (SU-239, D1011)
            st.executeUpdate("CREATE TABLE IF NOT EXISTS " + prefix + "referral_claims (id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY, owner CHAR(36) NOT NULL,"
                    + " referral CHAR(36) NOT NULL, side VARCHAR(8) NOT NULL, item MEDIUMTEXT NOT NULL, made_at BIGINT NOT NULL, expires_at BIGINT NOT NULL,"
                    + " KEY owner (owner), KEY expires (expires_at)) DEFAULT CHARSET=utf8mb4");
            if (!hasColumn(prefix + "talks", "last_kind")) { // a talks table from before the audit of SU-111 (never released; development databases)
                st.executeUpdate("ALTER TABLE " + prefix + "talks ADD COLUMN last_kind VARCHAR(8) NOT NULL DEFAULT '', ADD KEY open_talks (is_open)");
            }
            warnCharsets();
            if (!hasColumn(prefix + "steals", "line")) { // a steals table from before the signed copy (never released; development databases)
                st.executeUpdate("ALTER TABLE " + prefix + "steals ADD COLUMN line TEXT NULL");
            }
            if (!hasColumn(prefix + "steals", "ticks")) { // the same, before the ticks
                st.executeUpdate("ALTER TABLE " + prefix + "steals ADD COLUMN ticks INT NOT NULL DEFAULT 0");
            }
            if (!hasColumn(prefix + "afk_settings", "macros")) { // a table from before the macros switch (0.6.0 and older): on for the network
                st.executeUpdate("ALTER TABLE " + prefix + "afk_settings ADD COLUMN macros BOOLEAN NOT NULL DEFAULT TRUE");
            }
        }
    }

    /**
     * Tables made before every table said utf8mb4 take the database's default (latin1 on many MariaDB servers), where an
     * emoji in a ban reason or a panel line fails to be written (audit). Said once at start with the line that fixes it;
     * not changed by itself (converting a large Action Log takes a while and is the owner's call).
     */
    private void warnCharsets() {
        List<String> old = new ArrayList<>();
        try (PreparedStatement ps = conn().prepareStatement("SELECT TABLE_NAME, TABLE_COLLATION FROM information_schema.TABLES WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME LIKE ?")) {
            ps.setString(1, prefix.replace("_", "\\_") + "%");
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    String c = rs.getString(2);
                    if (c != null && !c.startsWith("utf8mb4")) {
                        old.add(rs.getString(1));
                    }
                }
            }
        } catch (SQLException e) {
            return; // only a warning
        }
        if (!old.isEmpty()) {
            com.mrgregles.bsp_server_utilities.BSPServerUtilities.LOGGER.warn("BSP-Server Utilities: {} shared tables are not utf8mb4, so emoji and some symbols cannot be stored in them: {}. Once, with the servers stopped: {}",
                    old.size(), old, String.join(" ", old.stream().map(t -> "ALTER TABLE " + t + " CONVERT TO CHARACTER SET utf8mb4;").toList()));
        }
    }

    private boolean hasColumn(String table, String column) throws SQLException {
        java.sql.DatabaseMetaData meta = conn().getMetaData();
        try (ResultSet rs = meta.getColumns(conn().getCatalog(), null, table, column)) {
            return rs.next();
        }
    }

    @Override
    public long publish(Notice n) throws SQLException {
        try (PreparedStatement ps = conn().prepareStatement("INSERT INTO " + prefix + "notices (uid, created_at, source, kind, payload) VALUES (?, ?, ?, ?, ?)", Statement.RETURN_GENERATED_KEYS)) {
            ps.setString(1, n.uid());
            ps.setLong(2, n.createdAt());
            ps.setString(3, n.source());
            ps.setString(4, n.kind());
            ps.setString(5, n.payload());
            ps.executeUpdate();
            try (ResultSet keys = ps.getGeneratedKeys()) {
                return keys.next() ? keys.getLong(1) : 0;
            }
        }
    }

    @Override
    public List<Notice> fetchNoticesAfter(long id, int limit) throws SQLException {
        List<Notice> out = new ArrayList<>();
        try (PreparedStatement ps = conn().prepareStatement("SELECT id, uid, created_at, source, kind, payload FROM " + prefix + "notices WHERE id > ? ORDER BY id LIMIT ?")) {
            ps.setLong(1, id);
            ps.setInt(2, limit);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    out.add(new Notice(rs.getLong(1), rs.getString(2), rs.getLong(3), rs.getString(4), rs.getString(5), rs.getString(6)));
                }
            }
        }
        return out;
    }

    @Override
    public long latestNoticeId() throws SQLException {
        try (Statement st = conn().createStatement(); ResultSet rs = st.executeQuery("SELECT COALESCE(MAX(id), 0) FROM " + prefix + "notices")) {
            return rs.next() ? rs.getLong(1) : 0;
        }
    }

    @Override
    public int pruneNotices(long beforeMs) throws SQLException {
        try (PreparedStatement ps = conn().prepareStatement("DELETE FROM " + prefix + "notices WHERE created_at < ?")) {
            ps.setLong(1, beforeMs);
            return ps.executeUpdate();
        }
    }

    @Override
    @Nullable
    public RuleSet loadRules() throws SQLException {
        String heading, intro, leave;
        int version;
        long revision;
        try (Statement st = conn().createStatement(); ResultSet rs = st.executeQuery("SELECT heading, intro, leave_message, version, revision FROM " + prefix + "rules WHERE id = 1")) {
            if (!rs.next()) {
                return null;
            }
            heading = rs.getString(1);
            intro = rs.getString(2);
            leave = rs.getString(3);
            version = rs.getInt(4);
            revision = rs.getLong(5);
        }
        List<RuleSet.Rule> rules = new ArrayList<>();
        try (Statement st = conn().createStatement(); ResultSet rs = st.executeQuery("SELECT title, text FROM " + prefix + "rule_items ORDER BY pos")) {
            while (rs.next()) {
                rules.add(new RuleSet.Rule(rs.getString(1), rs.getString(2)));
            }
        }
        return new RuleSet(heading, intro, leave, rules, version, revision).sanitised();
    }

    private static final String BAN_COLS = "id, uuid, name, reason, note, by_name, at_ms, until_ms, lifted_at, lifted_by, edited_at";

    private static Ban readBan(ResultSet rs) throws SQLException {
        return new Ban(rs.getLong(1), java.util.UUID.fromString(rs.getString(2)), rs.getString(3), rs.getString(4), rs.getString(5), rs.getString(6), rs.getLong(7), rs.getLong(8),
                rs.getLong(9), rs.getString(10), rs.getLong(11));
    }

    @Override
    public List<Ban> loadActiveBans(long now) throws SQLException {
        List<Ban> out = new ArrayList<>();
        try (PreparedStatement ps = conn().prepareStatement("SELECT " + BAN_COLS + " FROM " + prefix + "bans WHERE lifted_at = 0 AND (until_ms = 0 OR until_ms > ?)")) {
            ps.setLong(1, now);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    out.add(readBan(rs));
                }
            }
        }
        return out;
    }

    @Override
    public long insertBan(Ban b) throws SQLException {
        try (PreparedStatement ps = conn().prepareStatement("INSERT INTO " + prefix + "bans (uuid, name, reason, note, by_name, at_ms, until_ms) VALUES (?, ?, ?, ?, ?, ?, ?)",
                Statement.RETURN_GENERATED_KEYS)) {
            ps.setString(1, b.player().toString());
            ps.setString(2, b.name());
            ps.setString(3, b.reason());
            ps.setString(4, b.note());
            ps.setString(5, b.by());
            ps.setLong(6, b.atMs());
            ps.setLong(7, b.untilMs());
            ps.executeUpdate();
            try (ResultSet keys = ps.getGeneratedKeys()) {
                return keys.next() ? keys.getLong(1) : 0;
            }
        }
    }

    @Override
    public boolean liftBan(long id, String by, long at) throws SQLException {
        try (PreparedStatement ps = conn().prepareStatement("UPDATE " + prefix + "bans SET lifted_at = ?, lifted_by = ? WHERE id = ? AND lifted_at = 0")) {
            ps.setLong(1, at);
            ps.setString(2, by);
            ps.setLong(3, id);
            return ps.executeUpdate() > 0;
        }
    }

    @Override
    public boolean editBan(long id, long untilMs, String reason, String note, long at) throws SQLException {
        try (PreparedStatement ps = conn().prepareStatement("UPDATE " + prefix + "bans SET until_ms = ?, reason = ?, note = ?, edited_at = ? WHERE id = ? AND lifted_at = 0")) {
            ps.setLong(1, untilMs);
            ps.setString(2, reason);
            ps.setString(3, note);
            ps.setLong(4, at);
            ps.setLong(5, id);
            return ps.executeUpdate() > 0;
        }
    }

    @Override
    public Ban ban(long id) throws SQLException {
        try (PreparedStatement ps = conn().prepareStatement("SELECT " + BAN_COLS + " FROM " + prefix + "bans WHERE id = ?")) {
            ps.setLong(1, id);
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next() ? readBan(rs) : null;
            }
        }
    }

    @Override
    public void saveWebItems(WebItemsExport e, List<byte[]> parts) throws SQLException {
        Connection c = conn();
        // the parts first, one statement each (each up to 512 KB, under MySQL's packet limit), then the row that points at them
        try (PreparedStatement ps = c.prepareStatement("INSERT INTO " + prefix + "web_item_parts (export, part, data) VALUES (?, ?, ?)")) {
            for (int i = 0; i < parts.size(); i++) {
                ps.setLong(1, e.id());
                ps.setInt(2, i);
                ps.setBytes(3, parts.get(i));
                ps.executeUpdate();
            }
        }
        try (PreparedStatement ps = c.prepareStatement("INSERT INTO " + prefix + "web_items (id, at_ms, made_by, server, items, tabs, mods, size, parts, sha256) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?)")) {
            ps.setLong(1, e.id());
            ps.setLong(2, e.atMs());
            ps.setString(3, e.by());
            ps.setString(4, e.server());
            ps.setInt(5, e.items());
            ps.setInt(6, e.tabs());
            ps.setInt(7, e.mods());
            ps.setInt(8, e.size());
            ps.setInt(9, e.parts());
            ps.setString(10, e.sha256());
            ps.executeUpdate();
        }
        try (PreparedStatement ps = c.prepareStatement("DELETE FROM " + prefix + "web_item_parts WHERE export < ?")) {
            ps.setLong(1, e.id()); // older exports' pictures are not needed any more
            ps.executeUpdate();
        }
    }

    @Override
    public void saveRules(RuleSet r) throws SQLException {
        Connection c = conn();
        boolean auto = c.getAutoCommit();
        c.setAutoCommit(false);
        try {
            try (PreparedStatement ps = c.prepareStatement("INSERT INTO " + prefix + "rules (id, heading, intro, leave_message, version, revision) VALUES (1, ?, ?, ?, ?, ?) "
                    + "ON DUPLICATE KEY UPDATE heading = VALUES(heading), intro = VALUES(intro), leave_message = VALUES(leave_message), version = VALUES(version), revision = VALUES(revision)")) {
                ps.setString(1, r.heading());
                ps.setString(2, r.intro());
                ps.setString(3, r.leaveMessage());
                ps.setInt(4, r.version());
                ps.setLong(5, r.revision());
                ps.executeUpdate();
            }
            try (Statement st = c.createStatement()) {
                st.executeUpdate("DELETE FROM " + prefix + "rule_items");
            }
            try (PreparedStatement ps = c.prepareStatement("INSERT INTO " + prefix + "rule_items (pos, title, text) VALUES (?, ?, ?)")) {
                for (int i = 0; i < r.rules().size(); i++) {
                    ps.setInt(1, i);
                    ps.setString(2, r.rules().get(i).title());
                    ps.setString(3, r.rules().get(i).text());
                    ps.addBatch();
                }
                ps.executeBatch();
            }
            c.commit();
        } catch (SQLException e) {
            c.rollback();
            throw e;
        } finally {
            c.setAutoCommit(auto);
        }
    }

    @Override
    @Nullable
    public Agreement loadAgreement(UUID player) throws SQLException {
        try (PreparedStatement ps = conn().prepareStatement("SELECT version, agreed_at, server, name FROM " + prefix + "rules_agreed WHERE uuid = ?")) {
            ps.setString(1, player.toString());
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next() ? new Agreement(rs.getInt(1), rs.getLong(2), rs.getString(3), rs.getString(4)) : null;
            }
        }
    }

    @Override
    public void saveAgreement(UUID player, @Nullable Agreement a) throws SQLException {
        if (a == null) {
            try (PreparedStatement ps = conn().prepareStatement("DELETE FROM " + prefix + "rules_agreed WHERE uuid = ?")) {
                ps.setString(1, player.toString());
                ps.executeUpdate();
            }
            return;
        }
        try (PreparedStatement ps = conn().prepareStatement("INSERT INTO " + prefix + "rules_agreed (uuid, name, version, agreed_at, server) VALUES (?, ?, ?, ?, ?) "
                + "ON DUPLICATE KEY UPDATE name = VALUES(name), version = VALUES(version), agreed_at = VALUES(agreed_at), server = VALUES(server)")) {
            ps.setString(1, player.toString());
            ps.setString(2, a.name());
            ps.setInt(3, a.version());
            ps.setLong(4, a.agreedAtMs());
            ps.setString(5, a.server());
            ps.executeUpdate();
        }
    }

    @Override
    public int countAgreed(int version) throws SQLException {
        try (PreparedStatement ps = conn().prepareStatement("SELECT COUNT(*) FROM " + prefix + "rules_agreed WHERE version >= ?")) {
            ps.setInt(1, version);
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next() ? rs.getInt(1) : 0;
            }
        }
    }

    @Override
    @Nullable
    public com.mrgregles.bsp_server_utilities.afk.AfkSettings loadAfkSettings() throws SQLException {
        try (Statement st = conn().createStatement(); ResultSet rs = st.executeQuery("SELECT enabled, afk_minutes, kick, kick_minutes, message, revision, macros FROM " + prefix + "afk_settings WHERE id = 1")) {
            if (!rs.next()) {
                return null;
            }
            return new com.mrgregles.bsp_server_utilities.afk.AfkSettings(rs.getBoolean(1), rs.getInt(2), rs.getBoolean(3), rs.getInt(4), rs.getString(5), rs.getBoolean(7), rs.getLong(6)).sanitised();
        }
    }

    @Override
    public void saveAfkSettings(com.mrgregles.bsp_server_utilities.afk.AfkSettings s) throws SQLException {
        try (PreparedStatement ps = conn().prepareStatement("INSERT INTO " + prefix + "afk_settings (id, enabled, afk_minutes, kick, kick_minutes, message, revision, macros) VALUES (1, ?, ?, ?, ?, ?, ?, ?)"
                + " ON DUPLICATE KEY UPDATE enabled = VALUES(enabled), afk_minutes = VALUES(afk_minutes), kick = VALUES(kick), kick_minutes = VALUES(kick_minutes), message = VALUES(message), revision = VALUES(revision), macros = VALUES(macros)")) {
            ps.setBoolean(1, s.enabled());
            ps.setInt(2, s.afkMinutes());
            ps.setBoolean(3, s.kick());
            ps.setInt(4, s.kickMinutes());
            ps.setString(5, s.message());
            ps.setLong(6, s.revision());
            ps.setBoolean(7, s.macros());
            ps.executeUpdate();
        }
    }

    @Override
    @Nullable
    public com.mrgregles.bsp_server_utilities.setup.SetupState loadSetupState() throws SQLException {
        try (Statement st = conn().createStatement(); ResultSet rs = st.executeQuery("SELECT state FROM " + prefix + "setup_state WHERE id = 1")) {
            return rs.next() ? com.mrgregles.bsp_server_utilities.setup.SetupState.decode(rs.getString(1)) : null;
        }
    }

    @Override
    public void saveSetupState(com.mrgregles.bsp_server_utilities.setup.SetupState s) throws SQLException {
        try (PreparedStatement ps = conn().prepareStatement("INSERT INTO " + prefix + "setup_state (id, state, revision) VALUES (1, ?, ?)"
                + " ON DUPLICATE KEY UPDATE state = VALUES(state), revision = VALUES(revision)")) {
            ps.setString(1, s.encode());
            ps.setLong(2, s.revision());
            ps.executeUpdate();
        }
    }

    @Override
    @Nullable
    public com.mrgregles.bsp_server_utilities.players.Joined playerByName(String name) throws SQLException {
        try (PreparedStatement ps = conn().prepareStatement("SELECT uuid, name, first_at, first_server FROM " + prefix + "players WHERE name = ? LIMIT 1")) {
            ps.setString(1, name); // the table's utf8mb4 collation compares without case
            try (ResultSet rs = ps.executeQuery()) {
                if (rs.next()) {
                    UUID id = uuidOrNull(rs.getString(1));
                    return id == null ? null : new com.mrgregles.bsp_server_utilities.players.Joined(id, rs.getString(2), rs.getLong(3), rs.getString(4));
                }
            }
        }
        return null;
    }

    @Override
    public boolean insertPlayer(com.mrgregles.bsp_server_utilities.players.Joined j) throws SQLException {
        try (PreparedStatement ps = conn().prepareStatement("INSERT IGNORE INTO " + prefix + "players (uuid, name, first_at, first_server) VALUES (?, ?, ?, ?)")) {
            ps.setString(1, j.id().toString());
            ps.setString(2, j.name());
            ps.setLong(3, j.atMs());
            ps.setString(4, j.server());
            if (ps.executeUpdate() > 0) {
                return true;
            }
        }
        // known already: the name as of this join, so the staff panel finds players by the name they use now (audit)
        try (PreparedStatement ps = conn().prepareStatement("UPDATE " + prefix + "players SET name = ? WHERE uuid = ? AND name <> ?")) {
            ps.setString(1, j.name());
            ps.setString(2, j.id().toString());
            ps.setString(3, j.name());
            ps.executeUpdate();
        }
        return false;
    }

    @Override
    public com.mrgregles.bsp_server_utilities.players.PlayerCounts playerCounts(long sinceMs, int limit) throws SQLException {
        int real;
        try (Statement st = conn().createStatement(); ResultSet rs = st.executeQuery("SELECT COUNT(*) FROM " + prefix + "players")) {
            real = rs.next() ? rs.getInt(1) : 0;
        }
        List<com.mrgregles.bsp_server_utilities.players.Joined> recent = new ArrayList<>();
        try (PreparedStatement ps = conn().prepareStatement("SELECT uuid, name, first_at, first_server FROM " + prefix + "players WHERE first_at >= ? ORDER BY first_at DESC LIMIT ?")) {
            ps.setLong(1, sinceMs);
            ps.setInt(2, limit);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    joined(rs).ifPresent(recent::add);
                }
            }
        }
        com.mrgregles.bsp_server_utilities.players.Joined newest = recent.isEmpty() ? null : recent.get(0);
        if (newest == null && real > 0) {
            try (Statement st = conn().createStatement(); ResultSet rs = st.executeQuery("SELECT uuid, name, first_at, first_server FROM " + prefix + "players ORDER BY first_at DESC LIMIT 1")) {
                if (rs.next()) {
                    newest = joined(rs).orElse(null);
                }
            }
        }
        return new com.mrgregles.bsp_server_utilities.players.PlayerCounts(real, recent, newest);
    }

    private static java.util.Optional<com.mrgregles.bsp_server_utilities.players.Joined> joined(ResultSet rs) throws SQLException {
        try {
            return java.util.Optional.of(new com.mrgregles.bsp_server_utilities.players.Joined(UUID.fromString(rs.getString(1)), rs.getString(2), rs.getLong(3), rs.getString(4)));
        } catch (IllegalArgumentException e) {
            return java.util.Optional.empty(); // not a player id
        }
    }

    @Override
    @Nullable
    public com.mrgregles.bsp_server_utilities.serverimages.ServerImageSet loadServerImages() throws SQLException {
        try (Statement st = conn().createStatement(); ResultSet rs = st.executeQuery("SELECT images FROM " + prefix + "server_images WHERE id = 1")) {
            return rs.next() ? com.mrgregles.bsp_server_utilities.serverimages.ServerImageSet.decode(rs.getString(1)) : null;
        }
    }

    @Override
    public void saveServerImages(com.mrgregles.bsp_server_utilities.serverimages.ServerImageSet set, Map<String, byte[]> bytes) throws SQLException {
        Connection c = conn();
        boolean auto = c.getAutoCommit();
        c.setAutoCommit(false);
        try {
            try (PreparedStatement ps = c.prepareStatement("INSERT IGNORE INTO " + prefix + "server_image_bytes (id, png) VALUES (?, ?)")) {
                for (Map.Entry<String, byte[]> e : bytes.entrySet()) {
                    ps.setString(1, e.getKey());
                    ps.setBytes(2, e.getValue());
                    ps.addBatch();
                }
                ps.executeBatch();
            }
            try (PreparedStatement ps = c.prepareStatement("INSERT INTO " + prefix + "server_images (id, images, revision) VALUES (1, ?, ?)"
                    + " ON DUPLICATE KEY UPDATE images = VALUES(images), revision = VALUES(revision)")) {
                ps.setString(1, set.encode());
                ps.setLong(2, set.revision());
                ps.executeUpdate();
            }
            java.util.Set<String> ids = set.ids();
            if (ids.isEmpty()) {
                try (Statement st = c.createStatement()) {
                    st.executeUpdate("DELETE FROM " + prefix + "server_image_bytes");
                }
            } else {
                String marks = String.join(", ", java.util.Collections.nCopies(ids.size(), "?"));
                try (PreparedStatement ps = c.prepareStatement("DELETE FROM " + prefix + "server_image_bytes WHERE id NOT IN (" + marks + ")")) {
                    int i = 1;
                    for (String id : ids) {
                        ps.setString(i++, id);
                    }
                    ps.executeUpdate();
                }
            }
            c.commit();
        } catch (SQLException e) {
            c.rollback();
            throw e;
        } finally {
            c.setAutoCommit(auto);
        }
    }

    @Override
    public void saveWebServer(String server, long atMs, String snapshot) throws SQLException {
        try (PreparedStatement ps = conn().prepareStatement("INSERT INTO " + prefix + "web_servers (server, at_ms, snapshot) VALUES (?, ?, ?)"
                + " ON DUPLICATE KEY UPDATE at_ms = VALUES(at_ms), snapshot = VALUES(snapshot)")) {
            ps.setString(1, server);
            ps.setLong(2, atMs);
            ps.setString(3, snapshot);
            ps.executeUpdate();
        }
    }

    /** The MODS tab's mod lists (SU-246, D1044): one row per server, replaced at each start; {@code mods} is the signed JSON of docs/API.md. */
    public static final String WEB_MODS_TABLE = "CREATE TABLE IF NOT EXISTS <prefix>web_mods (server VARCHAR(64) NOT NULL PRIMARY KEY, at_ms BIGINT NOT NULL,"
            + " ptero VARCHAR(36) NOT NULL DEFAULT '', mods MEDIUMTEXT NOT NULL) DEFAULT CHARSET=utf8mb4";

    @Override
    public void saveWebMods(WebMods row) throws SQLException {
        try (PreparedStatement ps = conn().prepareStatement("INSERT INTO " + prefix + "web_mods (server, at_ms, ptero, mods) VALUES (?, ?, ?, ?)"
                + " ON DUPLICATE KEY UPDATE at_ms = VALUES(at_ms), ptero = VALUES(ptero), mods = VALUES(mods)")) {
            ps.setString(1, row.server());
            ps.setLong(2, row.atMs());
            ps.setString(3, row.ptero());
            ps.setString(4, row.mods());
            ps.executeUpdate();
        }
        if (!row.ptero().isEmpty()) { // a server renamed keeps its Pterodactyl server: its old name's row goes (SU-252)
            try (PreparedStatement ps = conn().prepareStatement("DELETE FROM " + prefix + "web_mods WHERE ptero = ? AND server <> ?")) {
                ps.setString(1, row.ptero());
                ps.setString(2, row.server());
                int gone = ps.executeUpdate();
                if (gone > 0) {
                    com.mrgregles.bsp_server_utilities.BSPServerUtilities.LOGGER.warn("BSP-Server Utilities: removed {} mod list(s) of another server name on this Pterodactyl server ({}): "
                            + "renamed, or two servers share P_SERVER_UUID", gone, row.ptero());
                }
            }
        }
    }

    @Override
    public List<WebMods> loadWebMods() throws SQLException {
        List<WebMods> out = new ArrayList<>();
        try (Statement st = conn().createStatement(); ResultSet rs = st.executeQuery("SELECT server, at_ms, ptero, mods FROM " + prefix + "web_mods")) {
            while (rs.next()) {
                out.add(new WebMods(rs.getString(1), rs.getLong(2), rs.getString(3), rs.getString(4)));
            }
        }
        return out;
    }

    /** The chat table, word for word as the staff panel's JdbcStore makes it. */
    public static final String WEB_CHAT_TABLE = "CREATE TABLE IF NOT EXISTS <prefix>web_chat (id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY, uid CHAR(36) NOT NULL,"
            + " at_ms BIGINT NOT NULL, server VARCHAR(64) NOT NULL, name VARCHAR(32) NOT NULL, text VARCHAR(512) NOT NULL, line TEXT NOT NULL,"
            + " UNIQUE KEY uid (uid), KEY at (at_ms), KEY name (name)) DEFAULT CHARSET=utf8mb4";

    @Override
    public void saveWebChat(List<WebChat> lines) throws SQLException {
        if (lines.isEmpty()) {
            return;
        }
        try (PreparedStatement ps = conn().prepareStatement("INSERT IGNORE INTO " + prefix + "web_chat (uid, at_ms, server, name, text, line) VALUES (?, ?, ?, ?, ?, ?)")) {
            for (WebChat l : lines) {
                ps.setString(1, l.uid());
                ps.setLong(2, l.atMs());
                ps.setString(3, l.server());
                ps.setString(4, l.name());
                ps.setString(5, l.text());
                ps.setString(6, l.line());
                ps.addBatch();
            }
            ps.executeBatch();
        }
    }

    @Override
    public List<WebServer> loadWebServers() throws SQLException {
        List<WebServer> out = new ArrayList<>();
        try (Statement st = conn().createStatement(); ResultSet rs = st.executeQuery("SELECT server, at_ms, snapshot FROM " + prefix + "web_servers")) {
            while (rs.next()) {
                out.add(new WebServer(rs.getString(1), rs.getLong(2), rs.getString(3)));
            }
        }
        return out;
    }

    @Override
    @Nullable
    public byte[] loadServerImage(String id) throws SQLException {
        try (PreparedStatement ps = conn().prepareStatement("SELECT png FROM " + prefix + "server_image_bytes WHERE id = ?")) {
            ps.setString(1, id);
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next() ? rs.getBytes(1) : null;
            }
        }
    }

    @Override
    @Nullable
    public com.mrgregles.bsp_server_utilities.players.PlayersSettings loadPlayersSettings() throws SQLException {
        try (Statement st = conn().createStatement(); ResultSet rs = st.executeQuery("SELECT settings FROM " + prefix + "players_settings WHERE id = 1")) {
            return rs.next() ? com.mrgregles.bsp_server_utilities.players.PlayersSettings.decode(rs.getString(1)) : null;
        }
    }

    @Override
    public void savePlayersSettings(com.mrgregles.bsp_server_utilities.players.PlayersSettings s) throws SQLException {
        try (PreparedStatement ps = conn().prepareStatement("INSERT INTO " + prefix + "players_settings (id, settings, revision) VALUES (1, ?, ?)"
                + " ON DUPLICATE KEY UPDATE settings = VALUES(settings), revision = VALUES(revision)")) {
            ps.setString(1, s.encode());
            ps.setLong(2, s.revision());
            ps.executeUpdate();
        }
    }

    @Override
    public List<StoredTutorial> loadTutorials() throws SQLException {
        List<StoredTutorial> out = new ArrayList<>();
        try (Statement st = conn().createStatement(); ResultSet rs = st.executeQuery("SELECT stage, body FROM " + prefix + "tutorials")) {
            while (rs.next()) {
                com.mrgregles.bsp_server_utilities.tutorial.Tutorial t = com.mrgregles.bsp_server_utilities.tutorial.Tutorial.decode(rs.getString(2));
                if (t != null) {
                    out.add(new StoredTutorial(rs.getString(1), t));
                }
            }
        }
        return out;
    }

    @Override
    @Nullable
    public com.mrgregles.bsp_server_utilities.tutorial.Tutorial loadTutorial(String stage, String id) throws SQLException {
        try (PreparedStatement ps = conn().prepareStatement("SELECT body FROM " + prefix + "tutorials WHERE id = ? AND stage = ?")) {
            ps.setString(1, id);
            ps.setString(2, stage);
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next() ? com.mrgregles.bsp_server_utilities.tutorial.Tutorial.decode(rs.getString(1)) : null;
            }
        }
    }

    @Override
    public void saveTutorial(String stage, com.mrgregles.bsp_server_utilities.tutorial.Tutorial t) throws SQLException {
        // each column changes only for a newer revision; the revision itself last, as MySQL assigns left to right
        try (PreparedStatement ps = conn().prepareStatement("INSERT INTO " + prefix + "tutorials (id, stage, name, revision, deleted, body) VALUES (?, ?, ?, ?, ?, ?)"
                + " ON DUPLICATE KEY UPDATE name = IF(VALUES(revision) > revision, VALUES(name), name), deleted = IF(VALUES(revision) > revision, VALUES(deleted), deleted),"
                + " body = IF(VALUES(revision) > revision, VALUES(body), body), revision = GREATEST(revision, VALUES(revision))")) {
            ps.setString(1, t.id());
            ps.setString(2, stage);
            ps.setString(3, t.name());
            ps.setLong(4, t.revision());
            ps.setBoolean(5, t.deleted());
            ps.setString(6, t.encode());
            ps.executeUpdate();
        }
    }

    private static final String PROGRESS_COLS = "uuid, tutorial, state, point, reached, history, at_ms";

    private static com.mrgregles.bsp_server_utilities.tutorial.TutorialProgress readProgress(ResultSet rs) throws SQLException {
        UUID id = uuidOrNull(rs.getString(1));
        if (id == null) {
            return null;
        }
        com.mrgregles.bsp_server_utilities.tutorial.TutorialProgress.State state;
        try {
            state = com.mrgregles.bsp_server_utilities.tutorial.TutorialProgress.State.valueOf(rs.getString(3));
        } catch (IllegalArgumentException e) {
            return null;
        }
        return new com.mrgregles.bsp_server_utilities.tutorial.TutorialProgress(id, rs.getString(2), state, rs.getInt(4), rs.getBoolean(5),
                com.mrgregles.bsp_server_utilities.tutorial.TutorialProgress.parseHistory(rs.getString(6)), rs.getLong(7));
    }

    @Override
    public List<com.mrgregles.bsp_server_utilities.tutorial.TutorialProgress> loadTutorialProgress(UUID player) throws SQLException {
        List<com.mrgregles.bsp_server_utilities.tutorial.TutorialProgress> out = new ArrayList<>();
        try (PreparedStatement ps = conn().prepareStatement("SELECT " + PROGRESS_COLS + " FROM " + prefix + "tutorial_progress WHERE uuid = ?")) {
            ps.setString(1, player.toString());
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    com.mrgregles.bsp_server_utilities.tutorial.TutorialProgress p = readProgress(rs);
                    if (p != null) {
                        out.add(p);
                    }
                }
            }
        }
        return out;
    }

    @Override
    public void saveTutorialProgress(com.mrgregles.bsp_server_utilities.tutorial.TutorialProgress p) throws SQLException {
        try (PreparedStatement ps = conn().prepareStatement("INSERT INTO " + prefix + "tutorial_progress (" + PROGRESS_COLS + ") VALUES (?, ?, ?, ?, ?, ?, ?)"
                + " ON DUPLICATE KEY UPDATE state = IF(VALUES(at_ms) >= at_ms, VALUES(state), state), point = IF(VALUES(at_ms) >= at_ms, VALUES(point), point),"
                + " reached = IF(VALUES(at_ms) >= at_ms, VALUES(reached), reached), history = IF(VALUES(at_ms) >= at_ms, VALUES(history), history), at_ms = GREATEST(at_ms, VALUES(at_ms))")) {
            ps.setString(1, p.player().toString());
            ps.setString(2, p.tutorial());
            ps.setString(3, p.state().name());
            ps.setInt(4, p.point());
            ps.setBoolean(5, p.reached());
            ps.setString(6, p.historyText());
            ps.setLong(7, p.atMs());
            ps.executeUpdate();
        }
    }

    @Override
    public List<com.mrgregles.bsp_server_utilities.tutorial.TutorialProgress> tutorialProgressOf(String tutorial) throws SQLException {
        List<com.mrgregles.bsp_server_utilities.tutorial.TutorialProgress> out = new ArrayList<>();
        try (PreparedStatement ps = conn().prepareStatement("SELECT " + PROGRESS_COLS + " FROM " + prefix + "tutorial_progress WHERE tutorial = ?")) {
            ps.setString(1, tutorial);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    com.mrgregles.bsp_server_utilities.tutorial.TutorialProgress p = readProgress(rs);
                    if (p != null) {
                        out.add(p);
                    }
                }
            }
        }
        return out;
    }

    @Override
    @Nullable
    public com.mrgregles.bsp_server_utilities.players.Joined playerById(UUID id) throws SQLException {
        try (PreparedStatement ps = conn().prepareStatement("SELECT uuid, name, first_at, first_server FROM " + prefix + "players WHERE uuid = ?")) {
            ps.setString(1, id.toString());
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next() ? new com.mrgregles.bsp_server_utilities.players.Joined(id, rs.getString(2), rs.getLong(3), rs.getString(4)) : null;
            }
        }
    }

    @Override
    @Nullable
    public com.mrgregles.bsp_server_utilities.support.SupportSettings loadSupportSettings() throws SQLException {
        try (Statement st = conn().createStatement(); ResultSet rs = st.executeQuery("SELECT settings FROM " + prefix + "support_settings WHERE id = 1")) {
            return rs.next() ? com.mrgregles.bsp_server_utilities.support.SupportSettings.decode(rs.getString(1)) : null;
        }
    }

    /** Written only when newer than the row there, so a late write never puts back an older change. */
    @Override
    public void saveSupportSettings(com.mrgregles.bsp_server_utilities.support.SupportSettings s) throws SQLException {
        try (PreparedStatement ps = conn().prepareStatement("INSERT INTO " + prefix + "support_settings (id, settings, revision) VALUES (1, ?, ?)"
                + " ON DUPLICATE KEY UPDATE settings = IF(VALUES(revision) > revision, VALUES(settings), settings), revision = GREATEST(revision, VALUES(revision))")) {
            ps.setString(1, s.encode());
            ps.setLong(2, s.revision());
            ps.executeUpdate();
        }
    }

    @Override
    @Nullable
    public com.mrgregles.bsp_server_utilities.check.CheckRules loadCheckRules() throws SQLException {
        try (Statement st = conn().createStatement(); ResultSet rs = st.executeQuery("SELECT rules FROM " + prefix + "check_rules WHERE id = 1")) {
            return rs.next() ? com.mrgregles.bsp_server_utilities.check.CheckRules.decode(rs.getString(1)) : null;
        }
    }

    @Override
    public void saveCheckRules(com.mrgregles.bsp_server_utilities.check.CheckRules r) throws SQLException {
        try (PreparedStatement ps = conn().prepareStatement("INSERT INTO " + prefix + "check_rules (id, rules, revision) VALUES (1, ?, ?)"
                + " ON DUPLICATE KEY UPDATE rules = VALUES(rules), revision = VALUES(revision)")) {
            ps.setString(1, r.encode());
            ps.setLong(2, r.revision());
            ps.executeUpdate();
        }
    }

    @Override
    @Nullable
    public com.mrgregles.bsp_server_utilities.check.TrustedSetup loadTrustedSetup() throws SQLException {
        try (Statement st = conn().createStatement(); ResultSet rs = st.executeQuery("SELECT setup FROM " + prefix + "check_setup WHERE id = 1")) {
            return rs.next() ? com.mrgregles.bsp_server_utilities.check.TrustedSetup.fromJson(rs.getString(1)) : null;
        }
    }

    @Override
    public void saveTrustedSetup(com.mrgregles.bsp_server_utilities.check.TrustedSetup t) throws SQLException {
        try (PreparedStatement ps = conn().prepareStatement("INSERT INTO " + prefix + "check_setup (id, setup, revision) VALUES (1, ?, ?)"
                + " ON DUPLICATE KEY UPDATE setup = VALUES(setup), revision = VALUES(revision)")) {
            ps.setString(1, t.toJson());
            ps.setLong(2, t.revision());
            ps.executeUpdate();
        }
    }

    @Override
    @Nullable
    public com.mrgregles.bsp_server_utilities.despawn.DespawnSettings loadDespawnSettings() throws SQLException {
        try (Statement st = conn().createStatement(); ResultSet rs = st.executeQuery("SELECT settings FROM " + prefix + "despawn_settings WHERE id = 1")) {
            return rs.next() ? com.mrgregles.bsp_server_utilities.despawn.DespawnSettings.decode(rs.getString(1)) : null;
        }
    }

    @Override
    public void saveDespawnSettings(com.mrgregles.bsp_server_utilities.despawn.DespawnSettings s) throws SQLException {
        try (PreparedStatement ps = conn().prepareStatement("INSERT INTO " + prefix + "despawn_settings (id, settings, revision) VALUES (1, ?, ?)"
                + " ON DUPLICATE KEY UPDATE settings = VALUES(settings), revision = VALUES(revision)")) {
            ps.setString(1, s.encode());
            ps.setLong(2, s.revision());
            ps.executeUpdate();
        }
    }

    @Override
    @Nullable
    public com.mrgregles.bsp_server_utilities.mobs.MobSettings loadMobSettings() throws SQLException {
        try (Statement st = conn().createStatement(); ResultSet rs = st.executeQuery("SELECT settings FROM " + prefix + "mob_settings WHERE id = 1")) {
            return rs.next() ? com.mrgregles.bsp_server_utilities.mobs.MobSettings.decode(rs.getString(1)) : null;
        }
    }

    @Override
    public void saveMobSettings(com.mrgregles.bsp_server_utilities.mobs.MobSettings s) throws SQLException {
        try (PreparedStatement ps = conn().prepareStatement("INSERT INTO " + prefix + "mob_settings (id, settings, revision) VALUES (1, ?, ?)"
                + " ON DUPLICATE KEY UPDATE settings = VALUES(settings), revision = VALUES(revision)")) {
            ps.setString(1, s.encode());
            ps.setLong(2, s.revision());
            ps.executeUpdate();
        }
    }

    @Override
    @Nullable
    public com.mrgregles.bsp_server_utilities.chunks.ChunkSettings loadChunkSettings() throws SQLException {
        try (Statement st = conn().createStatement(); ResultSet rs = st.executeQuery("SELECT settings FROM " + prefix + "chunk_settings WHERE id = 1")) {
            return rs.next() ? com.mrgregles.bsp_server_utilities.chunks.ChunkSettings.decode(rs.getString(1)) : null;
        }
    }

    @Override
    public void saveChunkSettings(com.mrgregles.bsp_server_utilities.chunks.ChunkSettings s) throws SQLException {
        try (PreparedStatement ps = conn().prepareStatement("INSERT INTO " + prefix + "chunk_settings (id, settings, revision) VALUES (1, ?, ?)"
                + " ON DUPLICATE KEY UPDATE settings = VALUES(settings), revision = VALUES(revision)")) {
            ps.setString(1, s.encode());
            ps.setLong(2, s.revision());
            ps.executeUpdate();
        }
    }

    @Override
    @Nullable
    public StaffGroups loadStaffGroups() throws SQLException {
        boolean operators;
        long revision;
        try (Statement st = conn().createStatement(); ResultSet rs = st.executeQuery("SELECT operators, revision FROM " + prefix + "staff_settings WHERE id = 1")) {
            if (!rs.next()) {
                return null;
            }
            operators = rs.getBoolean(1);
            revision = rs.getLong(2);
        }
        List<Staff.Role> roles = new ArrayList<>();
        try (Statement st = conn().createStatement(); ResultSet rs = st.executeQuery("SELECT grp, label, colour FROM " + prefix + "staff_groups ORDER BY pos")) {
            while (rs.next()) {
                roles.add(new Staff.Role(rs.getString(1), rs.getString(2), rs.getInt(3)));
            }
        }
        return new StaffGroups(roles, operators, revision).sanitised();
    }

    @Override
    public void saveStaffGroups(StaffGroups g) throws SQLException {
        Connection c = conn();
        boolean auto = c.getAutoCommit();
        c.setAutoCommit(false);
        try {
            try (PreparedStatement ps = c.prepareStatement("INSERT INTO " + prefix + "staff_settings (id, operators, revision) VALUES (1, ?, ?) ON DUPLICATE KEY UPDATE operators = VALUES(operators), revision = VALUES(revision)")) {
                ps.setBoolean(1, g.operators());
                ps.setLong(2, g.revision());
                ps.executeUpdate();
            }
            try (Statement st = c.createStatement()) {
                st.executeUpdate("DELETE FROM " + prefix + "staff_groups");
            }
            try (PreparedStatement ps = c.prepareStatement("INSERT INTO " + prefix + "staff_groups (pos, grp, label, colour) VALUES (?, ?, ?, ?)")) {
                for (int i = 0; i < g.roles().size(); i++) {
                    ps.setInt(1, i);
                    ps.setString(2, g.roles().get(i).group());
                    ps.setString(3, g.roles().get(i).label());
                    ps.setInt(4, g.roles().get(i).colour());
                    ps.addBatch();
                }
                ps.executeBatch();
            }
            c.commit();
        } catch (SQLException e) {
            c.rollback();
            throw e;
        } finally {
            c.setAutoCommit(auto);
        }
    }

    @Override
    public void saveSeen(UUID player, StaffData.Seen s) throws SQLException {
        try (PreparedStatement ps = conn().prepareStatement("INSERT INTO " + prefix + "staff_seen (uuid, name, seen_at, server) VALUES (?, ?, ?, ?) "
                + "ON DUPLICATE KEY UPDATE name = IF(VALUES(seen_at) >= seen_at, VALUES(name), name), server = IF(VALUES(seen_at) >= seen_at, VALUES(server), server), seen_at = GREATEST(seen_at, VALUES(seen_at))")) {
            ps.setString(1, player.toString());
            ps.setString(2, s.name());
            ps.setLong(3, s.atMs());
            ps.setString(4, s.server());
            ps.executeUpdate();
        }
    }

    @Override
    public Map<UUID, StaffData.Seen> loadSeen() throws SQLException {
        Map<UUID, StaffData.Seen> out = new HashMap<>();
        try (Statement st = conn().createStatement(); ResultSet rs = st.executeQuery("SELECT uuid, name, seen_at, server FROM " + prefix + "staff_seen")) {
            while (rs.next()) {
                try {
                    out.put(UUID.fromString(rs.getString(1)), new StaffData.Seen(rs.getString(2), rs.getLong(3), rs.getString(4)));
                } catch (IllegalArgumentException ignored) {
                    // not a player id
                }
            }
        }
        return out;
    }

    @Override
    public void insertLog(LogEntry e) throws SQLException {
        try (PreparedStatement ps = conn().prepareStatement("INSERT IGNORE INTO " + prefix + "log (uid, at_ms, server, actor_id, actor, role_group, role_label, colour, kind, text) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?)")) {
            ps.setString(1, e.uid());
            ps.setLong(2, e.atMs());
            ps.setString(3, e.server());
            ps.setString(4, e.actorId());
            ps.setString(5, e.actor());
            ps.setString(6, e.roleGroup());
            ps.setString(7, e.roleLabel());
            ps.setInt(8, e.colour());
            ps.setString(9, e.kind());
            ps.setString(10, e.text());
            ps.executeUpdate();
        }
    }

    @Override
    public List<LogEntry> loadLog(long sinceMs, int limit) throws SQLException {
        List<LogEntry> out = new ArrayList<>();
        try (PreparedStatement ps = conn().prepareStatement("SELECT id, uid, at_ms, server, actor_id, actor, role_group, role_label, colour, kind, text FROM " + prefix + "log WHERE at_ms >= ? ORDER BY at_ms DESC LIMIT ?")) {
            ps.setLong(1, sinceMs);
            ps.setInt(2, limit);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    out.add(new LogEntry(rs.getLong(1), rs.getString(2), rs.getLong(3), rs.getString(4), rs.getString(5), rs.getString(6), rs.getString(7), rs.getString(8), rs.getInt(9), rs.getString(10), rs.getString(11)));
                }
            }
        }
        return out;
    }

    @Override
    public int pruneLog(long beforeMs) throws SQLException {
        try (PreparedStatement ps = conn().prepareStatement("DELETE FROM " + prefix + "log WHERE at_ms < ?")) {
            ps.setLong(1, beforeMs);
            return ps.executeUpdate();
        }
    }

    @Override
    public void saveLogSwitch(String root, boolean on) throws SQLException {
        try (PreparedStatement ps = conn().prepareStatement("INSERT INTO " + prefix + "log_switches (cmd, enabled) VALUES (?, ?) ON DUPLICATE KEY UPDATE enabled = VALUES(enabled)")) {
            ps.setString(1, root);
            ps.setBoolean(2, on);
            ps.executeUpdate();
        }
    }

    @Override
    public Map<String, Boolean> loadLogSwitches() throws SQLException {
        Map<String, Boolean> out = new HashMap<>();
        try (Statement st = conn().createStatement(); ResultSet rs = st.executeQuery("SELECT cmd, enabled FROM " + prefix + "log_switches")) {
            while (rs.next()) {
                out.put(rs.getString(1), rs.getBoolean(2));
            }
        }
        return out;
    }

    // ------------------------------------------------------------------ Compact Machines rooms (SU-54)

    @Override
    public void saveRooms(String server, long atMs, List<com.mrgregles.bsp_server_utilities.rooms.RoomRow> rows) throws SQLException {
        Connection c = conn();
        boolean auto = c.getAutoCommit();
        c.setAutoCommit(false);
        try {
            try (PreparedStatement ps = c.prepareStatement("DELETE FROM " + prefix + "cm_rooms WHERE server = ?")) {
                ps.setString(1, server);
                ps.executeUpdate();
            }
            if (!rows.isEmpty()) {
                try (PreparedStatement ps = c.prepareStatement("INSERT INTO " + prefix + "cm_rooms (server, x, z, owner, size, name, machine, machines, state, grace_until, reason, told, owner_name)"
                        + " VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)")) {
                    for (com.mrgregles.bsp_server_utilities.rooms.RoomRow r : rows) {
                        ps.setString(1, r.server());
                        ps.setInt(2, r.x());
                        ps.setInt(3, r.z());
                        ps.setString(4, r.owner().toString());
                        ps.setInt(5, r.size());
                        ps.setString(6, r.name());
                        ps.setString(7, r.machine());
                        ps.setInt(8, r.machines());
                        ps.setString(9, r.state());
                        ps.setLong(10, r.graceUntil());
                        ps.setString(11, r.reason());
                        ps.setBoolean(12, r.told());
                        ps.setString(13, r.ownerName());
                        ps.addBatch();
                    }
                    ps.executeBatch();
                }
            }
            touchRooms(c, server, atMs);
            c.commit();
        } catch (SQLException | RuntimeException e) {
            c.rollback(); // any failure: the old rows stay, never a server with none
            throw e;
        } finally {
            c.setAutoCommit(auto);
        }
    }

    @Override
    public void touchRooms(String server, long atMs) throws SQLException {
        touchRooms(conn(), server, atMs);
    }

    private void touchRooms(Connection c, String server, long atMs) throws SQLException {
        try (PreparedStatement ps = c.prepareStatement("INSERT INTO " + prefix + "cm_servers (server, heard_at) VALUES (?, ?) ON DUPLICATE KEY UPDATE heard_at = VALUES(heard_at)")) {
            ps.setString(1, server);
            ps.setLong(2, atMs);
            ps.executeUpdate();
        }
    }

    @Override
    public int forgetRooms(String server) throws SQLException {
        Connection c = conn();
        boolean auto = c.getAutoCommit();
        c.setAutoCommit(false);
        try {
            int n;
            try (PreparedStatement ps = c.prepareStatement("DELETE FROM " + prefix + "cm_rooms WHERE server = ?")) {
                ps.setString(1, server);
                n = ps.executeUpdate();
            }
            try (PreparedStatement ps = c.prepareStatement("DELETE FROM " + prefix + "cm_servers WHERE server = ?")) {
                ps.setString(1, server);
                ps.executeUpdate();
            }
            c.commit();
            return n;
        } catch (SQLException | RuntimeException e) {
            c.rollback();
            throw e;
        } finally {
            c.setAutoCommit(auto);
        }
    }

    @Override
    public com.mrgregles.bsp_server_utilities.rooms.RoomTable loadRooms() throws SQLException {
        Map<String, Long> heard = new HashMap<>();
        List<com.mrgregles.bsp_server_utilities.rooms.RoomRow> rows = new ArrayList<>();
        try (Statement st = conn().createStatement()) {
            try (ResultSet rs = st.executeQuery("SELECT server, heard_at FROM " + prefix + "cm_servers")) {
                while (rs.next()) {
                    heard.put(rs.getString(1), rs.getLong(2));
                }
            }
            try (ResultSet rs = st.executeQuery("SELECT server, x, z, owner, size, name, machine, machines, state, grace_until, reason, told, owner_name FROM " + prefix + "cm_rooms")) {
                while (rs.next()) {
                    UUID owner;
                    try {
                        owner = UUID.fromString(rs.getString(4));
                    } catch (IllegalArgumentException e) {
                        continue; // not a row this mod wrote
                    }
                    rows.add(new com.mrgregles.bsp_server_utilities.rooms.RoomRow(rs.getString(1), rs.getInt(2), rs.getInt(3), owner, rs.getInt(5), rs.getString(6),
                            rs.getString(7), rs.getInt(8), rs.getString(9), rs.getLong(10), rs.getString(11), rs.getBoolean(12), rs.getString(13)));
                }
            }
        }
        return new com.mrgregles.bsp_server_utilities.rooms.RoomTable(heard, rows);
    }

    /** The steals table (SU-95): each game server writes the steals that ended there; the staff panel reads it (docs/API.md). */
    static final int PRUNE_BATCH = 5000;

    public static final String STEALS_TABLE = "CREATE TABLE IF NOT EXISTS <prefix>steals (id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY, uid CHAR(36) NOT NULL,"
            + " server VARCHAR(64) NOT NULL, dimension VARCHAR(160) NOT NULL, x INT NOT NULL, y INT NOT NULL, z INT NOT NULL,"
            + " thief CHAR(36) NOT NULL, thief_name VARCHAR(32) NOT NULL, owner CHAR(36) NOT NULL DEFAULT '', owner_name VARCHAR(32) NOT NULL DEFAULT '',"
            + " source VARCHAR(16) NOT NULL, tier INT NOT NULL, points INT NOT NULL, started_ms BIGINT NOT NULL, ended_ms BIGINT NOT NULL,"
            + " expected_s INT NOT NULL, success BOOLEAN NOT NULL, reason VARCHAR(128) NOT NULL DEFAULT '', ticks INT NOT NULL DEFAULT 0, line TEXT NULL,"
            + " UNIQUE KEY uid (uid), KEY ended (ended_ms), KEY thief (thief, ended_ms)) DEFAULT CHARSET=utf8mb4";

    @Override
    public void insertSteals(List<Steal> steals) throws SQLException {
        if (steals.isEmpty()) {
            return;
        }
        try (PreparedStatement ps = conn().prepareStatement("INSERT IGNORE INTO " + prefix + "steals (uid, server, dimension, x, y, z, thief, thief_name, owner, owner_name,"
                + " source, tier, points, started_ms, ended_ms, expected_s, success, reason, ticks, line) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)")) {
            for (Steal s : steals) {
                ps.setString(1, s.uid());
                ps.setString(2, s.server());
                ps.setString(3, s.dimension());
                ps.setInt(4, s.x());
                ps.setInt(5, s.y());
                ps.setInt(6, s.z());
                ps.setString(7, s.thief().toString());
                ps.setString(8, s.thiefName());
                ps.setString(9, s.owner() == null ? "" : s.owner().toString());
                ps.setString(10, s.ownerName());
                ps.setString(11, s.source());
                ps.setInt(12, s.tier());
                ps.setInt(13, s.points());
                ps.setLong(14, s.startedMs());
                ps.setLong(15, s.endedMs());
                ps.setInt(16, s.expectedSeconds());
                ps.setBoolean(17, s.success());
                ps.setString(18, s.reason());
                ps.setInt(19, s.ticks());
                ps.setString(20, s.line());
                ps.addBatch();
            }
            ps.executeBatch();
        }
    }

    @Override
    public List<Steal> loadSteals(long sinceMs, int limit) throws SQLException {
        List<Steal> out = new ArrayList<>();
        try (PreparedStatement ps = conn().prepareStatement("SELECT uid, server, dimension, x, y, z, thief, thief_name, owner, owner_name, source, tier, points,"
                + " started_ms, ended_ms, expected_s, success, reason, ticks, line FROM " + prefix + "steals WHERE ended_ms >= ? ORDER BY ended_ms DESC, id DESC LIMIT ?")) {
            ps.setLong(1, sinceMs);
            ps.setInt(2, limit);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    UUID thief;
                    try {
                        thief = UUID.fromString(rs.getString(7));
                    } catch (IllegalArgumentException e) {
                        continue; // not a row this mod wrote
                    }
                    out.add(new Steal(rs.getString(1), rs.getString(2), rs.getString(3), rs.getInt(4), rs.getInt(5), rs.getInt(6), thief, rs.getString(8),
                            uuidOrNull(rs.getString(9)), rs.getString(10), rs.getString(11), rs.getInt(12), rs.getInt(13), rs.getLong(14), rs.getLong(15),
                            rs.getInt(16), rs.getBoolean(17), rs.getString(18), rs.getInt(19), rs.getString(20) == null ? "" : rs.getString(20)));
                }
            }
        }
        return out;
    }

    // ------------------------------------------------------------------ where each player was last seen (SU-114)

    public static final String SEEN_TABLE = "CREATE TABLE IF NOT EXISTS <prefix>seen (uuid CHAR(36) NOT NULL PRIMARY KEY, name VARCHAR(32) NOT NULL,"
            + " at_ms BIGINT NOT NULL, server VARCHAR(64) NOT NULL, dimension VARCHAR(160) NOT NULL, x INT NOT NULL, y INT NOT NULL, z INT NOT NULL,"
            + " kind VARCHAR(8) NOT NULL, line TEXT NULL, KEY at (at_ms)) DEFAULT CHARSET=utf8mb4";

    @Override
    public void saveSeen(List<Seen> rows) throws SQLException {
        if (rows.isEmpty()) {
            return;
        }
        // an older row never replaces a newer one (a logout written late, two servers a second apart: D656); at_ms last, so the
        // comparisons above it still read the stored time
        String newer = "VALUES(at_ms) >= at_ms";
        try (PreparedStatement ps = conn().prepareStatement("INSERT INTO " + prefix + "seen (uuid, name, at_ms, server, dimension, x, y, z, kind, line)"
                + " VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?) ON DUPLICATE KEY UPDATE"
                + " name = IF(" + newer + ", VALUES(name), name), server = IF(" + newer + ", VALUES(server), server),"
                + " dimension = IF(" + newer + ", VALUES(dimension), dimension), x = IF(" + newer + ", VALUES(x), x), y = IF(" + newer + ", VALUES(y), y),"
                + " z = IF(" + newer + ", VALUES(z), z), kind = IF(" + newer + ", VALUES(kind), kind), line = IF(" + newer + ", VALUES(line), line),"
                + " at_ms = GREATEST(at_ms, VALUES(at_ms))")) {
            for (Seen r : rows) {
                ps.setString(1, r.player().toString());
                ps.setString(2, r.name());
                ps.setLong(3, r.atMs());
                ps.setString(4, r.server());
                ps.setString(5, r.dimension());
                ps.setInt(6, r.x());
                ps.setInt(7, r.y());
                ps.setInt(8, r.z());
                ps.setString(9, r.kind());
                ps.setString(10, r.line());
                ps.addBatch();
            }
            ps.executeBatch();
        }
    }

    /** At most this long for one player's last place (the staff window then says "offline"). */
    static final int SEEN_READ_TIMEOUT_S = 5;

    @Override
    @Nullable
    public Seen loadSeen(UUID player) throws SQLException {
        try (PreparedStatement ps = conn().prepareStatement("SELECT name, at_ms, server, dimension, x, y, z, kind, line FROM " + prefix + "seen WHERE uuid = ?")) {
            ps.setQueryTimeout(SEEN_READ_TIMEOUT_S); // a stalled read never holds up the staff window it is read for (audit of SU-121)
            ps.setString(1, player.toString());
            try (ResultSet rs = ps.executeQuery()) {
                if (!rs.next()) {
                    return null;
                }
                return new Seen(player, rs.getString(1), rs.getLong(2), rs.getString(3), rs.getString(4), rs.getInt(5), rs.getInt(6), rs.getInt(7),
                        rs.getString(8), rs.getString(9) == null ? "" : rs.getString(9));
            }
        }
    }

    @Override
    @Nullable
    public Seen loadSeenByName(String name) throws SQLException {
        try (PreparedStatement ps = conn().prepareStatement("SELECT uuid, name, at_ms, server, dimension, x, y, z, kind, line FROM " + prefix + "seen WHERE LOWER(name) = LOWER(?) ORDER BY at_ms DESC LIMIT 1")) {
            ps.setQueryTimeout(SEEN_READ_TIMEOUT_S);
            ps.setString(1, name);
            try (ResultSet rs = ps.executeQuery()) {
                if (!rs.next()) {
                    return null;
                }
                UUID id = uuidOrNull(rs.getString(1));
                return id == null ? null : new Seen(id, rs.getString(2), rs.getLong(3), rs.getString(4), rs.getString(5), rs.getInt(6), rs.getInt(7), rs.getInt(8),
                        rs.getString(9), rs.getString(10) == null ? "" : rs.getString(10));
            }
        }
    }

    @Nullable
    private static UUID uuidOrNull(@Nullable String s) {
        if (s == null || s.isEmpty()) {
            return null;
        }
        try {
            return UUID.fromString(s);
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    @Override
    public int pruneSteals(long beforeMs) throws SQLException {
        // in batches: one huge delete would hold the table's locks for long (audit of 0.16.0)
        int total = 0, n;
        try (PreparedStatement ps = conn().prepareStatement("DELETE FROM " + prefix + "steals WHERE ended_ms < ? LIMIT " + PRUNE_BATCH)) {
            do {
                ps.setLong(1, beforeMs);
                n = ps.executeUpdate();
                total += n;
            } while (n >= PRUNE_BATCH);
        }
        return total;
    }

    // ------------------------------------------------------------------ private staff messages (SU-105, D630 to D652)

    /**
     * One row per conversation; {@code is_open} is 1 while open and NULL once ended, so the unique key allows one open
     * conversation per player and any number of ended ones (MySQL lets NULLs repeat in a unique key).
     */
    public static final String TALKS_TABLE = "CREATE TABLE IF NOT EXISTS <prefix>talks (id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY, player CHAR(36) NOT NULL,"
            + " name VARCHAR(32) NOT NULL, opened_at BIGINT NOT NULL, opened_by VARCHAR(32) NOT NULL, ended_at BIGINT NOT NULL DEFAULT 0,"
            + " ended_by VARCHAR(32) NOT NULL DEFAULT '', last_staff_at BIGINT NOT NULL DEFAULT 0, last_player_at BIGINT NOT NULL DEFAULT 0,"
            + " told_at BIGINT NOT NULL DEFAULT 0, is_open TINYINT NULL DEFAULT 1, last_kind VARCHAR(8) NOT NULL DEFAULT '',"
            + " UNIQUE KEY one_open (player, is_open), KEY open_talks (is_open), KEY ended (ended_at)) DEFAULT CHARSET=utf8mb4";

    /** Every line of every conversation, with its signed copy (docs/API.md "Private staff messages"). */
    public static final String TALK_LINES_TABLE = "CREATE TABLE IF NOT EXISTS <prefix>talk_lines (id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY, uid CHAR(36) NOT NULL,"
            + " talk BIGINT NOT NULL, player CHAR(36) NOT NULL, at_ms BIGINT NOT NULL, kind VARCHAR(8) NOT NULL, staff VARCHAR(32) NOT NULL DEFAULT '',"
            + " text VARCHAR(512) NOT NULL DEFAULT '', server VARCHAR(64) NOT NULL, line TEXT NULL,"
            + " UNIQUE KEY uid (uid), KEY talk (talk, at_ms), KEY player (player, at_ms), KEY at (at_ms)) DEFAULT CHARSET=utf8mb4";

    private static final String TALK_COLUMNS = "id, player, name, opened_at, opened_by, ended_at, ended_by, last_staff_at, last_player_at, told_at, last_kind";

    private List<com.mrgregles.bsp_server_utilities.talk.TalkStore.Talk> talks(PreparedStatement ps) throws SQLException {
        List<com.mrgregles.bsp_server_utilities.talk.TalkStore.Talk> out = new ArrayList<>();
        try (ResultSet rs = ps.executeQuery()) {
            while (rs.next()) {
                UUID player = uuidOrNull(rs.getString(2));
                if (player == null) {
                    continue; // not a row this mod wrote
                }
                out.add(new com.mrgregles.bsp_server_utilities.talk.TalkStore.Talk(rs.getLong(1), player, rs.getString(3), rs.getLong(4), rs.getString(5),
                        rs.getLong(6), rs.getString(7), rs.getLong(8), rs.getLong(9), rs.getLong(10), rs.getString(11) == null ? "" : rs.getString(11)));
            }
        }
        return out;
    }

    @Override
    @Nullable
    public com.mrgregles.bsp_server_utilities.talk.TalkStore.Talk openTalk(UUID player) throws SQLException {
        try (PreparedStatement ps = conn().prepareStatement("SELECT " + TALK_COLUMNS + " FROM " + prefix + "talks WHERE player = ? AND is_open = 1")) {
            ps.setString(1, player.toString());
            List<com.mrgregles.bsp_server_utilities.talk.TalkStore.Talk> l = talks(ps);
            return l.isEmpty() ? null : l.get(0);
        }
    }

    @Override
    public com.mrgregles.bsp_server_utilities.talk.TalkStore.Talk openOrCreateTalk(UUID player, String name, long at, String by) throws SQLException {
        try (PreparedStatement ps = conn().prepareStatement("INSERT IGNORE INTO " + prefix + "talks (player, name, opened_at, opened_by, is_open) VALUES (?, ?, ?, ?, 1)")) {
            ps.setString(1, player.toString());
            ps.setString(2, clip(name, 32));
            ps.setLong(3, at);
            ps.setString(4, clip(by, 32));
            ps.executeUpdate(); // skipped when one is open already: the unique key keeps it to one
        }
        com.mrgregles.bsp_server_utilities.talk.TalkStore.Talk t = openTalk(player);
        if (t == null) {
            throw new SQLException("no open conversation after opening one for " + player);
        }
        return t;
    }

    @Override
    @Nullable
    public com.mrgregles.bsp_server_utilities.talk.TalkStore.Talk talk(long id) throws SQLException {
        try (PreparedStatement ps = conn().prepareStatement("SELECT " + TALK_COLUMNS + " FROM " + prefix + "talks WHERE id = ?")) {
            ps.setLong(1, id);
            List<com.mrgregles.bsp_server_utilities.talk.TalkStore.Talk> l = talks(ps);
            return l.isEmpty() ? null : l.get(0);
        }
    }

    @Override
    public List<com.mrgregles.bsp_server_utilities.talk.TalkStore.Talk> talksOf(UUID player) throws SQLException {
        try (PreparedStatement ps = conn().prepareStatement("SELECT " + TALK_COLUMNS + " FROM " + prefix + "talks WHERE player = ? ORDER BY opened_at DESC, id DESC")) {
            ps.setString(1, player.toString());
            return talks(ps);
        }
    }

    @Override
    public List<com.mrgregles.bsp_server_utilities.talk.TalkStore.Talk> openTalks() throws SQLException {
        try (PreparedStatement ps = conn().prepareStatement("SELECT " + TALK_COLUMNS + " FROM " + prefix + "talks WHERE is_open = 1")) {
            return talks(ps);
        }
    }

    @Override
    public boolean insertTalkLine(com.mrgregles.bsp_server_utilities.talk.TalkStore.Line l, boolean whileOpen) throws SQLException {
        if (whileOpen) {
            // one statement: the line goes in only while the conversation is open, so an end on another server a moment before keeps it out (audit)
            try (PreparedStatement ps = conn().prepareStatement("INSERT IGNORE INTO " + prefix + "talk_lines (uid, talk, player, at_ms, kind, staff, text, server, line)"
                    + " SELECT ?, ?, ?, ?, ?, ?, ?, ?, ? FROM " + prefix + "talks WHERE id = ? AND is_open = 1")) {
                ps.setString(1, l.uid());
                ps.setLong(2, l.talk());
                ps.setString(3, l.player().toString());
                ps.setLong(4, l.at());
                ps.setString(5, l.kind());
                ps.setString(6, clip(l.staff(), 32));
                ps.setString(7, clip(l.text(), 512));
                ps.setString(8, clip(l.server(), 64));
                ps.setString(9, l.line());
                ps.setLong(10, l.talk());
                if (ps.executeUpdate() == 1) {
                    return true;
                }
            }
            com.mrgregles.bsp_server_utilities.talk.TalkStore.Talk t = talk(l.talk());
            return t != null && t.open(); // open and nothing added: the same uid was there already
        }
        try (PreparedStatement ps = conn().prepareStatement("INSERT IGNORE INTO " + prefix + "talk_lines (uid, talk, player, at_ms, kind, staff, text, server, line)"
                + " VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)")) {
            ps.setString(1, l.uid());
            ps.setLong(2, l.talk());
            ps.setString(3, l.player().toString());
            ps.setLong(4, l.at());
            ps.setString(5, l.kind());
            ps.setString(6, clip(l.staff(), 32));
            ps.setString(7, clip(l.text(), 512));
            ps.setString(8, clip(l.server(), 64));
            ps.setString(9, l.line());
            ps.executeUpdate();
        }
        return true;
    }

    @Override
    public void touchTalk(long id, String kind, long at, String name) throws SQLException {
        String column = kind.equals(com.mrgregles.bsp_server_utilities.talk.TalkStore.KIND_PLAYER) ? "last_player_at" : "last_staff_at";
        try (PreparedStatement ps = conn().prepareStatement("UPDATE " + prefix + "talks SET " + column + " = GREATEST(" + column + ", ?), last_kind = ?"
                + (name.isEmpty() ? "" : ", name = ?") + " WHERE id = ?")) {
            ps.setLong(1, at);
            ps.setString(2, kind.equals(com.mrgregles.bsp_server_utilities.talk.TalkStore.KIND_PLAYER) ? "player" : "staff");
            int i = 3;
            if (!name.isEmpty()) {
                ps.setString(i++, clip(name, 32));
            }
            ps.setLong(i, id);
            ps.executeUpdate();
        }
    }

    @Override
    public boolean endTalk(long id, long at, String by) throws SQLException {
        try (PreparedStatement ps = conn().prepareStatement("UPDATE " + prefix + "talks SET ended_at = ?, ended_by = ?, is_open = NULL WHERE id = ? AND is_open = 1")) {
            ps.setLong(1, Math.max(1, at));
            ps.setString(2, clip(by, 32));
            ps.setLong(3, id);
            return ps.executeUpdate() == 1;
        }
    }

    @Override
    public void talkTold(long id, long at) throws SQLException {
        try (PreparedStatement ps = conn().prepareStatement("UPDATE " + prefix + "talks SET told_at = GREATEST(told_at, ?) WHERE id = ?")) {
            ps.setLong(1, at);
            ps.setLong(2, id);
            ps.executeUpdate();
        }
    }

    @Override
    public List<com.mrgregles.bsp_server_utilities.talk.TalkStore.Line> talkLines(List<Long> ids) throws SQLException {
        List<com.mrgregles.bsp_server_utilities.talk.TalkStore.Line> out = new ArrayList<>();
        if (ids.isEmpty()) {
            return out;
        }
        String marks = String.join(", ", java.util.Collections.nCopies(ids.size(), "?"));
        try (PreparedStatement ps = conn().prepareStatement("SELECT id, uid, talk, player, at_ms, kind, staff, text, server, line FROM " + prefix + "talk_lines"
                + " WHERE talk IN (" + marks + ") ORDER BY id")) { // the order the table took them, never two servers' clocks (audit)
            for (int i = 0; i < ids.size(); i++) {
                ps.setLong(i + 1, ids.get(i));
            }
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    UUID player = uuidOrNull(rs.getString(4));
                    if (player == null) {
                        continue;
                    }
                    out.add(new com.mrgregles.bsp_server_utilities.talk.TalkStore.Line(rs.getLong(1), rs.getString(2), rs.getLong(3), player, rs.getLong(5),
                            rs.getString(6), rs.getString(7), rs.getString(8), rs.getString(9), rs.getString(10) == null ? "" : rs.getString(10)));
                }
            }
        }
        return out;
    }

    @Override
    public int pruneTalkLines(long beforeMs) throws SQLException {
        int total = 0, n;
        try (PreparedStatement ps = conn().prepareStatement("DELETE FROM " + prefix + "talk_lines WHERE at_ms < ? LIMIT " + PRUNE_BATCH)) {
            do {
                ps.setLong(1, beforeMs);
                n = ps.executeUpdate();
                total += n;
            } while (n >= PRUNE_BATCH);
        }
        return total;
    }

    @Override
    public List<com.mrgregles.bsp_server_utilities.talk.TalkStore.Talk> talksWithoutLines(long openedBefore) throws SQLException {
        try (PreparedStatement ps = conn().prepareStatement("SELECT " + TALK_COLUMNS + " FROM " + prefix + "talks t WHERE opened_at < ?"
                + " AND NOT EXISTS (SELECT 1 FROM " + prefix + "talk_lines l WHERE l.talk = t.id) LIMIT " + PRUNE_BATCH)) {
            ps.setLong(1, openedBefore);
            return talks(ps);
        }
    }

    @Override
    public void deleteTalks(List<Long> ids) throws SQLException {
        if (ids.isEmpty()) {
            return;
        }
        try (PreparedStatement ps = conn().prepareStatement("DELETE FROM " + prefix + "talks WHERE id = ? AND is_open IS NULL")) {
            for (long id : ids) {
                ps.setLong(1, id);
                ps.addBatch();
            }
            ps.executeBatch();
        }
    }

    // ------------------------------------------------------------------ referrals (SU-236)

    @Override
    @Nullable
    public com.mrgregles.bsp_server_utilities.referral.ReferralSettings loadReferralSettings() throws SQLException {
        try (Statement st = conn().createStatement(); ResultSet rs = st.executeQuery("SELECT settings FROM " + prefix + "referral_settings WHERE id = 1")) {
            return rs.next() ? com.mrgregles.bsp_server_utilities.referral.ReferralSettings.decode(rs.getString(1)) : null;
        }
    }

    @Override
    public void saveReferralSettings(com.mrgregles.bsp_server_utilities.referral.ReferralSettings s) throws SQLException {
        try (PreparedStatement ps = conn().prepareStatement("INSERT INTO " + prefix + "referral_settings (id, settings, revision) VALUES (1, ?, ?)"
                + " ON DUPLICATE KEY UPDATE settings = IF(VALUES(revision) >= revision, VALUES(settings), settings), revision = GREATEST(revision, VALUES(revision))")) {
            ps.setString(1, s.encode());
            ps.setLong(2, s.revision());
            ps.executeUpdate();
        }
    }

    @Override
    public com.mrgregles.bsp_server_utilities.referral.ReferralSettings startReferralSettings(com.mrgregles.bsp_server_utilities.referral.ReferralSettings fresh) throws SQLException {
        try (PreparedStatement ps = conn().prepareStatement("INSERT IGNORE INTO " + prefix + "referral_settings (id, settings, revision) VALUES (1, ?, ?)")) {
            ps.setString(1, fresh.encode());
            ps.setLong(2, fresh.revision());
            ps.executeUpdate();
        }
        com.mrgregles.bsp_server_utilities.referral.ReferralSettings stored = loadReferralSettings();
        return stored != null ? stored : fresh;
    }

    private static final String CODE_COLS = "uuid, name, code, made_at";

    @Nullable
    private com.mrgregles.bsp_server_utilities.referral.ReferralStore.Code oneCode(String where, String value) throws SQLException {
        try (PreparedStatement ps = conn().prepareStatement("SELECT " + CODE_COLS + " FROM " + prefix + "referral_codes WHERE " + where + " = ?")) {
            ps.setString(1, value);
            try (ResultSet rs = ps.executeQuery()) {
                if (!rs.next()) {
                    return null;
                }
                try {
                    return new com.mrgregles.bsp_server_utilities.referral.ReferralStore.Code(UUID.fromString(rs.getString(1)), rs.getString(2), rs.getString(3), rs.getLong(4));
                } catch (IllegalArgumentException e) {
                    return null;
                }
            }
        }
    }

    @Override
    @Nullable
    public com.mrgregles.bsp_server_utilities.referral.ReferralStore.Code referralCode(UUID player) throws SQLException {
        return oneCode("uuid", player.toString());
    }

    @Override
    @Nullable
    public com.mrgregles.bsp_server_utilities.referral.ReferralStore.Code referralCodeByText(String code) throws SQLException {
        return oneCode("code", code);
    }

    @Override
    public boolean insertReferralCode(com.mrgregles.bsp_server_utilities.referral.ReferralStore.Code c) throws SQLException {
        try (PreparedStatement ps = conn().prepareStatement("INSERT IGNORE INTO " + prefix + "referral_codes (" + CODE_COLS + ") VALUES (?, ?, ?, ?)")) {
            ps.setString(1, c.player().toString());
            ps.setString(2, clip(c.name(), 32));
            ps.setString(3, c.code());
            ps.setLong(4, c.madeAt());
            return ps.executeUpdate() == 1;
        }
    }

    @Override
    public boolean changeReferralCode(UUID player, String code, long at) throws SQLException {
        try (PreparedStatement ps = conn().prepareStatement("UPDATE " + prefix + "referral_codes SET code = ?, made_at = ? WHERE uuid = ?")) {
            ps.setString(1, code);
            ps.setLong(2, at);
            ps.setString(3, player.toString());
            return ps.executeUpdate() == 1;
        } catch (SQLException e) {
            if (e.getSQLState() != null && e.getSQLState().startsWith("23")) {
                return false; // another player has that code (the unique key)
            }
            throw e;
        }
    }

    private static final String REFERRAL_COLS = "uuid, name, referrer, referrer_name, code, asked_at, used_at, minutes, state, tries, paid_at, cancelled_by, rewards";

    @Override
    @Nullable
    public com.mrgregles.bsp_server_utilities.referral.ReferralStore.Referral referral(UUID player) throws SQLException {
        try (PreparedStatement ps = conn().prepareStatement("SELECT " + REFERRAL_COLS + " FROM " + prefix + "referrals WHERE uuid = ?")) {
            ps.setString(1, player.toString());
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next() ? readReferral(rs) : null;
            }
        }
    }

    @Nullable
    private static com.mrgregles.bsp_server_utilities.referral.ReferralStore.Referral readReferral(ResultSet rs) throws SQLException {
        try {
            String referrer = rs.getString(3);
            return new com.mrgregles.bsp_server_utilities.referral.ReferralStore.Referral(UUID.fromString(rs.getString(1)), rs.getString(2), referrer == null || referrer.isEmpty() ? null : UUID.fromString(referrer),
                    rs.getString(4), rs.getString(5), rs.getLong(6), rs.getLong(7), rs.getInt(8), com.mrgregles.bsp_server_utilities.referral.ReferralStore.State.of(rs.getString(9)), rs.getInt(10),
                    rs.getLong(11), rs.getString(12), rs.getString(13) == null ? "" : rs.getString(13));
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    /** {@code uuid IN (?, ?, …)} for {@code n} players. */
    private static String inList(int n) {
        return "uuid IN (" + String.join(", ", java.util.Collections.nCopies(n, "?")) + ")";
    }

    @Override
    public List<UUID> addReferralMinute(java.util.Collection<UUID> players, int maxMinutes) throws SQLException {
        List<UUID> due = new ArrayList<>();
        if (players.isEmpty()) {
            return due;
        }
        List<UUID> ids = new ArrayList<>(players);
        try (PreparedStatement ps = conn().prepareStatement("UPDATE " + prefix + "referrals SET minutes = minutes + 1 WHERE " + inList(ids.size())
                + " AND state IN ('playing', 'none') AND minutes < ?")) {
            for (int i = 0; i < ids.size(); i++) {
                ps.setString(i + 1, ids.get(i).toString());
            }
            ps.setInt(ids.size() + 1, maxMinutes);
            ps.executeUpdate();
        }
        try (PreparedStatement ps = conn().prepareStatement("SELECT uuid FROM " + prefix + "referrals WHERE " + inList(ids.size()) + " AND state = 'playing' AND minutes >= ?")) {
            for (int i = 0; i < ids.size(); i++) {
                ps.setString(i + 1, ids.get(i).toString());
            }
            ps.setInt(ids.size() + 1, maxMinutes);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    try {
                        due.add(UUID.fromString(rs.getString(1)));
                    } catch (IllegalArgumentException ignored) {
                        // not a player id
                    }
                }
            }
        }
        return due;
    }

    @Override
    public boolean payReferral(UUID player, UUID referrer, int maxMinutes, long at, String rewards, int weekCap, long weekStart,
                               List<com.mrgregles.bsp_server_utilities.referral.ReferralStore.Claim> claims) throws SQLException {
        // one transaction: the payout and its stacks together or not at all. The referrer's code row is locked first, so two
        // servers paying one referrer's referrals take turns, and the cap is counted with a locking read (the newest rows).
        Connection c = conn();
        boolean auto = c.getAutoCommit();
        c.setAutoCommit(false);
        try {
            try (PreparedStatement ps = c.prepareStatement("SELECT uuid FROM " + prefix + "referral_codes WHERE uuid = ? FOR UPDATE")) {
                ps.setString(1, referrer.toString());
                ps.executeQuery().close();
            }
            if (weekCap > 0) {
                try (PreparedStatement ps = c.prepareStatement("SELECT COUNT(*) FROM " + prefix + "referrals WHERE referrer = ? AND state = 'paid' AND paid_at >= ? FOR UPDATE")) {
                    ps.setString(1, referrer.toString());
                    ps.setLong(2, weekStart);
                    try (ResultSet rs = ps.executeQuery()) {
                        if (rs.next() && rs.getInt(1) >= weekCap) {
                            c.rollback();
                            return false;
                        }
                    }
                }
            }
            int changed;
            try (PreparedStatement ps = c.prepareStatement("UPDATE " + prefix + "referrals SET state = 'paid', paid_at = ?, rewards = ?, handed = 0"
                    + " WHERE uuid = ? AND referrer = ? AND state = 'playing' AND minutes >= ?")) {
                ps.setLong(1, at);
                ps.setString(2, rewards);
                ps.setString(3, player.toString());
                ps.setString(4, referrer.toString());
                ps.setInt(5, maxMinutes);
                changed = ps.executeUpdate();
            }
            if (changed != 1) {
                c.rollback();
                return false;
            }
            insertReferralClaims(claims);
            c.commit();
            return true;
        } catch (SQLException e) {
            c.rollback();
            throw e;
        } finally {
            c.setAutoCommit(auto);
        }
    }

    @Override
    public boolean claimReferralHandover(UUID player) throws SQLException {
        try (PreparedStatement ps = conn().prepareStatement("UPDATE " + prefix + "referrals SET handed = " + com.mrgregles.bsp_server_utilities.referral.ReferralStore.HANDED_CLAIMED
                + " WHERE uuid = ? AND state = 'paid' AND handed = 0")) {
            ps.setString(1, player.toString());
            return ps.executeUpdate() == 1;
        }
    }

    @Override
    public void setReferralHanded(UUID player, int mask) throws SQLException {
        try (PreparedStatement ps = conn().prepareStatement("UPDATE " + prefix + "referrals SET handed = ? WHERE uuid = ?")) {
            ps.setInt(1, mask);
            ps.setString(2, player.toString());
            ps.executeUpdate();
        }
    }

    @Override
    public int referralHanded(UUID player) throws SQLException {
        try (PreparedStatement ps = conn().prepareStatement("SELECT handed FROM " + prefix + "referrals WHERE uuid = ? AND state = 'paid'")) {
            ps.setString(1, player.toString());
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next() ? rs.getInt(1) : -1;
            }
        }
    }

    @Override
    public List<com.mrgregles.bsp_server_utilities.referral.ReferralStore.Referral> unhandedReferrals(long paidBefore, int limit) throws SQLException {
        List<com.mrgregles.bsp_server_utilities.referral.ReferralStore.Referral> out = new ArrayList<>();
        try (PreparedStatement ps = conn().prepareStatement("SELECT " + REFERRAL_COLS + " FROM " + prefix + "referrals WHERE state = 'paid' AND handed = 0 AND paid_at <= ?"
                + " ORDER BY paid_at LIMIT ?")) {
            ps.setLong(1, paidBefore);
            ps.setInt(2, limit);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    com.mrgregles.bsp_server_utilities.referral.ReferralStore.Referral r = readReferral(rs);
                    if (r != null) {
                        out.add(r);
                    }
                }
            }
        }
        return out;
    }

    @Override
    public int paidReferralsSince(UUID referrer, long since) throws SQLException {
        try (PreparedStatement ps = conn().prepareStatement("SELECT COUNT(*) FROM " + prefix + "referrals WHERE referrer = ? AND state = 'paid' AND paid_at >= ?")) {
            ps.setString(1, referrer.toString());
            ps.setLong(2, since);
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next() ? rs.getInt(1) : 0;
            }
        }
    }

    @Override
    public boolean cancelReferral(UUID player, String by) throws SQLException {
        try (PreparedStatement ps = conn().prepareStatement("UPDATE " + prefix + "referrals SET state = 'cancelled', cancelled_by = ? WHERE uuid = ? AND state = 'playing'")) {
            ps.setString(1, clip(by, 32));
            ps.setString(2, player.toString());
            return ps.executeUpdate() == 1;
        }
    }

    @Override
    public void insertReferralClaims(List<com.mrgregles.bsp_server_utilities.referral.ReferralStore.Claim> claims) throws SQLException {
        if (claims.isEmpty()) {
            return;
        }
        try (PreparedStatement ps = conn().prepareStatement("INSERT INTO " + prefix + "referral_claims (owner, referral, side, item, made_at, expires_at) VALUES (?, ?, ?, ?, ?, ?)")) {
            for (com.mrgregles.bsp_server_utilities.referral.ReferralStore.Claim c : claims) {
                ps.setString(1, c.owner().toString());
                ps.setString(2, c.referral().toString());
                ps.setString(3, c.side());
                ps.setString(4, c.item());
                ps.setLong(5, c.madeAt());
                ps.setLong(6, c.expiresAt());
                ps.addBatch();
            }
            ps.executeBatch();
        }
    }

    @Override
    public List<com.mrgregles.bsp_server_utilities.referral.ReferralStore.Claim> referralClaimsOf(UUID owner, long now) throws SQLException {
        List<com.mrgregles.bsp_server_utilities.referral.ReferralStore.Claim> out = new ArrayList<>();
        try (PreparedStatement ps = conn().prepareStatement("SELECT id, owner, referral, side, item, made_at, expires_at FROM " + prefix
                + "referral_claims WHERE owner = ? AND expires_at > ? ORDER BY id")) {
            ps.setString(1, owner.toString());
            ps.setLong(2, now);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    try {
                        out.add(new com.mrgregles.bsp_server_utilities.referral.ReferralStore.Claim(rs.getLong(1), UUID.fromString(rs.getString(2)), UUID.fromString(rs.getString(3)), rs.getString(4),
                                rs.getString(5), rs.getLong(6), rs.getLong(7)));
                    } catch (IllegalArgumentException ignored) {
                        // not a player id
                    }
                }
            }
        }
        return out;
    }

    @Override
    public boolean takeReferralClaim(long id, UUID owner, long now) throws SQLException {
        try (PreparedStatement ps = conn().prepareStatement("DELETE FROM " + prefix + "referral_claims WHERE id = ? AND owner = ? AND expires_at > ?")) {
            ps.setLong(1, id);
            ps.setString(2, owner.toString());
            ps.setLong(3, now);
            return ps.executeUpdate() == 1;
        }
    }

    @Override
    public int pruneReferralClaims(long now) throws SQLException {
        try (PreparedStatement ps = conn().prepareStatement("DELETE FROM " + prefix + "referral_claims WHERE expires_at <= ?")) {
            ps.setLong(1, now);
            return ps.executeUpdate();
        }
    }

    @Override
    public List<com.mrgregles.bsp_server_utilities.referral.ReferralStore.Referral> untoldReferralPayouts(UUID player) throws SQLException {
        List<com.mrgregles.bsp_server_utilities.referral.ReferralStore.Referral> out = new ArrayList<>();
        try (PreparedStatement ps = conn().prepareStatement("SELECT " + REFERRAL_COLS + " FROM " + prefix + "referrals WHERE state = 'paid'"
                + " AND ((uuid = ? AND told_new = FALSE) OR (referrer = ? AND told_referrer = FALSE)) ORDER BY paid_at")) {
            ps.setString(1, player.toString());
            ps.setString(2, player.toString());
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    com.mrgregles.bsp_server_utilities.referral.ReferralStore.Referral r = readReferral(rs);
                    if (r != null) {
                        out.add(r);
                    }
                }
            }
        }
        return out;
    }

    @Override
    public boolean markReferralTold(UUID referral, String side) throws SQLException {
        String column = com.mrgregles.bsp_server_utilities.referral.ReferralStore.SIDE_REFERRER.equals(side) ? "told_referrer" : "told_new";
        try (PreparedStatement ps = conn().prepareStatement("UPDATE " + prefix + "referrals SET " + column + " = TRUE WHERE uuid = ? AND " + column + " = FALSE")) {
            ps.setString(1, referral.toString());
            return ps.executeUpdate() == 1;
        }
    }

    @Override
    public List<com.mrgregles.bsp_server_utilities.referral.ReferralStore.Referral> recentReferrals(int limit) throws SQLException {
        List<com.mrgregles.bsp_server_utilities.referral.ReferralStore.Referral> out = new ArrayList<>();
        try (PreparedStatement ps = conn().prepareStatement("SELECT " + REFERRAL_COLS + " FROM " + prefix + "referrals WHERE referrer IS NOT NULL ORDER BY used_at DESC LIMIT ?")) {
            ps.setInt(1, limit);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    com.mrgregles.bsp_server_utilities.referral.ReferralStore.Referral r = readReferral(rs);
                    if (r != null) {
                        out.add(r);
                    }
                }
            }
        }
        return out;
    }

    @Override
    public List<com.mrgregles.bsp_server_utilities.referral.ReferralStore.Claim> referralClaimsFor(java.util.Collection<UUID> refs, long now) throws SQLException {
        List<com.mrgregles.bsp_server_utilities.referral.ReferralStore.Claim> out = new ArrayList<>();
        if (refs.isEmpty()) {
            return out;
        }
        List<UUID> ids = new ArrayList<>(refs);
        try (PreparedStatement ps = conn().prepareStatement("SELECT id, owner, referral, side, item, made_at, expires_at FROM " + prefix + "referral_claims WHERE referral IN ("
                + String.join(", ", java.util.Collections.nCopies(ids.size(), "?")) + ") AND expires_at > ?")) {
            for (int i = 0; i < ids.size(); i++) {
                ps.setString(i + 1, ids.get(i).toString());
            }
            ps.setLong(ids.size() + 1, now);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    try {
                        out.add(new com.mrgregles.bsp_server_utilities.referral.ReferralStore.Claim(rs.getLong(1), UUID.fromString(rs.getString(2)), UUID.fromString(rs.getString(3)), rs.getString(4),
                                rs.getString(5), rs.getLong(6), rs.getLong(7)));
                    } catch (IllegalArgumentException ignored) {
                        // not a player id
                    }
                }
            }
        }
        return out;
    }

    @Override
    public List<com.mrgregles.bsp_server_utilities.referral.ReferralStore.Referral> referralsBy(UUID referrer) throws SQLException {
        List<com.mrgregles.bsp_server_utilities.referral.ReferralStore.Referral> out = new ArrayList<>();
        try (PreparedStatement ps = conn().prepareStatement("SELECT " + REFERRAL_COLS + " FROM " + prefix + "referrals WHERE referrer = ? ORDER BY used_at DESC")) {
            ps.setString(1, referrer.toString());
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    com.mrgregles.bsp_server_utilities.referral.ReferralStore.Referral r = readReferral(rs);
                    if (r != null) {
                        out.add(r);
                    }
                }
            }
        }
        return out;
    }

    @Override
    public boolean insertReferral(com.mrgregles.bsp_server_utilities.referral.ReferralStore.Referral r) throws SQLException {
        try (PreparedStatement ps = conn().prepareStatement("INSERT IGNORE INTO " + prefix + "referrals (" + REFERRAL_COLS + ") VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)")) {
            ps.setString(1, r.player().toString());
            ps.setString(2, clip(r.name(), 32));
            ps.setString(3, r.referrer() == null ? null : r.referrer().toString());
            ps.setString(4, clip(r.referrerName(), 32));
            ps.setString(5, r.code());
            ps.setLong(6, r.askedAt());
            ps.setLong(7, r.usedAt());
            ps.setInt(8, r.minutes());
            ps.setString(9, r.state().id());
            ps.setInt(10, r.tries());
            ps.setLong(11, r.paidAt());
            ps.setString(12, clip(r.cancelledBy(), 32));
            ps.setString(13, r.rewards().isEmpty() ? null : r.rewards());
            return ps.executeUpdate() == 1;
        }
    }

    @Override
    public boolean setReferralTries(UUID player, int tries) throws SQLException {
        try (PreparedStatement ps = conn().prepareStatement("UPDATE " + prefix + "referrals SET tries = ? WHERE uuid = ? AND state = 'asking'")) {
            ps.setInt(1, tries);
            ps.setString(2, player.toString());
            return ps.executeUpdate() == 1;
        }
    }

    @Override
    public boolean referralNoCode(UUID player) throws SQLException {
        try (PreparedStatement ps = conn().prepareStatement("UPDATE " + prefix + "referrals SET state = 'none' WHERE uuid = ? AND state = 'asking'")) {
            ps.setString(1, player.toString());
            return ps.executeUpdate() == 1;
        }
    }

    @Override
    public boolean useReferralCode(UUID player, UUID referrer, String referrerName, String code, long at, int maxMinutes) throws SQLException {
        try (PreparedStatement ps = conn().prepareStatement("UPDATE " + prefix + "referrals SET state = 'playing', referrer = ?, referrer_name = ?, code = ?, used_at = ?"
                + " WHERE uuid = ? AND state IN ('asking', 'none') AND minutes < ?")) {
            ps.setString(1, referrer.toString());
            ps.setString(2, clip(referrerName, 32));
            ps.setString(3, code);
            ps.setLong(4, at);
            ps.setString(5, player.toString());
            ps.setInt(6, maxMinutes);
            return ps.executeUpdate() == 1;
        }
    }

    private static String clip(@Nullable String s, int max) {
        return s == null ? "" : s.length() <= max ? s : s.substring(0, max);
    }

    @Override
    public String describe() {
        return settings.describe();
    }

    @Override
    public void close() throws SQLException {
        if (connection != null) {
            connection.close();
            connection = null;
        }
    }
}
