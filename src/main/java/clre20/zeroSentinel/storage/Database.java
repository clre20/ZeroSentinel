package clre20.zeroSentinel.storage;

import clre20.zeroSentinel.event.CodeRecord;
import clre20.zeroSentinel.event.EventRecord;
import clre20.zeroSentinel.event.MessageType;
import clre20.zeroSentinel.event.Verdict;
import clre20.zeroSentinel.trust.TrustLogEntry;
import clre20.zeroSentinel.trust.TrustRecord;

import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.sql.Types;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * 資料庫（事件、錯誤碼、信用點數）：SQLite（預設）或 MySQL / MariaDB。
 * <ul>
 *     <li>寫入：只有一條寫入執行緒。資料先放進記憶體佇列，每 flush-seconds 秒或累積 batch-size 筆，
 *     用一個交易＋預先編譯的批次語句一次寫完；同一事件在同一批中多次更新只寫最後一次。</li>
 *     <li>讀取：一條專用讀取執行緒，使用自己的連線（WAL 模式下讀寫互不阻擋）。</li>
 *     <li>清理：分批刪除過期資料，每批 1000 筆，避免長時間鎖住資料庫。</li>
 * </ul>
 * 不依賴 Bukkit，回呼一律在資料庫執行緒完成，呼叫端自行切回主執行緒。
 */
public final class Database {

    private static final int SCHEMA_VERSION = 3;
    private static final int CLEANUP_BATCH = 1000;


    private final StorageConfig cfg;
    private final boolean mysql;
    private final String tEvents;
    private final String tCodes;
    private final String tTrust;
    private final String tTrustLog;
    private final Logger logger;
    private final int batchSize;
    private final int flushSeconds;

    /**
     * 待寫入的事件（髒資料）：同一事件不論更新幾次只保留最新一份，記憶體用量只跟「不同事件數」有關，
     * 不會因為同一事件的大量違規而增加。
     */
    private final ConcurrentHashMap<Long, EventRecord> dirtyEvents = new ConcurrentHashMap<>();
    /** 待寫入的錯誤碼（每組都不同，只能逐筆寫） */
    private final ConcurrentLinkedQueue<CodeRecord> pendingCodes = new ConcurrentLinkedQueue<>();
    /** 待寫入的信用點數（髒資料：同一玩家只保留最新一份） */
    private final ConcurrentHashMap<UUID, TrustRecord> dirtyTrust = new ConcurrentHashMap<>();
    /** 待寫入的管理員修改紀錄 */
    private final ConcurrentLinkedQueue<TrustLogEntry> pendingTrustLogs = new ConcurrentLinkedQueue<>();
    private final AtomicInteger queued = new AtomicInteger();
    private final AtomicBoolean flushScheduled = new AtomicBoolean();
    private final ScheduledExecutorService writer;
    private final ExecutorService reader;

    /** 只在寫入執行緒使用 */
    private Connection writeConn;
    /** 只在讀取執行緒使用 */
    private Connection readConn;
    private volatile boolean closed;

    public Database(Path file, Logger logger, int flushSeconds, int batchSize) {
        this(StorageConfig.sqlite(file), logger, flushSeconds, batchSize);
    }

    public Database(StorageConfig cfg, Logger logger, int flushSeconds, int batchSize) {
        this.cfg = cfg.validate();
        this.mysql = cfg.type() == StorageConfig.Type.MYSQL;
        this.tEvents = cfg.table("events");
        this.tCodes = cfg.table("codes");
        this.tTrust = cfg.table("trust");
        this.tTrustLog = cfg.table("trust_log");
        this.logger = logger;
        this.flushSeconds = flushSeconds;
        this.batchSize = batchSize;
        this.writer = Executors.newSingleThreadScheduledExecutor(named("ZeroSentinel-DB-Writer"));
        this.reader = Executors.newSingleThreadExecutor(named("ZeroSentinel-DB-Reader"));
    }

