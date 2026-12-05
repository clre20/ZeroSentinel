package clre20.zeroSentinel.storage;

import clre20.zeroSentinel.event.CodeRecord;
import clre20.zeroSentinel.event.EventManager;
import clre20.zeroSentinel.event.EventRecord;
import clre20.zeroSentinel.event.MessageType;
import clre20.zeroSentinel.event.Verdict;
import clre20.zeroSentinel.trust.TrustLogEntry;
import clre20.zeroSentinel.trust.TrustRecord;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Test;

import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.logging.Logger;

import static org.junit.jupiter.api.Assertions.*;

/**
 * 需要實際的 MySQL / MariaDB：-Dzs.mysql=host:port:database:user:password（沒有指定就略過）。
 */
class MysqlDatabaseTest {

    private static StorageConfig config(String prefix) {
        String spec = System.getProperty("zs.mysql");
        Assumptions.assumeTrue(spec != null && !spec.isBlank(), "未指定 MySQL，略過");
        String[] p = spec.split(":", 5);
        return new StorageConfig(StorageConfig.Type.MYSQL, Path.of("unused"), p[0], Integer.parseInt(p[1]), p[2],
                p[3], p.length > 4 ? p[4] : "", "useSSL=false&allowPublicKeyRetrieval=true&characterEncoding=utf8", prefix);
    }

    private static void dropTables(StorageConfig cfg) throws Exception {
        try (Connection c = DriverManager.getConnection(cfg.jdbcUrl(), cfg.username(), cfg.password());
             Statement st = c.createStatement()) {
            for (String t : List.of("events", "codes", "trust", "trust_log")) {
                st.execute("DROP TABLE IF EXISTS " + cfg.table(t));
            }
        }
    }

    @Test
    void fullRoundTrip() throws Exception {
        StorageConfig cfg = config("zstest_");
        dropTables(cfg);
        Database db = new Database(cfg, Logger.getLogger("t"), 300, 500);
        db.start();
        assertTrue(db.isMysql());
        EventManager events = new EventManager(db, 100, () -> 60);
        UUID player = UUID.randomUUID();
        EventManager.FlagResult f = events.flag(player, "Steve", "Timer");
        events.flag(player, "Steve", "Timer");
        CodeRecord code = events.issueCode(f.event(), MessageType.WARN);
        events.addTrustDeducted(f.event().id(), 15);
        db.upsertTrust(new TrustRecord(player, "Steve_中文", 480, 4, 20000, System.currentTimeMillis()));
        db.insertTrustLog(new TrustLogEntry(player, "Admin", -20, 480, "測試 原因", System.currentTimeMillis()));
        db.flushNow();
        assertEquals(0, db.pendingCount());

        EventRecord stored = db.findEvent(f.event().id()).get(5, TimeUnit.SECONDS).orElseThrow();
        assertEquals(2, stored.violations());
        assertEquals(15, stored.trustDeducted());
        assertEquals("Timer", stored.category());
        assertEquals(MessageType.WARN, db.findCode(code.code()).get(5, TimeUnit.SECONDS).orElseThrow().type());
        // 重複寫入同一錯誤碼不會失敗
        db.insertCode(code);
        db.flushNow();
        assertEquals(1, db.codesForEvent(f.event().id()).get(5, TimeUnit.SECONDS).size());

        // 更新（upsert）
        events.verdict(f.event().id(), Verdict.LEGIT, "Admin", "誤判").get(5, TimeUnit.SECONDS);
        db.upsertTrust(new TrustRecord(player, "Steve_中文", 500, 4, 20000, System.currentTimeMillis()));
        db.flushNow();
        assertEquals(Verdict.LEGIT, db.findEvent(f.event().id()).get(5, TimeUnit.SECONDS).orElseThrow().verdict());
        TrustRecord t = db.findTrustByName("steve_中文").get(5, TimeUnit.SECONDS).orElseThrow();
        assertEquals(500, t.score());
        assertEquals("Steve_中文", t.name());
        assertEquals(1, db.recentEvents(player, 10).get(5, TimeUnit.SECONDS).size());

        // 清理
        int[] deleted = {-1};
        java.util.concurrent.CountDownLatch done = new java.util.concurrent.CountDownLatch(1);
        db.cleanup(System.currentTimeMillis() + 60_000, n -> {
            deleted[0] = n;
            done.countDown();
        });
        assertTrue(done.await(10, TimeUnit.SECONDS));
        assertEquals(3, deleted[0]); // 1 事件、1 錯誤碼、1 修改紀錄
        db.close(10);
        dropTables(cfg);
    }

    @Test
    void reconnectsAfterConnectionLoss() throws Exception {
        StorageConfig cfg = config("zstest2_");
        dropTables(cfg);
        Database db = new Database(cfg, Logger.getLogger("t"), 300, 500);
        db.start();
        UUID player = UUID.randomUUID();
        db.upsertTrust(new TrustRecord(player, "Alex", 400, 0, 0, 1));
        db.flushNow();
        // 模擬伺服器關閉連線（wait_timeout、重啟）：砍掉這個使用者的其他連線
        try (Connection admin = DriverManager.getConnection(cfg.jdbcUrl(), cfg.username(), cfg.password());
             Statement st = admin.createStatement()) {
            List<Long> ids = new ArrayList<>();
            try (ResultSet rs = st.executeQuery("SELECT ID FROM information_schema.PROCESSLIST WHERE USER='"
                    + cfg.username() + "' AND ID <> CONNECTION_ID()")) {
                while (rs.next()) {
                    ids.add(rs.getLong(1));
                }
            }
            for (long id : ids) {
                st.execute("KILL " + id);
            }
            assertFalse(ids.isEmpty());
        }
        Thread.sleep(200);
        db.upsertTrust(new TrustRecord(player, "Alex", 321, 0, 0, 2));
        db.flushNow();
        assertEquals(321, db.findTrust(player).get(5, TimeUnit.SECONDS).orElseThrow().score());
        db.close(10);
        dropTables(cfg);
    }

    @Test
    void rejectsUnsafeSettings() {
        StorageConfig ok = new StorageConfig(StorageConfig.Type.MYSQL, Path.of("x"), "db.example.com", 3306, "mc",
                "u", "p", "useSSL=true", "zs_");
        ok.validate();
        assertThrows(IllegalArgumentException.class, () -> new StorageConfig(StorageConfig.Type.MYSQL, Path.of("x"),
                "db", 3306, "mc", "u", "p", "", "zs_; DROP TABLE x;").validate());
        assertThrows(IllegalArgumentException.class, () -> new StorageConfig(StorageConfig.Type.MYSQL, Path.of("x"),
                "db", 3306, "mc", "u", "p", "allowLoadLocalInfile=true", "zs_").validate());
        assertThrows(IllegalArgumentException.class, () -> new StorageConfig(StorageConfig.Type.MYSQL, Path.of("x"),
                "db", 3306, "mc", "u", "p", "useSSL=false&ALLOWLOADLOCALINFILE=TRUE", "zs_").validate());
        assertThrows(IllegalArgumentException.class, () -> new StorageConfig(StorageConfig.Type.MYSQL, Path.of("x"),
                "db/evil", 3306, "mc", "u", "p", "", "zs_").validate());
    }
}
