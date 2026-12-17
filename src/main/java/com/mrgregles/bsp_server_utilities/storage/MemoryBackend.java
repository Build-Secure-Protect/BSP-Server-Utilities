package com.mrgregles.bsp_server_utilities.storage;

import com.mrgregles.bsp_server_utilities.access.StaffData;
import com.mrgregles.bsp_server_utilities.access.StaffGroups;
import com.mrgregles.bsp_server_utilities.log.LogEntry;
import com.mrgregles.bsp_server_utilities.rules.Agreement;
import com.mrgregles.bsp_server_utilities.rules.RuleSet;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** The backend in memory, for tests: one instance shared by two storages plays one database shared by two servers. */
public final class MemoryBackend implements StorageBackend {
    private final List<Notice> notices = new ArrayList<>();
    private long nextId = 1;
    private boolean failing;
    @Nullable
    private RuleSet rules;
    private final Map<UUID, Agreement> agreements = new HashMap<>();
    @Nullable
    private StaffGroups staffGroups;
    private com.mrgregles.bsp_server_utilities.afk.AfkSettings afkSettings;
    private com.mrgregles.bsp_server_utilities.chunks.ChunkSettings chunkSettings;
    private com.mrgregles.bsp_server_utilities.despawn.DespawnSettings despawnSettings;
    private com.mrgregles.bsp_server_utilities.mobs.MobSettings mobSettings;
    private com.mrgregles.bsp_server_utilities.check.CheckRules checkRules;
    private com.mrgregles.bsp_server_utilities.check.TrustedSetup trustedSetup;
    private com.mrgregles.bsp_server_utilities.setup.SetupState setupState;
    private com.mrgregles.bsp_server_utilities.players.PlayersSettings playersSettings;
    private com.mrgregles.bsp_server_utilities.support.SupportSettings supportSettings;
    private final Map<String, WebServer> webServers = new HashMap<>();
    private com.mrgregles.bsp_server_utilities.serverimages.ServerImageSet serverImages;
    private final Map<String, byte[]> serverImageBytes = new java.util.HashMap<>();
    private final Map<UUID, com.mrgregles.bsp_server_utilities.players.Joined> players = new java.util.LinkedHashMap<>();
    private final Map<UUID, StaffData.Seen> seen = new HashMap<>();
    private final List<LogEntry> log = new ArrayList<>();
    private final Map<String, Boolean> switches = new HashMap<>();
    private final Map<String, com.mrgregles.bsp_server_utilities.tutorial.Tutorial> tutorials = new java.util.LinkedHashMap<>();
    private final Map<UUID, Map<String, com.mrgregles.bsp_server_utilities.tutorial.TutorialProgress>> progress = new HashMap<>();

    /** When true every call throws, playing a database outage. */
    public synchronized void setFailing(boolean failing) {
        this.failing = failing;
    }

    private void check() throws Exception {
        if (failing) {
            throw new Exception("database down (test)");
        }
    }

    @Override
    public synchronized void init() throws Exception {
        check();
    }

    @Override
    public synchronized long publish(Notice n) throws Exception {
        check();
        long id = nextId++;
        notices.add(new Notice(id, n.uid(), n.createdAt(), n.source(), n.kind(), n.payload()));
        return id;
    }

    @Override
    public synchronized List<Notice> fetchNoticesAfter(long id, int limit) throws Exception {
        check();
        List<Notice> out = new ArrayList<>();
        for (Notice n : notices) {
            if (n.id() > id && out.size() < limit) {
                out.add(n);
            }
        }
        return out;
    }

    @Override
    public synchronized long latestNoticeId() throws Exception {
        check();
        return nextId - 1;
    }

    @Override
    public synchronized int pruneNotices(long beforeMs) throws Exception {
        check();
        int before = notices.size();
        notices.removeIf(n -> n.createdAt() < beforeMs);
        return before - notices.size();
    }

    /** How many notices the table holds (tests). */
    public synchronized int noticeCount() {
        return notices.size();
    }