    private static ThreadFactory named(String name) {
        return r -> {
            Thread t = new Thread(r, name);
            t.setDaemon(true);
            return t;
        };
    }

    /**
     * 建立連線與資料表（同步等待完成，只在啟動時呼叫一次）。
     */
    public void start() throws Exception {
        if (mysql) {
            Class.forName("com.mysql.cj.jdbc.Driver");
        } else {
            Files.createDirectories(cfg.sqliteFile().toAbsolutePath().getParent());
            Class.forName("org.sqlite.JDBC");
        }
        writer.submit(() -> {
            writeConn = connect(true);
            createSchema(writeConn);
            return null;
        }).get(30, TimeUnit.SECONDS);
        reader.submit(() -> {
            readConn = connect(false);
            return null;
        }).get(30, TimeUnit.SECONDS);
        writer.scheduleWithFixedDelay(this::flushSafe, flushSeconds, flushSeconds, TimeUnit.SECONDS);
    }

    public boolean isMysql() {
        return mysql;
    }

    private Connection connect(boolean write) throws SQLException {
        if (mysql) {
            Connection c = DriverManager.getConnection(cfg.jdbcUrl(), cfg.username(), cfg.password());
            try (Statement st = c.createStatement()) {
                st.execute("SET NAMES utf8mb4");
            }
            return c;
        }
        Connection c = DriverManager.getConnection(cfg.jdbcUrl());
        applyPragmas(c, write);
        return c;
    }

    /** MySQL 連線可能因 wait_timeout 被伺服器關閉：使用前檢查，失效就重新連線（只在寫入執行緒呼叫） */
    private Connection writeConnection() throws SQLException {
        if (mysql && (writeConn == null || !writeConn.isValid(2))) {
            closeQuietly(writeConn);
            writeConn = connect(true);
        }
        return writeConn;
    }

    /** 同上（只在讀取執行緒呼叫） */
    private Connection readConnection() throws SQLException {
        if (mysql && (readConn == null || !readConn.isValid(2))) {
            closeQuietly(readConn);
            readConn = connect(false);
        }
        return readConn;
    }

    private static void applyPragmas(Connection c, boolean write) throws SQLException {
        try (Statement st = c.createStatement()) {
            if (write) {
                st.execute("PRAGMA journal_mode=WAL");
            }
            st.execute("PRAGMA synchronous=NORMAL");
            st.execute("PRAGMA temp_store=MEMORY");
            st.execute("PRAGMA busy_timeout=5000");
            st.execute("PRAGMA cache_size=-4000");
        }
    }

    private void createSchema(Connection c) throws SQLException {
        if (mysql) {
            createMysqlSchema(c);
        } else {
            createSqliteSchema(c);
        }
    }