    @Override
    @Nullable
    public synchronized RuleSet loadRules() throws Exception {
        check();
        return rules;
    }

    @Override
    public synchronized void saveRules(RuleSet r) throws Exception {
        check();
        rules = r;
    }

    @Override
    @Nullable
    public synchronized Agreement loadAgreement(UUID player) throws Exception {
        check();
        return agreements.get(player);
    }

    @Override
    public synchronized void saveAgreement(UUID player, @Nullable Agreement a) throws Exception {
        check();
        if (a == null) {
            agreements.remove(player);
        } else {
            agreements.put(player, a);
        }
    }

    @Override
    public synchronized int countAgreed(int version) throws Exception {
        check();
        return (int) agreements.values().stream().filter(a -> a.version() >= version).count();
    }

    @Override
    @Nullable
    public synchronized StaffGroups loadStaffGroups() throws Exception {
        check();
        return staffGroups;
    }

    @Override
    public synchronized void saveStaffGroups(StaffGroups groups) throws Exception {
        check();
        staffGroups = groups;
    }

    @Override
    public synchronized com.mrgregles.bsp_server_utilities.setup.SetupState loadSetupState() throws Exception {
        check();
        return setupState;
    }

    @Override
    public synchronized void saveSetupState(com.mrgregles.bsp_server_utilities.setup.SetupState state) throws Exception {
        check();
        setupState = state;
    }

    @Override
    public synchronized boolean insertPlayer(com.mrgregles.bsp_server_utilities.players.Joined j) throws Exception {
        check();
        com.mrgregles.bsp_server_utilities.players.Joined old = players.putIfAbsent(j.id(), j);
        if (old != null && !old.name().equals(j.name())) {
            players.put(j.id(), new com.mrgregles.bsp_server_utilities.players.Joined(old.id(), j.name(), old.atMs(), old.server()));
        }
        return old == null;
    }

    @Override
    @Nullable
    public synchronized com.mrgregles.bsp_server_utilities.players.Joined playerByName(String name) throws Exception {
        check();
        return players.values().stream().filter(j -> j.name().equalsIgnoreCase(name)).findFirst().orElse(null);
    }

    @Override
    public synchronized com.mrgregles.bsp_server_utilities.players.PlayerCounts playerCounts(long sinceMs, int limit) throws Exception {
        check();
        List<com.mrgregles.bsp_server_utilities.players.Joined> all = new ArrayList<>(players.values());
        all.sort((a, b) -> Long.compare(b.atMs(), a.atMs()));
        return new com.mrgregles.bsp_server_utilities.players.PlayerCounts(all.size(), all.stream().filter(j -> j.atMs() >= sinceMs).limit(limit).toList(), all.isEmpty() ? null : all.get(0));
    }

    @Override
    public synchronized com.mrgregles.bsp_server_utilities.serverimages.ServerImageSet loadServerImages() throws Exception {
        check();
        return serverImages;
    }

    @Override
    public synchronized void saveServerImages(com.mrgregles.bsp_server_utilities.serverimages.ServerImageSet set, Map<String, byte[]> bytes) throws Exception {
        check();
        bytes.forEach((id, png) -> serverImageBytes.putIfAbsent(id, png.clone()));
        serverImageBytes.keySet().retainAll(set.ids());
        serverImages = set;
    }

    @Override
    public synchronized void saveWebServer(String server, long atMs, String snapshot) throws Exception {
        check();
        webServers.put(server, new WebServer(server, atMs, snapshot));
    }

    private final java.util.LinkedHashMap<String, WebChat> webChat = new java.util.LinkedHashMap<>();

    public final List<Ban> bans = new ArrayList<>();

    @Override
    public synchronized List<Ban> loadActiveBans(long now) throws Exception {
        check();
        return bans.stream().filter(b -> b.activeAt(now)).toList();
    }