    private void createMysqlSchema(Connection c) throws SQLException {
        String opts = " ENGINE=InnoDB DEFAULT CHARSET=utf8mb4";
        try (Statement st = c.createStatement()) {
            st.execute("CREATE TABLE IF NOT EXISTS " + tEvents + " ("
                    + "event_id BIGINT NOT NULL PRIMARY KEY,"
                    + "uuid CHAR(36) NOT NULL,"
                    + "name VARCHAR(64),"
                    + "category VARCHAR(64) NOT NULL,"
                    + "created BIGINT NOT NULL,"
                    + "last_seen BIGINT NOT NULL,"
                    + "violations INT NOT NULL,"
                    + "verdict VARCHAR(16),"
                    + "verdict_by VARCHAR(64),"
                    + "verdict_note VARCHAR(255),"
                    + "verdict_at BIGINT,"
                    + "recording VARCHAR(255),"
                    + "trust_deducted INT NOT NULL DEFAULT 0,"
                    + "INDEX idx_events_uuid (uuid, created),"
                    + "INDEX idx_events_created (created))" + opts);
            st.execute("CREATE TABLE IF NOT EXISTS " + tCodes + " ("
                    + "code VARCHAR(16) NOT NULL PRIMARY KEY,"
                    + "event_id BIGINT NOT NULL,"
                    + "uuid CHAR(36) NOT NULL,"
                    + "created BIGINT NOT NULL,"
                    + "type VARCHAR(16) NOT NULL,"
                    + "INDEX idx_codes_event (event_id),"
                    + "INDEX idx_codes_created (created))" + opts);
            st.execute("CREATE TABLE IF NOT EXISTS " + tTrust + " ("
                    + "uuid CHAR(36) NOT NULL PRIMARY KEY,"
                    + "name VARCHAR(64),"
                    + "score INT NOT NULL,"
                    + "daily_gain INT NOT NULL,"
                    + "gain_day BIGINT NOT NULL,"
                    + "updated BIGINT NOT NULL,"
                    + "INDEX idx_trust_name (name))" + opts);
            st.execute("CREATE TABLE IF NOT EXISTS " + tTrustLog + " ("
                    + "id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,"
                    + "uuid CHAR(36) NOT NULL,"
                    + "actor VARCHAR(64) NOT NULL,"
                    + "delta INT NOT NULL,"
                    + "score INT NOT NULL,"
                    + "reason VARCHAR(255),"
                    + "time BIGINT NOT NULL,"
                    + "INDEX idx_trust_log_uuid (uuid, time),"
                    + "INDEX idx_trust_log_time (time))" + opts);
        }
    }

    private static void createSqliteSchema(Connection c) throws SQLException {
        try (Statement st = c.createStatement()) {
            st.execute("CREATE TABLE IF NOT EXISTS events ("
                    + "event_id INTEGER PRIMARY KEY,"
                    + "uuid TEXT NOT NULL,"
                    + "name TEXT,"
                    + "category TEXT NOT NULL,"
                    + "created INTEGER NOT NULL,"
                    + "last_seen INTEGER NOT NULL,"
                    + "violations INTEGER NOT NULL,"
                    + "verdict TEXT,"
                    + "verdict_by TEXT,"
                    + "verdict_note TEXT,"
                    + "verdict_at INTEGER,"
                    + "recording TEXT)");
            st.execute("CREATE INDEX IF NOT EXISTS idx_events_uuid ON events(uuid, created DESC)");
            // v3：事件扣掉的信用點數（舊資料庫自動加欄位）
            boolean hasDeducted = false;
            try (ResultSet rs = st.executeQuery("PRAGMA table_info(events)")) {
                while (rs.next()) {
                    if ("trust_deducted".equalsIgnoreCase(rs.getString("name"))) {
                        hasDeducted = true;
                    }
                }
            }
            if (!hasDeducted) {
                st.execute("ALTER TABLE events ADD COLUMN trust_deducted INTEGER NOT NULL DEFAULT 0");
            }
            st.execute("CREATE INDEX IF NOT EXISTS idx_events_created ON events(created)");
            st.execute("CREATE TABLE IF NOT EXISTS codes ("
                    + "code TEXT PRIMARY KEY,"
                    + "event_id INTEGER NOT NULL,"
                    + "uuid TEXT NOT NULL,"
                    + "created INTEGER NOT NULL,"
                    + "type TEXT NOT NULL) WITHOUT ROWID");
            st.execute("CREATE INDEX IF NOT EXISTS idx_codes_event ON codes(event_id)");
            st.execute("CREATE INDEX IF NOT EXISTS idx_codes_created ON codes(created)");
            st.execute("CREATE TABLE IF NOT EXISTS trust ("
                    + "uuid TEXT PRIMARY KEY,"
                    + "name TEXT,"
                    + "score INTEGER NOT NULL,"
                    + "daily_gain INTEGER NOT NULL,"
                    + "gain_day INTEGER NOT NULL,"
                    + "updated INTEGER NOT NULL) WITHOUT ROWID");
            st.execute("CREATE INDEX IF NOT EXISTS idx_trust_name ON trust(name COLLATE NOCASE)");
            st.execute("CREATE TABLE IF NOT EXISTS trust_log ("
                    + "id INTEGER PRIMARY KEY AUTOINCREMENT,"
                    + "uuid TEXT NOT NULL,"
                    + "actor TEXT NOT NULL,"
                    + "delta INTEGER NOT NULL,"
                    + "score INTEGER NOT NULL,"
                    + "reason TEXT,"
                    + "time INTEGER NOT NULL)");
            st.execute("CREATE INDEX IF NOT EXISTS idx_trust_log_uuid ON trust_log(uuid, time DESC)");
            st.execute("CREATE INDEX IF NOT EXISTS idx_trust_log_time ON trust_log(time)");
            st.execute("PRAGMA user_version=" + SCHEMA_VERSION);
        }
    }

    // ---------------- 寫入 ----------------

    public void upsertEvent(EventRecord event) {
        if (closed) {
            return;
        }
        if (dirtyEvents.put(event.id(), event) == null) {
            queued.incrementAndGet();
        }
        maybeFlush();
    }

    public void insertCode(CodeRecord code) {
        if (closed) {
            return;
        }
        pendingCodes.add(code);
        queued.incrementAndGet();
        maybeFlush();
    }

    public void upsertTrust(TrustRecord record) {
        if (closed) {
            return;
        }
        if (dirtyTrust.put(record.uuid(), record) == null) {
            queued.incrementAndGet();
        }
        maybeFlush();
    }

    public void insertTrustLog(TrustLogEntry entry) {
        if (closed) {
            return;
        }
        pendingTrustLogs.add(entry);
        queued.incrementAndGet();
        maybeFlush();
    }

    private void maybeFlush() {
        if (queued.get() >= batchSize && flushScheduled.compareAndSet(false, true)) {
            try {
                writer.execute(() -> {
                    flushScheduled.set(false);
                    flushSafe();
                });
            } catch (java.util.concurrent.RejectedExecutionException e) {
                flushScheduled.set(false);
            }
        }
    }

    private void flushSafe() {
        try {
            flush();
        } catch (RuntimeException e) {
            logger.log(Level.WARNING, "寫入資料庫時發生錯誤", e);
        }
    }