    @Override
    public synchronized long insertBan(Ban b) throws Exception {
        check();
        long id = bans.size() + 1L;
        bans.add(new Ban(id, b.player(), b.name(), b.reason(), b.note(), b.by(), b.atMs(), b.untilMs(), 0, "", 0));
        return id;
    }

    @Override
    public synchronized boolean liftBan(long id, String by, long at) throws Exception {
        check();
        for (int i = 0; i < bans.size(); i++) {
            Ban b = bans.get(i);
            if (b.id() == id && b.liftedAt() == 0) {
                bans.set(i, new Ban(b.id(), b.player(), b.name(), b.reason(), b.note(), b.by(), b.atMs(), b.untilMs(), at, by, b.editedAt()));
                return true;
            }
        }
        return false;
    }

    @Override
    public synchronized boolean editBan(long id, long untilMs, String reason, String note, long at) throws Exception {
        check();
        for (int i = 0; i < bans.size(); i++) {
            Ban b = bans.get(i);
            if (b.id() == id && b.liftedAt() == 0) {
                bans.set(i, new Ban(b.id(), b.player(), b.name(), reason, note, b.by(), b.atMs(), untilMs, 0, "", at));
                return true;
            }
        }
        return false;
    }

    @Override
    public synchronized Ban ban(long id) {
        return bans.stream().filter(b -> b.id() == id).findFirst().orElse(null);
    }

    /** The item picture exports and the newest one's parts (tests read them). */
    public final List<WebItemsExport> webItems = new ArrayList<>();
    public final List<byte[]> webItemParts = new ArrayList<>();

    @Override
    public synchronized void saveWebItems(WebItemsExport export, List<byte[]> parts) throws Exception {
        check();
        webItems.add(export);
        webItemParts.clear();
        webItemParts.addAll(parts);
    }

    @Override
    public synchronized void saveWebChat(List<WebChat> lines) throws Exception {
        check();
        lines.forEach(l -> webChat.putIfAbsent(l.uid(), l));
    }

    /** Every chat line kept, oldest first (tests). */
    public synchronized List<WebChat> webChat() {
        return new ArrayList<>(webChat.values());
    }

    @Override
    public synchronized List<WebServer> loadWebServers() throws Exception {
        check();
        return new ArrayList<>(webServers.values());
    }

    private final Map<String, WebMods> webMods = new HashMap<>();

    /** Tests: how many mod lists were written. */
    public int webModsWrites;

    @Override
    public synchronized void saveWebMods(WebMods row) throws Exception {
        check();
        webModsWrites++;
        webMods.put(row.server(), row);
        if (!row.ptero().isEmpty()) {
            webMods.values().removeIf(r -> r.ptero().equals(row.ptero()) && !r.server().equals(row.server()));
        }
    }

    @Override
    public synchronized List<WebMods> loadWebMods() throws Exception {
        check();
        return new ArrayList<>(webMods.values());
    }

    @Override
    public synchronized byte[] loadServerImage(String id) throws Exception {
        check();
        byte[] png = serverImageBytes.get(id);
        return png == null ? null : png.clone();
    }

    @Override
    public synchronized com.mrgregles.bsp_server_utilities.players.PlayersSettings loadPlayersSettings() throws Exception {
        check();
        return playersSettings;
    }

    @Override
    public synchronized void savePlayersSettings(com.mrgregles.bsp_server_utilities.players.PlayersSettings settings) throws Exception {
        check();
        playersSettings = settings;
    }

    @Override
    public synchronized com.mrgregles.bsp_server_utilities.support.SupportSettings loadSupportSettings() throws Exception {
        check();
        return supportSettings;
    }

    @Override
    public synchronized void saveSupportSettings(com.mrgregles.bsp_server_utilities.support.SupportSettings settings) throws Exception {
        check();
        if (supportSettings == null || settings.revision() > supportSettings.revision()) {
            supportSettings = settings; // newer only, as the table keeps it
        }
    }

    @Override
    public synchronized List<StoredTutorial> loadTutorials() throws Exception {
        check();
        List<StoredTutorial> out = new ArrayList<>();
        tutorials.forEach((key, t) -> out.add(new StoredTutorial(key.substring(0, key.indexOf('|')), t)));
        return out;
    }

    @Override
    @Nullable
    public synchronized com.mrgregles.bsp_server_utilities.tutorial.Tutorial loadTutorial(String stage, String id) throws Exception {
        check();
        return tutorials.get(stage + "|" + id);
    }

    @Override
    public synchronized void saveTutorial(String stage, com.mrgregles.bsp_server_utilities.tutorial.Tutorial t) throws Exception {
        check();
        com.mrgregles.bsp_server_utilities.tutorial.Tutorial row = tutorials.get(stage + "|" + t.id());
        if (row == null || t.revision() > row.revision()) {
            tutorials.put(stage + "|" + t.id(), com.mrgregles.bsp_server_utilities.tutorial.Tutorial.decode(t.encode())); // newer only, and through the text, as the table keeps it
        }
    }

    @Override
    public synchronized List<com.mrgregles.bsp_server_utilities.tutorial.TutorialProgress> loadTutorialProgress(UUID player) throws Exception {
        check();
        return new ArrayList<>(progress.getOrDefault(player, Map.of()).values());
    }

    @Override
    public synchronized void saveTutorialProgress(com.mrgregles.bsp_server_utilities.tutorial.TutorialProgress p) throws Exception {
        check();
        Map<String, com.mrgregles.bsp_server_utilities.tutorial.TutorialProgress> m = progress.computeIfAbsent(p.player(), k -> new java.util.LinkedHashMap<>());
        com.mrgregles.bsp_server_utilities.tutorial.TutorialProgress row = m.get(p.tutorial());
        if (row == null || p.atMs() >= row.atMs()) {
            m.put(p.tutorial(), p);
        }
    }

    @Override
    public synchronized List<com.mrgregles.bsp_server_utilities.tutorial.TutorialProgress> tutorialProgressOf(String tutorial) throws Exception {
        check();
        List<com.mrgregles.bsp_server_utilities.tutorial.TutorialProgress> out = new ArrayList<>();
        progress.values().forEach(m -> {
            if (m.containsKey(tutorial)) {
                out.add(m.get(tutorial));
            }
        });
        return out;
    }

    @Override
    @Nullable
    public synchronized com.mrgregles.bsp_server_utilities.players.Joined playerById(UUID id) throws Exception {
        check();
        return players.get(id);
    }

    @Override
    public synchronized com.mrgregles.bsp_server_utilities.check.CheckRules loadCheckRules() throws Exception {
        check();
        return checkRules;
    }

    @Override
    public synchronized void saveCheckRules(com.mrgregles.bsp_server_utilities.check.CheckRules rules) throws Exception {
        check();
        checkRules = rules;
    }

    @Override
    public synchronized com.mrgregles.bsp_server_utilities.check.TrustedSetup loadTrustedSetup() throws Exception {
        check();
        return trustedSetup;
    }

    @Override
    public synchronized void saveTrustedSetup(com.mrgregles.bsp_server_utilities.check.TrustedSetup setup) throws Exception {
        check();
        trustedSetup = setup;
    }

    @Override
    public synchronized com.mrgregles.bsp_server_utilities.despawn.DespawnSettings loadDespawnSettings() throws Exception {
        check();
        return despawnSettings;
    }

    @Override
    public synchronized void saveDespawnSettings(com.mrgregles.bsp_server_utilities.despawn.DespawnSettings settings) throws Exception {
        check();
        despawnSettings = settings;
    }

    @Override
    public synchronized com.mrgregles.bsp_server_utilities.mobs.MobSettings loadMobSettings() throws Exception {
        check();
        return mobSettings;
    }

    @Override
    public synchronized void saveMobSettings(com.mrgregles.bsp_server_utilities.mobs.MobSettings settings) throws Exception {
        check();
        mobSettings = settings;
    }