    /** 只在寫入執行緒執行 */
    private void flush() {
        if (writeConn == null && !mysql || (dirtyEvents.isEmpty() && pendingCodes.isEmpty()
                && dirtyTrust.isEmpty() && pendingTrustLogs.isEmpty())) {
            return;
        }
        Map<Long, EventRecord> events = new LinkedHashMap<>();
        for (Long id : dirtyEvents.keySet()) {
            EventRecord e = dirtyEvents.remove(id);
            if (e != null) {
                events.put(id, e);
            }
        }
        List<CodeRecord> codes = new ArrayList<>();
        CodeRecord c0;
        while ((c0 = pendingCodes.poll()) != null) {
            codes.add(c0);
        }
        List<TrustRecord> trusts = new ArrayList<>();
        for (UUID id : dirtyTrust.keySet()) {
            TrustRecord t = dirtyTrust.remove(id);
            if (t != null) {
                trusts.add(t);
            }
        }
        List<TrustLogEntry> logs = new ArrayList<>();
        TrustLogEntry l0;
        while ((l0 = pendingTrustLogs.poll()) != null) {
            logs.add(l0);
        }
        int drained = events.size() + codes.size() + trusts.size() + logs.size();
        queued.addAndGet(-drained);
        Connection writeConn;
        try {
            writeConn = writeConnection();
        } catch (SQLException e) {
            // 連不上：放回佇列，下次再寫
            logger.log(Level.WARNING, "無法連線到資料庫，" + drained + " 筆資料稍後重試：" + e.getMessage());
            requeue(events, codes, trusts, logs);
            return;
        }
        try {
            writeConn.setAutoCommit(false);
            if (!events.isEmpty()) {
                try (PreparedStatement ps = writeConn.prepareStatement(
                        "INSERT INTO " + tEvents + "(event_id, uuid, name, category, created, last_seen, violations, "
                                + "verdict, verdict_by, verdict_note, verdict_at, recording, trust_deducted) "
                                + "VALUES(?,?,?,?,?,?,?,?,?,?,?,?,?) "
                                + upsert("event_id", "last_seen", "violations", "verdict", "verdict_by",
                                "verdict_note", "verdict_at", "recording", "trust_deducted"))) {
                    for (EventRecord e : events.values()) {
                        ps.setLong(1, e.id());
                        ps.setString(2, e.uuid().toString());
                        ps.setString(3, e.playerName());
                        ps.setString(4, e.category());
                        ps.setLong(5, e.created());
                        ps.setLong(6, e.lastSeen());
                        ps.setInt(7, e.violations());
                        ps.setString(8, e.verdict() == null || e.verdict() == Verdict.NONE ? null : e.verdict().name());
                        ps.setString(9, e.verdictBy());
                        ps.setString(10, e.verdictNote());
                        if (e.verdictAt() > 0) {
                            ps.setLong(11, e.verdictAt());
                        } else {
                            ps.setNull(11, Types.INTEGER);
                        }
                        ps.setString(12, e.recording());
                        ps.setInt(13, e.trustDeducted());
                        ps.addBatch();
                    }
                    ps.executeBatch();
                }
            }
            if (!codes.isEmpty()) {
                try (PreparedStatement ps = writeConn.prepareStatement(
                        (mysql ? "INSERT IGNORE INTO " : "INSERT OR IGNORE INTO ") + tCodes
                                + "(code, event_id, uuid, created, type) VALUES(?,?,?,?,?)")) {
                    for (CodeRecord c : codes) {
                        ps.setString(1, c.code());
                        ps.setLong(2, c.eventId());
                        ps.setString(3, c.uuid().toString());
                        ps.setLong(4, c.created());
                        ps.setString(5, c.type().name());
                        ps.addBatch();
                    }
                    ps.executeBatch();
                }
            }
            if (!trusts.isEmpty()) {
                try (PreparedStatement ps = writeConn.prepareStatement(
                        "INSERT INTO " + tTrust + "(uuid, name, score, daily_gain, gain_day, updated) VALUES(?,?,?,?,?,?) "
                                + upsert("uuid", "name", "score", "daily_gain", "gain_day", "updated"))) {
                    for (TrustRecord t : trusts) {
                        ps.setString(1, t.uuid().toString());
                        ps.setString(2, t.name());
                        ps.setInt(3, t.score());
                        ps.setInt(4, t.dailyGain());
                        ps.setLong(5, t.gainDay());
                        ps.setLong(6, t.updated());
                        ps.addBatch();
                    }
                    ps.executeBatch();
                }
            }
            if (!logs.isEmpty()) {
                try (PreparedStatement ps = writeConn.prepareStatement(
                        "INSERT INTO " + tTrustLog + "(uuid, actor, delta, score, reason, time) VALUES(?,?,?,?,?,?)")) {
                    for (TrustLogEntry t : logs) {
                        ps.setString(1, t.uuid().toString());
                        ps.setString(2, t.actor());
                        ps.setInt(3, t.delta());
                        ps.setInt(4, t.score());
                        ps.setString(5, t.reason());
                        ps.setLong(6, t.time());
                        ps.addBatch();
                    }
                    ps.executeBatch();
                }
            }
            writeConn.commit();
        } catch (SQLException e) {
            try {
                writeConn.rollback();
            } catch (SQLException ignored) {
                // 忽略
            }
            if (mysql && isConnectionError(e)) {
                logger.log(Level.WARNING, "資料庫連線中斷，" + drained + " 筆資料稍後重試：" + e.getMessage());
                requeue(events, codes, trusts, logs);
            } else {
                logger.log(Level.WARNING, "批次寫入資料庫失敗（" + drained + " 筆）", e);
            }
        } finally {
            try {
                writeConn.setAutoCommit(true);
            } catch (SQLException ignored) {
                // 忽略
            }
        }
    }