    @Override
    public synchronized com.mrgregles.bsp_server_utilities.chunks.ChunkSettings loadChunkSettings() throws Exception {
        check();
        return chunkSettings;
    }

    @Override
    public synchronized void saveChunkSettings(com.mrgregles.bsp_server_utilities.chunks.ChunkSettings settings) throws Exception {
        check();
        chunkSettings = settings;
    }

    @Override
    public synchronized com.mrgregles.bsp_server_utilities.afk.AfkSettings loadAfkSettings() throws Exception {
        check();
        return afkSettings;
    }

    @Override
    public synchronized void saveAfkSettings(com.mrgregles.bsp_server_utilities.afk.AfkSettings settings) throws Exception {
        check();
        afkSettings = settings;
    }

    @Override
    public synchronized void saveSeen(UUID player, StaffData.Seen s) throws Exception {
        check();
        StaffData.Seen old = seen.get(player);
        if (old == null || s.atMs() >= old.atMs()) {
            seen.put(player, s);
        }
    }

    @Override
    public synchronized Map<UUID, StaffData.Seen> loadSeen() throws Exception {
        check();
        return Map.copyOf(seen);
    }

    @Override
    public synchronized void insertLog(LogEntry e) throws Exception {
        check();
        log.add(e);
    }

    @Override
    public synchronized List<LogEntry> loadLog(long sinceMs, int limit) throws Exception {
        check();
        return log.stream().filter(e -> e.atMs() >= sinceMs).sorted((a, b) -> Long.compare(b.atMs(), a.atMs())).limit(limit).toList();
    }

    @Override
    public synchronized int pruneLog(long beforeMs) throws Exception {
        check();
        int n = log.size();
        log.removeIf(e -> e.atMs() < beforeMs);
        return n - log.size();
    }

    @Override
    public synchronized void saveLogSwitch(String root, boolean on) throws Exception {
        check();
        switches.put(root, on);
    }

    @Override
    public synchronized Map<String, Boolean> loadLogSwitches() throws Exception {
        check();
        return Map.copyOf(switches);
    }

    /** How many entries the table holds (tests). */
    public synchronized int logCount() {
        return log.size();
    }

    private final Map<String, List<com.mrgregles.bsp_server_utilities.rooms.RoomRow>> rooms = new java.util.LinkedHashMap<>();
    private final Map<String, Long> roomsHeard = new java.util.LinkedHashMap<>();

    @Override
    public synchronized void saveRooms(String server, long atMs, List<com.mrgregles.bsp_server_utilities.rooms.RoomRow> rows) throws Exception {
        check();
        rooms.put(server, List.copyOf(rows));
        roomsHeard.put(server, atMs);
    }

    @Override
    public synchronized void touchRooms(String server, long atMs) throws Exception {
        check();
        roomsHeard.put(server, atMs);
    }

    @Override
    public synchronized int forgetRooms(String server) throws Exception {
        check();
        int n = 0;
        for (java.util.Iterator<Map.Entry<String, List<com.mrgregles.bsp_server_utilities.rooms.RoomRow>>> it = rooms.entrySet().iterator(); it.hasNext(); ) {
            Map.Entry<String, List<com.mrgregles.bsp_server_utilities.rooms.RoomRow>> e = it.next();
            if (e.getKey().equalsIgnoreCase(server)) { // as MySQL compares the key
                n += e.getValue().size();
                it.remove();
            }
        }
        roomsHeard.keySet().removeIf(k -> k.equalsIgnoreCase(server));
        return n;
    }

    @Override
    public synchronized com.mrgregles.bsp_server_utilities.rooms.RoomTable loadRooms() throws Exception {
        check();
        List<com.mrgregles.bsp_server_utilities.rooms.RoomRow> all = new ArrayList<>();
        rooms.values().forEach(all::addAll);
        return new com.mrgregles.bsp_server_utilities.rooms.RoomTable(Map.copyOf(roomsHeard), List.copyOf(all));
    }

    private final Map<String, Steal> steals = new java.util.LinkedHashMap<>();

    @Override
    public synchronized void insertSteals(List<Steal> rows) throws Exception {
        check();
        for (Steal s : rows) {
            steals.putIfAbsent(s.uid(), s);
        }
    }

    @Override
    public synchronized List<Steal> loadSteals(long sinceMs, int limit) throws Exception {
        check();
        List<Steal> all = new ArrayList<>(steals.values());
        java.util.Collections.reverse(all); // newest written first among equal end times, as the table's id DESC
        return all.stream().filter(s -> s.endedMs() >= sinceMs).sorted((a, b) -> Long.compare(b.endedMs(), a.endedMs())).limit(limit).toList();
    }

    @Override
    public synchronized int pruneSteals(long beforeMs) throws Exception {
        check();
        int n = steals.size();
        steals.values().removeIf(s -> s.endedMs() < beforeMs);
        return n - steals.size();
    }

    private final Map<UUID, Seen> seenRows = new HashMap<>();
    /** Tests: reads of one player's row, and whether they fail while everything else works. */
    public final java.util.concurrent.atomic.AtomicInteger seenReads = new java.util.concurrent.atomic.AtomicInteger();
    public volatile boolean failSeenReads;
    /** Tests: players whose row the table refuses (one bad row among good ones); a batch holding one is refused whole, as a database's is. */
    public final java.util.Set<UUID> refuseSeen = java.util.concurrent.ConcurrentHashMap.newKeySet();

    @Override
    public synchronized void saveSeen(List<Seen> rows) throws Exception {
        check();
        for (Seen r : rows) {
            if (refuseSeen.contains(r.player())) {
                throw new java.sql.SQLException("Incorrect string value for column 'name' (test)");
            }
        }
        for (Seen r : rows) {
            Seen old = seenRows.get(r.player());
            if (old == null || r.atMs() >= old.atMs()) {
                seenRows.put(r.player(), r);
            }
        }
    }

    @Override
    @Nullable
    public synchronized Seen loadSeen(UUID player) throws Exception {
        check();
        seenReads.incrementAndGet();
        if (failSeenReads) {
            throw new java.sql.SQLException("seen table not readable (test)");
        }
        return seenRows.get(player);
    }

    @Override
    @Nullable
    public synchronized Seen loadSeenByName(String name) throws Exception {
        check();
        Seen best = null;
        for (Seen r : seenRows.values()) {
            if (r.name().equalsIgnoreCase(name) && (best == null || r.atMs() > best.atMs())) {
                best = r;
            }
        }
        return best;
    }

    /** How many steals the table holds (tests). */
    public synchronized int stealCount() {
        return steals.size();
    }

    // ------------------------------------------------------------------ private staff messages (SU-105)

    private final com.mrgregles.bsp_server_utilities.talk.TalkTable talks = new com.mrgregles.bsp_server_utilities.talk.TalkTable();

    /** The conversations as a table (tests read and change it directly). */
    public com.mrgregles.bsp_server_utilities.talk.TalkTable talkTable() {
        return talks;
    }

    @Override
    @Nullable
    public com.mrgregles.bsp_server_utilities.talk.TalkStore.Talk openTalk(UUID player) throws Exception {
        check();
        return talks.openTalk(player);
    }

    @Override
    public com.mrgregles.bsp_server_utilities.talk.TalkStore.Talk openOrCreateTalk(UUID player, String name, long at, String by) throws Exception {
        check();
        return talks.openOrCreateTalk(player, name, at, by);
    }

    @Override
    @Nullable
    public com.mrgregles.bsp_server_utilities.talk.TalkStore.Talk talk(long id) throws Exception {
        check();
        return talks.talk(id);
    }

    @Override
    public List<com.mrgregles.bsp_server_utilities.talk.TalkStore.Talk> talksOf(UUID player) throws Exception {
        check();
        return talks.talksOf(player);
    }