    /** 衝突時更新指定欄位（第一個參數是主鍵，不更新） */
    private String upsert(String key, String... columns) {
        StringBuilder sb = new StringBuilder(mysql ? "ON DUPLICATE KEY UPDATE " : "ON CONFLICT(" + key + ") DO UPDATE SET ");
        for (int i = 0; i < columns.length; i++) {
            if (i > 0) {
                sb.append(", ");
            }
            String col = columns[i];
            sb.append(col).append('=').append(mysql ? "VALUES(" + col + ")" : "excluded." + col);
        }
        return sb.toString();
    }

    private static boolean isConnectionError(SQLException e) {
        String state = e.getSQLState();
        return e instanceof java.sql.SQLTransientConnectionException
                || e instanceof java.sql.SQLNonTransientConnectionException
                || (state != null && state.startsWith("08"));
    }

    /** 寫入失敗（連線問題）時把資料放回佇列；佇列中已有較新的同一筆資料時保留較新的 */
    private void requeue(Map<Long, EventRecord> events, List<CodeRecord> codes, List<TrustRecord> trusts,
                         List<TrustLogEntry> logs) {
        for (EventRecord e : events.values()) {
            if (dirtyEvents.putIfAbsent(e.id(), e) == null) {
                queued.incrementAndGet();
            }
        }
        for (TrustRecord t : trusts) {
            if (dirtyTrust.putIfAbsent(t.uuid(), t) == null) {
                queued.incrementAndGet();
            }
        }
        // 錯誤碼與修改紀錄只保留最多 10000 筆，避免資料庫長時間無法連線時記憶體無限增加
        for (CodeRecord c : codes) {
            if (pendingCodes.size() < 10_000) {
                pendingCodes.add(c);
                queued.incrementAndGet();
            }
        }
        for (TrustLogEntry l : logs) {
            if (pendingTrustLogs.size() < 10_000) {
                pendingTrustLogs.add(l);
                queued.incrementAndGet();
            }
        }
    }

    /**
     * 分批刪除早於 cutoff 的事件與錯誤碼（在寫入執行緒執行）。
     *
     * @param onDone 完成後回呼（資料庫執行緒），參數為刪除筆數
     */
    public void cleanup(long cutoffMillis, java.util.function.IntConsumer onDone) {
        if (closed) {
            return;
        }
        writer.execute(() -> {
            if (writeConn == null && !mysql) {
                return;
            }
            flushSafe();
            int total = 0;
            try {
                total += deleteBatched(deleteOld(tCodes, "code", "created"), cutoffMillis);
                total += deleteBatched(deleteOld(tEvents, "event_id", "created"), cutoffMillis);
                total += deleteBatched(deleteOld(tTrustLog, "id", "time"), cutoffMillis);
            } catch (SQLException e) {
                logger.log(Level.WARNING, "清理過期資料失敗", e);
            }
            if (onDone != null) {
                onDone.accept(total);
            }
        });
    }

    private String deleteOld(String table, String key, String timeColumn) {
        if (mysql) {
            return "DELETE FROM " + table + " WHERE " + timeColumn + " < ? LIMIT " + CLEANUP_BATCH;
        }
        return "DELETE FROM " + table + " WHERE " + key + " IN (SELECT " + key + " FROM " + table
                + " WHERE " + timeColumn + " < ? LIMIT " + CLEANUP_BATCH + ")";
    }

    private int deleteBatched(String sql, long cutoff) throws SQLException {
        int total = 0;
        try (PreparedStatement ps = writeConnection().prepareStatement(sql)) {
            while (true) {
                ps.setLong(1, cutoff);
                int n = ps.executeUpdate();
                total += n;
                if (n < CLEANUP_BATCH) {
                    break;
                }
            }
        }
        return total;
    }

    // ---------------- 讀取 ----------------

    public CompletableFuture<Optional<EventRecord>> findEvent(long id) {
        return read(() -> {
            try (PreparedStatement ps = readConnection().prepareStatement("SELECT * FROM " + tEvents + " WHERE event_id=?")) {
                ps.setLong(1, id);
                try (ResultSet rs = ps.executeQuery()) {
                    return rs.next() ? Optional.of(readEvent(rs)) : Optional.<EventRecord>empty();
                }
            }
        });
    }

    public CompletableFuture<Optional<CodeRecord>> findCode(String code) {
        return read(() -> {
            try (PreparedStatement ps = readConnection().prepareStatement("SELECT * FROM " + tCodes + " WHERE code=?")) {
                ps.setString(1, code);
                try (ResultSet rs = ps.executeQuery()) {
                    return rs.next() ? Optional.of(readCode(rs)) : Optional.<CodeRecord>empty();
                }
            }
        });
    }

    public CompletableFuture<List<CodeRecord>> codesForEvent(long eventId) {
        return read(() -> {
            List<CodeRecord> out = new ArrayList<>();
            try (PreparedStatement ps = readConnection().prepareStatement(
                    "SELECT * FROM " + tCodes + " WHERE event_id=? ORDER BY created LIMIT 500")) {
                ps.setLong(1, eventId);
                try (ResultSet rs = ps.executeQuery()) {
                    while (rs.next()) {
                        out.add(readCode(rs));
                    }
                }
            }
            return out;
        });
    }

    public CompletableFuture<List<EventRecord>> recentEvents(UUID uuid, int limit) {
        return read(() -> {
            List<EventRecord> out = new ArrayList<>();
            try (PreparedStatement ps = readConnection().prepareStatement(
                    "SELECT * FROM " + tEvents + " WHERE uuid=? ORDER BY created DESC LIMIT ?")) {
                ps.setString(1, uuid.toString());
                ps.setInt(2, Math.max(1, Math.min(limit, 500)));
                try (ResultSet rs = ps.executeQuery()) {
                    while (rs.next()) {
                        out.add(readEvent(rs));
                    }
                }
            }
            return out;
        });
    }

    public CompletableFuture<List<EventRecord>> unjudgedEvents(UUID uuid, int limit) {
        return read(() -> {
            List<EventRecord> out = new ArrayList<>();
            try (PreparedStatement ps = readConnection().prepareStatement(
                    "SELECT * FROM " + tEvents + " WHERE uuid=? AND verdict IS NULL ORDER BY created DESC LIMIT ?")) {
                ps.setString(1, uuid.toString());
                ps.setInt(2, Math.max(1, Math.min(limit, 1000)));
                try (ResultSet rs = ps.executeQuery()) {
                    while (rs.next()) {
                        out.add(readEvent(rs));
                    }
                }
            }
            return out;
        });
    }

    public CompletableFuture<Optional<TrustRecord>> findTrust(UUID uuid) {
        return read(() -> {
            try (PreparedStatement ps = readConnection().prepareStatement("SELECT * FROM " + tTrust + " WHERE uuid=?")) {
                ps.setString(1, uuid.toString());
                try (ResultSet rs = ps.executeQuery()) {
                    return rs.next() ? Optional.of(readTrust(rs)) : Optional.<TrustRecord>empty();
                }
            }
        });
    }

    /** 依名稱（不分大小寫）找最近更新的一筆 */
    public CompletableFuture<Optional<TrustRecord>> findTrustByName(String name) {
        return read(() -> {
            try (PreparedStatement ps = readConnection().prepareStatement(
                    "SELECT * FROM " + tTrust + " WHERE name=?" + (mysql ? "" : " COLLATE NOCASE")
                            + " ORDER BY updated DESC LIMIT 1")) {
                ps.setString(1, name);
                try (ResultSet rs = ps.executeQuery()) {
                    return rs.next() ? Optional.of(readTrust(rs)) : Optional.<TrustRecord>empty();
                }
            }
        });
    }