    @Override
    public List<com.mrgregles.bsp_server_utilities.talk.TalkStore.Talk> openTalks() throws Exception {
        check();
        return talks.openTalks();
    }

    @Override
    public boolean insertTalkLine(com.mrgregles.bsp_server_utilities.talk.TalkStore.Line line, boolean whileOpen) throws Exception {
        check();
        return talks.insertTalkLine(line, whileOpen);
    }

    @Override
    public void touchTalk(long id, String kind, long at, String name) throws Exception {
        check();
        talks.touchTalk(id, kind, at, name);
    }

    @Override
    public boolean endTalk(long id, long at, String by) throws Exception {
        check();
        return talks.endTalk(id, at, by);
    }

    @Override
    public void talkTold(long id, long at) throws Exception {
        check();
        talks.talkTold(id, at);
    }

    @Override
    public List<com.mrgregles.bsp_server_utilities.talk.TalkStore.Line> talkLines(List<Long> ids) throws Exception {
        check();
        return talks.talkLines(ids);
    }

    @Override
    public int pruneTalkLines(long beforeMs) throws Exception {
        check();
        return talks.pruneTalkLines(beforeMs);
    }

    @Override
    public List<com.mrgregles.bsp_server_utilities.talk.TalkStore.Talk> talksWithoutLines(long openedBefore) throws Exception {
        check();
        return talks.talksWithoutLines(openedBefore);
    }

    @Override
    public void deleteTalks(List<Long> ids) throws Exception {
        check();
        talks.deleteTalks(ids);
    }

    // ------------------------------------------------------------------ referrals (SU-236)

    private final com.mrgregles.bsp_server_utilities.referral.ReferralTable referrals = new com.mrgregles.bsp_server_utilities.referral.ReferralTable();

    /** The referrals as a table (tests read and change it directly). */
    public com.mrgregles.bsp_server_utilities.referral.ReferralTable referralTable() {
        return referrals;
    }

    @Override
    @Nullable
    public com.mrgregles.bsp_server_utilities.referral.ReferralSettings loadReferralSettings() throws Exception {
        check();
        return referrals.loadReferralSettings();
    }

    @Override
    public void saveReferralSettings(com.mrgregles.bsp_server_utilities.referral.ReferralSettings settings) throws Exception {
        check();
        referrals.saveReferralSettings(settings);
    }

    @Override
    public com.mrgregles.bsp_server_utilities.referral.ReferralSettings startReferralSettings(com.mrgregles.bsp_server_utilities.referral.ReferralSettings fresh) throws Exception {
        check();
        return referrals.startReferralSettings(fresh);
    }

    @Override
    @Nullable
    public com.mrgregles.bsp_server_utilities.referral.ReferralStore.Code referralCode(UUID player) throws Exception {
        check();
        return referrals.referralCode(player);
    }

    @Override
    @Nullable
    public com.mrgregles.bsp_server_utilities.referral.ReferralStore.Code referralCodeByText(String code) throws Exception {
        check();
        return referrals.referralCodeByText(code);
    }

    @Override
    public boolean insertReferralCode(com.mrgregles.bsp_server_utilities.referral.ReferralStore.Code code) throws Exception {
        check();
        return referrals.insertReferralCode(code);
    }

    @Override
    public boolean changeReferralCode(UUID player, String code, long at) throws Exception {
        check();
        return referrals.changeReferralCode(player, code, at);
    }

    @Override
    @Nullable
    public com.mrgregles.bsp_server_utilities.referral.ReferralStore.Referral referral(UUID player) throws Exception {
        check();
        return referrals.referral(player);
    }

    @Override
    public List<UUID> addReferralMinute(java.util.Collection<UUID> players, int maxMinutes) throws Exception {
        check();
        return referrals.addReferralMinute(players, maxMinutes);
    }

    @Override
    public boolean payReferral(UUID player, UUID referrer, int maxMinutes, long at, String rewards, int weekCap, long weekStart,
                               List<com.mrgregles.bsp_server_utilities.referral.ReferralStore.Claim> claims) throws Exception {
        check();
        return referrals.payReferral(player, referrer, maxMinutes, at, rewards, weekCap, weekStart, claims);
    }

    @Override
    public boolean claimReferralHandover(UUID player) throws Exception {
        check();
        return referrals.claimReferralHandover(player);
    }

    @Override
    public void setReferralHanded(UUID player, int mask) throws Exception {
        check();
        referrals.setReferralHanded(player, mask);
    }

    @Override
    public int referralHanded(UUID player) throws Exception {
        check();
        return referrals.referralHanded(player);
    }

    @Override
    public List<com.mrgregles.bsp_server_utilities.referral.ReferralStore.Referral> unhandedReferrals(long paidBefore, int limit) throws Exception {
        check();
        return referrals.unhandedReferrals(paidBefore, limit);
    }

    @Override
    public int paidReferralsSince(UUID referrer, long since) throws Exception {
        check();
        return referrals.paidReferralsSince(referrer, since);
    }

    @Override
    public boolean cancelReferral(UUID player, String by) throws Exception {
        check();
        return referrals.cancelReferral(player, by);
    }

    @Override
    public void insertReferralClaims(List<com.mrgregles.bsp_server_utilities.referral.ReferralStore.Claim> claims) throws Exception {
        check();
        referrals.insertReferralClaims(claims);
    }

    @Override
    public List<com.mrgregles.bsp_server_utilities.referral.ReferralStore.Claim> referralClaimsOf(UUID owner, long now) throws Exception {
        check();
        return referrals.referralClaimsOf(owner, now);
    }

    @Override
    public boolean takeReferralClaim(long id, UUID owner, long now) throws Exception {
        check();
        return referrals.takeReferralClaim(id, owner, now);
    }

    @Override
    public int pruneReferralClaims(long now) throws Exception {
        check();
        return referrals.pruneReferralClaims(now);
    }

    @Override
    public List<com.mrgregles.bsp_server_utilities.referral.ReferralStore.Referral> untoldReferralPayouts(UUID player) throws Exception {
        check();
        return referrals.untoldReferralPayouts(player);
    }

    @Override
    public boolean markReferralTold(UUID referral, String side) throws Exception {
        check();
        return referrals.markReferralTold(referral, side);
    }

    @Override
    public List<com.mrgregles.bsp_server_utilities.referral.ReferralStore.Referral> recentReferrals(int limit) throws Exception {
        check();
        return referrals.recentReferrals(limit);
    }

    @Override
    public List<com.mrgregles.bsp_server_utilities.referral.ReferralStore.Claim> referralClaimsFor(java.util.Collection<UUID> refs, long now) throws Exception {
        check();
        return referrals.referralClaimsFor(refs, now);
    }

    @Override
    public List<com.mrgregles.bsp_server_utilities.referral.ReferralStore.Referral> referralsBy(UUID referrer) throws Exception {
        check();
        return referrals.referralsBy(referrer);
    }

    @Override
    public boolean insertReferral(com.mrgregles.bsp_server_utilities.referral.ReferralStore.Referral referral) throws Exception {
        check();
        return referrals.insertReferral(referral);
    }

    @Override
    public boolean setReferralTries(UUID player, int tries) throws Exception {
        check();
        return referrals.setReferralTries(player, tries);
    }

    @Override
    public boolean referralNoCode(UUID player) throws Exception {
        check();
        return referrals.referralNoCode(player);
    }

    @Override
    public boolean useReferralCode(UUID player, UUID referrer, String referrerName, String code, long at, int maxMinutes) throws Exception {
        check();
        return referrals.useReferralCode(player, referrer, referrerName, code, at, maxMinutes);
    }

    @Override
    public String describe() {
        return "memory";
    }

    @Override
    public void close() {
    }
}