    public CompletableFuture<Optional<EventRecord>> latestEvent(UUID uuid) {
        return read(() -> {
            try (PreparedStatement ps = readConnection().prepareStatement(
                    "SELECT * FROM " + tEvents + " WHERE uuid=? ORDER BY created DESC LIMIT 1")) {
                ps.setString(1, uuid.toString());
                try (ResultSet rs = ps.executeQuery()) {
                    return rs.next() ? Optional.of(readEvent(rs)) : Optional.<EventRecord>empty();
                }
            }
        });
    }

    private static TrustRecord readTrust(ResultSet rs) throws SQLException {
        return new TrustRecord(UUID.fromString(rs.getString("uuid")), rs.getString("name"), rs.getInt("score"),
                rs.getInt("daily_gain"), rs.getLong("gain_day"), rs.getLong("updated"));
    }

    private interface SqlSupplier<T> {
        T get() throws SQLException;
    }

    private <T> CompletableFuture<T> read(SqlSupplier<T> query) {
        CompletableFuture<T> future = new CompletableFuture<>();
        if (closed) {
            future.completeExceptionally(new IllegalStateException("database closed"));
            return future;
        }
        try {
            reader.execute(() -> {
                try {
                    if (readConn == null && !mysql) {
                        throw new SQLException("資料庫尚未開啟");
                    }
                    future.complete(query.get());
                } catch (SQLException | RuntimeException e) {
                    future.completeExceptionally(e);
                }
            });
        } catch (java.util.concurrent.RejectedExecutionException e) {
            future.completeExceptionally(e);
        }
        return future;
    }

    private static EventRecord readEvent(ResultSet rs) throws SQLException {
        long verdictAt = rs.getLong("verdict_at");
        if (rs.wasNull()) {
            verdictAt = 0;
        }
        return new EventRecord(
                rs.getLong("event_id"),
                UUID.fromString(rs.getString("uuid")),
                rs.getString("name"),
                rs.getString("category"),
                rs.getLong("created"),
                rs.getLong("last_seen"),
                rs.getInt("violations"),
                Verdict.fromDb(rs.getString("verdict")),
                rs.getString("verdict_by"),
                rs.getString("verdict_note"),
                verdictAt,
                rs.getString("recording"),
                rs.getInt("trust_deducted"));
    }

    private static CodeRecord readCode(ResultSet rs) throws SQLException {
        return new CodeRecord(
                rs.getString("code"),
                rs.getLong("event_id"),
                UUID.fromString(rs.getString("uuid")),
                rs.getLong("created"),
                MessageType.parse(rs.getString("type")));
    }

    // ---------------- 關閉 ----------------

    /** 寫完所有佇列中的資料後關閉（同步等待，最多 timeoutSeconds 秒） */
    public void close(int timeoutSeconds) {
        if (closed) {
            return;
        }
        closed = true;
        try {
            writer.submit(() -> {
                flushSafe();
                closeQuietly(writeConn);
                writeConn = null;
            }).get(timeoutSeconds, TimeUnit.SECONDS);
        } catch (Exception e) {
            logger.log(Level.WARNING, "關閉資料庫時未能寫完所有資料", e);
        }
        try {
            reader.submit(() -> {
                closeQuietly(readConn);
                readConn = null;
            }).get(5, TimeUnit.SECONDS);
        } catch (Exception ignored) {
            // 忽略
        }
        writer.shutdownNow();
        reader.shutdownNow();
    }

    private static void closeQuietly(Connection c) {
        if (c != null) {
            try {
                c.close();
            } catch (SQLException ignored) {
                // 忽略
            }
        }
    }

    /** 測試用：立即寫入並等待完成 */
    void flushNow() throws Exception {
        writer.submit(this::flushSafe).get(30, TimeUnit.SECONDS);
    }

    int pendingCount() {
        return queued.get();
    }

}
