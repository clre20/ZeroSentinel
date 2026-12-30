package clre20.zeroSentinel.config;

import clre20.zeroSentinel.ZeroSentinel;
import org.bukkit.configuration.file.YamlConfiguration;

import java.time.format.DateTimeFormatter;
import java.util.List;

/**
 * config.yml 讀取與防呆。所有值在讀取時就限制範圍，執行期間直接讀欄位，不再碰檔案。
 * 欄位皆為 volatile：重載時由主執行緒寫入，netty 與背景執行緒讀取。
 */
public final class ConfigManager {

    private final ZeroSentinel plugin;

    // 錄製
    private volatile boolean recordEnabled = true;
    private volatile int bufferBytes = 256 * 1024;
    private volatile int bufferSeconds = 10;
    private volatile int maxPacketBytes = 32 * 1024;
    private volatile boolean recordOnFlag = true;
    private volatile int afterFlagSeconds = 5;
    private volatile int manualMaxSeconds = 300;
    private volatile long maxSessionBytes = 32L * 1024 * 1024;

    // 儲存
    private volatile long recordingsMaxTotalBytes = 2048L * 1024 * 1024;
    private volatile int recordingsRetentionDays = 30;
    private volatile int dbFlushSeconds = 5;
    private volatile int dbBatchSize = 500;
    private volatile int dbCacheSize = 2000;
    private volatile int dbRetentionDays = 30;

    // 事件
    private volatile int mergeWindowSeconds = 60;

    // 介面與顯示
    private volatile int guiRecordSeconds = 60;
    private volatile DateTimeFormatter timeFormat = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");

    // 檢查：共用
    private volatile int joinGraceSeconds = 15;
    private volatile int maxLoadWaitSeconds = 60;
    private volatile boolean alertsEnabled = true;

    // 檢查：客戶端回報異常
    private volatile boolean clientReportEnabled = true;
    private volatile int clientReportSilenceSeconds = 10;
    private volatile int clientReportIntervalSeconds = 10;
    private volatile int clientReportKickAfter = 6;
    private volatile int clientReportRepeatKickMinutes = 30;
    private volatile int clientReportTrustPerViolation = 5;
    private volatile int clientReportTrustPerKick = 30;
    private volatile int clientReportRemoveAfterSeconds = 60;
    private volatile boolean clientReportCheckBedrock = false;
    private volatile boolean clientFrozenEnabled = true;
    private volatile int clientFrozenKickSeconds = 60;

    private volatile clre20.zeroSentinel.storage.StorageConfig storageConfig;

    // Reach
    private volatile boolean reachEnabled = true;
    private volatile boolean reachLegacy = false;
    private volatile double reachMaxDistance = 3.1;
    private volatile double reachHitboxExpand = 0.0;
    private volatile int reachAlertIntervalSeconds = 10;
    private volatile int combatTransactionIntervalMs = 100;
    private volatile boolean bedrockReachEnabled = true;
    private volatile double bedrockReachMaxDistance = 4.5;
    private volatile int bedrockReachExtraMs = 1000;

    // 移動模擬：世界副本
    private volatile boolean worldEnabled = true;
    private volatile int worldMaxChunks = 1089;
    private volatile int worldSnapshotRadius = 2;
    private volatile boolean movementEnabled = true;
    private volatile boolean movementDebug = false;
    private volatile boolean movementCheckEnabled = true;
    private volatile double movementMinOffset = 0.001;
    private volatile double movementDecay = 0.98;
    private volatile double movementBufferLimit = 1.0;
    private volatile int movementAlertIntervalSeconds = 10;
    private volatile boolean movementSetbackEnabled = false;
    private volatile double movementSetbackBuffer = 0.5;
    private volatile int movementSetbackCooldownMs = 500;
    private volatile int movementSetbackMaxAgeSeconds = 10;
    private volatile double movementSetbackMaxDistance = 16.0;

    // Hitboxes
    private volatile boolean hitboxesEnabled = true;
    private volatile double hitboxesExpand = 0.1;
    private volatile int hitboxesAlertIntervalSeconds = 10;
    private volatile boolean hitboxesDebug = false;

    // 封包順序（Post）
    private volatile boolean postEnabled = true;
    private volatile boolean postLegacy = false;
    private volatile int postAlertIntervalSeconds = 10;

    // PING 未回應
    private volatile boolean transactionTimeoutEnabled = true;
    private volatile boolean transactionTimeoutLegacy = false;
    private volatile int transactionTimeoutSeconds = 30;
    private volatile int transactionTimeoutAlertIntervalSeconds = 30;
    private volatile boolean perfEnabled = true;

    // Timer
    private volatile boolean timerEnabled = true;
    private volatile boolean timerBedrock = false;
    private volatile boolean timerLegacy = false;
    private volatile int timerDriftMs = 1000;
    private volatile int timerAlertIntervalSeconds = 10;

    // transaction
    private volatile int transactionIntervalMs = 1000;

    // 封包檢查
    private volatile boolean packetChecksEnabled = true;
    private volatile boolean packetChecksBedrock = false;
    private volatile boolean packetChecksCancel = true;
    private volatile int packetAlertIntervalSeconds = 10;
    private volatile java.util.Set<clre20.zeroSentinel.check.PacketRule> packetRulesDisabled =
            java.util.EnumSet.noneOf(clre20.zeroSentinel.check.PacketRule.class);
    private volatile java.util.Map<clre20.zeroSentinel.check.PacketRule, clre20.zeroSentinel.check.PacketRule.Action> packetActions =
            new java.util.EnumMap<>(clre20.zeroSentinel.check.PacketRule.class);
    private volatile int packetCrashKickAfter = 3;
    private volatile int packetCrashRemoveAfterSeconds = 30;
    private volatile int packetCrashRepeatKickMinutes = 30;
    private volatile int packetCrashTrustPerViolation = 10;
    private volatile int packetCrashTrustPerKick = 30;
    private volatile int packetBadTrustPerViolation = 5;
    private volatile int limitNameItem = 50;
    private volatile int limitTabComplete = 2048;
    private volatile int limitPluginMessage = 32767;
    private volatile int limitBookPages = 100;
    private volatile int limitBookPageChars = 1024;
    private volatile int limitBookTitle = 32;
    private volatile int limitSignLine = 384;

    // 信用點數
    private volatile int trustStart = 500;
    private volatile int trustMax = 1000;
    private volatile int trustDenyJoinAt = 0;
    private volatile int trustGainAmount = 2;
    private volatile int trustGainMinutes = 30;
    private volatile int trustDailyGainCap = 20;
    private volatile int trustHighThreshold = 800;
    private volatile double trustHighMultiplier = 2.0;
    private volatile int trustLowThreshold = 300;
    private volatile double trustLowMultiplier = 0.5;

    // 卡頓
    private volatile int lagStallThresholdMs = 1000;
    private volatile int lagGraceSeconds = 5;
    private volatile double lagMinTps = 18.0;

    // 其他
    private volatile boolean debugEnabled = false;
    private volatile boolean updateCheckOnStartup = true;
    private volatile boolean updateNotifyOnJoin = true;

    public ConfigManager(ZeroSentinel plugin) {
        this.plugin = plugin;
    }

    public void load() {
        YamlConfiguration cfg = YamlMerger.loadAndMerge(plugin, "config.yml", List.of());

        recordEnabled = cfg.getBoolean("record.enabled", true);
        bufferBytes = clamp(cfg.getInt("record.buffer-kb", 256), 32, 4096) * 1024;
        bufferSeconds = clamp(cfg.getInt("record.buffer-seconds", 10), 1, 60);
        maxPacketBytes = clamp(cfg.getInt("record.max-packet-kb", 32), 1, 1024) * 1024;
        recordOnFlag = cfg.getBoolean("record.on-flag", true);
        afterFlagSeconds = clamp(cfg.getInt("record.after-flag-seconds", 5), 0, 60);
        manualMaxSeconds = clamp(cfg.getInt("record.manual-max-seconds", 300), 1, 3600);
        maxSessionBytes = clamp(cfg.getInt("record.max-session-mb", 32), 1, 1024) * 1024L * 1024L;

        recordingsMaxTotalBytes = clamp(cfg.getInt("storage.recordings.max-total-mb", 2048), 0, 1_048_576) * 1024L * 1024L;
        recordingsRetentionDays = clamp(cfg.getInt("storage.recordings.retention-days", 30), 0, 3650);
        dbFlushSeconds = clamp(cfg.getInt("storage.database.flush-seconds", 5), 1, 300);
        dbBatchSize = clamp(cfg.getInt("storage.database.batch-size", 500), 10, 10_000);
        dbCacheSize = clamp(cfg.getInt("storage.database.cache-size", 2000), 100, 100_000);
        dbRetentionDays = clamp(cfg.getInt("storage.database.retention-days", 30), 0, 3650);
        String type = cfg.getString("storage.database.type", "sqlite");
        storageConfig = new clre20.zeroSentinel.storage.StorageConfig(
                "mysql".equalsIgnoreCase(type) || "mariadb".equalsIgnoreCase(type)
                        ? clre20.zeroSentinel.storage.StorageConfig.Type.MYSQL
                        : clre20.zeroSentinel.storage.StorageConfig.Type.SQLITE,
                plugin.getDataFolder().toPath().resolve("data.db"),
                cfg.getString("storage.database.mysql.host", "127.0.0.1"),
                cfg.getInt("storage.database.mysql.port", 3306),
                cfg.getString("storage.database.mysql.database", "minecraft"),
                cfg.getString("storage.database.mysql.username", "root"),
                cfg.getString("storage.database.mysql.password", ""),
                cfg.getString("storage.database.mysql.parameters", "useSSL=false&allowPublicKeyRetrieval=true&characterEncoding=utf8"),
                cfg.getString("storage.database.mysql.table-prefix", "zs_"));

        mergeWindowSeconds = clamp(cfg.getInt("events.merge-window-seconds", 60), 1, 3600);

        guiRecordSeconds = clamp(cfg.getInt("gui.record-seconds", 60), 1, 3600);
        String pattern = cfg.getString("display.time-format", "yyyy-MM-dd HH:mm:ss");
        try {
            timeFormat = DateTimeFormatter.ofPattern(pattern == null ? "yyyy-MM-dd HH:mm:ss" : pattern);
        } catch (IllegalArgumentException e) {
            plugin.getLogger().warning("display.time-format 格式錯誤，改用預設值。");
            timeFormat = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");
        }

        joinGraceSeconds = clamp(cfg.getInt("checks.join-grace-seconds", 15), 0, 300);
        maxLoadWaitSeconds = clamp(cfg.getInt("checks.max-load-wait-seconds", 60), 0, 600);
        alertsEnabled = cfg.getBoolean("checks.alerts", true);

        clientReportEnabled = cfg.getBoolean("checks.client-report.enabled", true);
        clientReportSilenceSeconds = clamp(cfg.getInt("checks.client-report.silence-seconds", 10), 3, 300);
        clientReportIntervalSeconds = clamp(cfg.getInt("checks.client-report.interval-seconds", 10), 1, 300);
        clientReportKickAfter = clamp(cfg.getInt("checks.client-report.kick-after", 6), 1, 1000);
        clientReportRepeatKickMinutes = clamp(cfg.getInt("checks.client-report.repeat-kick-minutes", 30), 0, 10080);
        clientReportTrustPerViolation = clamp(cfg.getInt("checks.client-report.trust-per-violation", 5), 0, 1000);
        clientReportTrustPerKick = clamp(cfg.getInt("checks.client-report.trust-per-kick", 30), 0, 1000);
        clientReportRemoveAfterSeconds = clamp(cfg.getInt("checks.client-report.remove-violations-after", 60), 1, 86400);
        clientReportCheckBedrock = cfg.getBoolean("checks.client-report.check-bedrock", false);
        clientFrozenEnabled = cfg.getBoolean("checks.client-frozen.enabled", true);
        clientFrozenKickSeconds = clamp(cfg.getInt("checks.client-frozen.kick-after-seconds", 60), 10, 3600);

        reachEnabled = cfg.getBoolean("checks.reach.enabled", true);
        reachLegacy = cfg.getBoolean("checks.reach.check-legacy-clients", false);
        reachMaxDistance = Math.max(3.0, Math.min(10.0, cfg.getDouble("checks.reach.max-distance", 3.1)));
        reachHitboxExpand = Math.max(0.0, Math.min(1.0, cfg.getDouble("checks.reach.hitbox-expand", 0.0)));
        reachAlertIntervalSeconds = clamp(cfg.getInt("checks.reach.alert-interval-seconds", 10), 1, 3600);
        combatTransactionIntervalMs = clamp(cfg.getInt("checks.reach.combat-transaction-interval-ms", 100), 50, 1000);
        bedrockReachEnabled = cfg.getBoolean("checks.reach.bedrock.enabled", true);
        bedrockReachMaxDistance = Math.max(3.0, Math.min(10.0, cfg.getDouble("checks.reach.bedrock.max-distance", 4.5)));
        bedrockReachExtraMs = clamp(cfg.getInt("checks.reach.bedrock.extra-latency-ms", 1000), 0, 10000);

        worldEnabled = cfg.getBoolean("movement.world.enabled", true);
        worldMaxChunks = clamp(cfg.getInt("movement.world.max-chunks", 1089), 81, 4225);
        movementEnabled = cfg.getBoolean("movement.simulation.enabled", true);
        movementDebug = cfg.getBoolean("movement.simulation.debug", false);
        movementCheckEnabled = cfg.getBoolean("movement.check.enabled", true);
        movementMinOffset = Math.max(1.0E-5, Math.min(1.0, cfg.getDouble("movement.check.min-offset", 0.001)));
        movementDecay = Math.max(0.5, Math.min(0.999, cfg.getDouble("movement.check.decay", 0.98)));
        movementBufferLimit = Math.max(0.01, Math.min(100.0, cfg.getDouble("movement.check.buffer-limit", 1.0)));
        movementAlertIntervalSeconds = clamp(cfg.getInt("movement.check.alert-interval-seconds", 10), 1, 3600);
        movementSetbackEnabled = cfg.getBoolean("movement.check.setback.enabled", false);
        movementSetbackBuffer = Math.max(0.01, Math.min(100.0, cfg.getDouble("movement.check.setback.buffer", 0.5)));
        movementSetbackCooldownMs = clamp(cfg.getInt("movement.check.setback.cooldown-ms", 500), 0, 60000);
        movementSetbackMaxAgeSeconds = clamp(cfg.getInt("movement.check.setback.max-age-seconds", 10), 1, 300);
        movementSetbackMaxDistance = Math.max(1.0, Math.min(256.0, cfg.getDouble("movement.check.setback.max-distance", 16.0)));
        worldSnapshotRadius = clamp(cfg.getInt("movement.world.snapshot-radius", 2), 0, 4);

        hitboxesEnabled = cfg.getBoolean("checks.hitboxes.enabled", true);
        hitboxesExpand = Math.max(0.0, Math.min(1.0, cfg.getDouble("checks.hitboxes.expand", 0.1)));
        hitboxesAlertIntervalSeconds = clamp(cfg.getInt("checks.hitboxes.alert-interval-seconds", 10), 1, 3600);
        hitboxesDebug = cfg.getBoolean("checks.hitboxes.debug", false);

        postEnabled = cfg.getBoolean("checks.packet-order.enabled", true);
        postLegacy = cfg.getBoolean("checks.packet-order.check-legacy-clients", false);
        postAlertIntervalSeconds = clamp(cfg.getInt("checks.packet-order.alert-interval-seconds", 10), 1, 3600);

        transactionTimeoutEnabled = cfg.getBoolean("checks.transaction-timeout.enabled", true);
        transactionTimeoutLegacy = cfg.getBoolean("checks.transaction-timeout.check-legacy-clients", false);
        transactionTimeoutSeconds = clamp(cfg.getInt("checks.transaction-timeout.timeout-seconds", 30), 10, 600);
        transactionTimeoutAlertIntervalSeconds = clamp(cfg.getInt("checks.transaction-timeout.alert-interval-seconds", 30), 1, 3600);
        perfEnabled = cfg.getBoolean("perf.enabled", true);
        clre20.zeroSentinel.perf.PerfStats.INSTANCE.setEnabled(perfEnabled);

        timerEnabled = cfg.getBoolean("checks.timer.enabled", true);
        timerBedrock = cfg.getBoolean("checks.timer.check-bedrock", false);
        timerLegacy = cfg.getBoolean("checks.timer.check-legacy-clients", false);
        // 1.4.0 起改用 max-ahead-ms（舊的 drift-ms: 300 太嚴格，不再讀取）
        timerDriftMs = clamp(cfg.getInt("checks.timer.max-ahead-ms", 1000), 300, 10_000);
        timerAlertIntervalSeconds = clamp(cfg.getInt("checks.timer.alert-interval-seconds", 10), 1, 3600);

        transactionIntervalMs = clamp(cfg.getInt("transaction.interval-ms", 1000), 200, 10_000);

        packetChecksEnabled = cfg.getBoolean("checks.packets.enabled", true);
        packetChecksBedrock = cfg.getBoolean("checks.packets.check-bedrock", false);
        packetChecksCancel = cfg.getBoolean("checks.packets.cancel", true);
        packetAlertIntervalSeconds = clamp(cfg.getInt("checks.packets.alert-interval-seconds", 10), 1, 3600);
        java.util.Set<clre20.zeroSentinel.check.PacketRule> disabled =
                java.util.EnumSet.noneOf(clre20.zeroSentinel.check.PacketRule.class);
        for (String key : cfg.getStringList("checks.packets.disabled")) {
            for (clre20.zeroSentinel.check.PacketRule r : clre20.zeroSentinel.check.PacketRule.values()) {
                if (r.key().equalsIgnoreCase(key)) {
                    disabled.add(r);
                }
            }
        }
        packetRulesDisabled = disabled;
        java.util.Map<clre20.zeroSentinel.check.PacketRule, clre20.zeroSentinel.check.PacketRule.Action> actions =
                new java.util.EnumMap<>(clre20.zeroSentinel.check.PacketRule.class);
        for (clre20.zeroSentinel.check.PacketRule r : clre20.zeroSentinel.check.PacketRule.values()) {
            actions.put(r, clre20.zeroSentinel.check.PacketRule.Action.parse(
                    cfg.getString("checks.packets.actions." + r.key()), r.defaultAction()));
        }
        packetActions = actions;
        packetCrashKickAfter = clamp(cfg.getInt("checks.packets.crash.kick-after", 3), 1, 1000);
        packetCrashRemoveAfterSeconds = clamp(cfg.getInt("checks.packets.crash.remove-violations-after", 30), 1, 3600);
        packetCrashRepeatKickMinutes = clamp(cfg.getInt("checks.packets.crash.repeat-kick-minutes", 30), 0, 10_080);
        packetCrashTrustPerViolation = clamp(cfg.getInt("checks.packets.crash.trust-per-violation", 10), 0, 1000);
        packetCrashTrustPerKick = clamp(cfg.getInt("checks.packets.crash.trust-per-kick", 30), 0, 1000);
        packetBadTrustPerViolation = clamp(cfg.getInt("checks.packets.bad.trust-per-violation", 5), 0, 1000);
        limitNameItem = clamp(cfg.getInt("checks.packets.limits.name-item", 50), 1, 32767);
        limitTabComplete = clamp(cfg.getInt("checks.packets.limits.tab-complete", 2048), 1, 32767);
        limitPluginMessage = clamp(cfg.getInt("checks.packets.limits.plugin-message-bytes", 32767), 1, 2_097_152);
        limitBookPages = clamp(cfg.getInt("checks.packets.limits.book-pages", 100), 1, 10_000);
        limitBookPageChars = clamp(cfg.getInt("checks.packets.limits.book-page-chars", 1024), 1, 32767);
        limitBookTitle = clamp(cfg.getInt("checks.packets.limits.book-title", 32), 1, 32767);
        limitSignLine = clamp(cfg.getInt("checks.packets.limits.sign-line", 384), 1, 32767);

        trustMax = clamp(cfg.getInt("trust.max", 1000), 1, 1_000_000);
        trustStart = clamp(cfg.getInt("trust.start", 500), 0, trustMax);
        trustDenyJoinAt = clamp(cfg.getInt("trust.deny-join-at", 0), -1, trustMax);
        trustGainAmount = clamp(cfg.getInt("trust.gain.amount", 2), 0, trustMax);
        trustGainMinutes = clamp(cfg.getInt("trust.gain.every-minutes", 30), 1, 1440);
        trustDailyGainCap = clamp(cfg.getInt("trust.gain.daily-cap", 20), 0, trustMax);
        trustHighThreshold = clamp(cfg.getInt("trust.high.threshold", 800), 0, trustMax);
        trustHighMultiplier = clampD(cfg.getDouble("trust.high.multiplier", 2.0), 0.1, 10.0);
        trustLowThreshold = clamp(cfg.getInt("trust.low.threshold", 300), 0, trustMax);
        trustLowMultiplier = clampD(cfg.getDouble("trust.low.multiplier", 0.5), 0.1, 10.0);

        lagStallThresholdMs = clamp(cfg.getInt("lag.stall-threshold-ms", 1000), 200, 60_000);
        lagGraceSeconds = clamp(cfg.getInt("lag.grace-seconds", 5), 0, 120);
        lagMinTps = clampD(cfg.getDouble("lag.min-tps", 18.0), 0.0, 20.0);

        debugEnabled = cfg.getBoolean("debug.enabled", false);
        updateCheckOnStartup = cfg.getBoolean("update-checker.check-on-startup", true);
        updateNotifyOnJoin = cfg.getBoolean("update-checker.notify-on-join", true);
    }

    private static int clamp(int value, int min, int max) {
        return Math.max(min, Math.min(max, value));
    }

    private static double clampD(double value, double min, double max) {
        if (Double.isNaN(value)) {
            return min;
        }
        return Math.max(min, Math.min(max, value));
    }

    public boolean isRecordEnabled() {
        return recordEnabled;
    }

    public int getBufferBytes() {
        return bufferBytes;
    }

    public int getBufferSeconds() {
        return bufferSeconds;
    }

    public int getMaxPacketBytes() {
        return maxPacketBytes;
    }

    public boolean isRecordOnFlag() {
        return recordOnFlag;
    }

    public int getAfterFlagSeconds() {
        return afterFlagSeconds;
    }

    public int getManualMaxSeconds() {
        return manualMaxSeconds;
    }

    public long getMaxSessionBytes() {
        return maxSessionBytes;
    }

    public long getRecordingsMaxTotalBytes() {
        return recordingsMaxTotalBytes;
    }

    public int getRecordingsRetentionDays() {
        return recordingsRetentionDays;
    }

    public int getDbFlushSeconds() {
        return dbFlushSeconds;
    }

    public int getDbBatchSize() {
        return dbBatchSize;
    }

    public int getDbCacheSize() {
        return dbCacheSize;
    }

    public int getDbRetentionDays() {
        return dbRetentionDays;
    }

    public int getMergeWindowSeconds() {
        return mergeWindowSeconds;
    }

    public int getGuiRecordSeconds() {
        return Math.min(guiRecordSeconds, manualMaxSeconds);
    }

    public DateTimeFormatter getTimeFormat() {
        return timeFormat;
    }

    public boolean isDebugEnabled() {
        return debugEnabled;
    }

    public boolean isUpdateCheckOnStartup() {
        return updateCheckOnStartup;
    }

    public boolean isUpdateNotifyOnJoin() {
        return updateNotifyOnJoin;
    }

    public int getJoinGraceSeconds() { return joinGraceSeconds; }
    public int getMaxLoadWaitSeconds() { return maxLoadWaitSeconds; }
    public boolean isAlertsEnabled() { return alertsEnabled; }
    public boolean isClientReportEnabled() { return clientReportEnabled; }
    public int getClientReportSilenceSeconds() { return clientReportSilenceSeconds; }
    public int getClientReportIntervalSeconds() { return clientReportIntervalSeconds; }
    public int getClientReportKickAfter() { return clientReportKickAfter; }
    public int getClientReportRepeatKickMinutes() { return clientReportRepeatKickMinutes; }
    public int getClientReportTrustPerViolation() { return clientReportTrustPerViolation; }
    public int getClientReportTrustPerKick() { return clientReportTrustPerKick; }
    public int getClientReportRemoveAfterSeconds() { return clientReportRemoveAfterSeconds; }
    public boolean isClientReportCheckBedrock() { return clientReportCheckBedrock; }
    public boolean isClientFrozenEnabled() { return clientFrozenEnabled; }
    public int getClientFrozenKickSeconds() { return clientFrozenKickSeconds; }
    public int getTrustStart() { return trustStart; }
    public int getTrustMax() { return trustMax; }
    public int getTrustDenyJoinAt() { return trustDenyJoinAt; }
    public int getTrustGainAmount() { return trustGainAmount; }
    public int getTrustGainMinutes() { return trustGainMinutes; }
    public int getTrustDailyGainCap() { return trustDailyGainCap; }
    public int getTrustHighThreshold() { return trustHighThreshold; }
    public double getTrustHighMultiplier() { return trustHighMultiplier; }
    public int getTrustLowThreshold() { return trustLowThreshold; }
    public double getTrustLowMultiplier() { return trustLowMultiplier; }
    public int getLagStallThresholdMs() { return lagStallThresholdMs; }
    public int getLagGraceSeconds() { return lagGraceSeconds; }
    public double getLagMinTps() { return lagMinTps; }
    public int getTransactionIntervalMs() { return transactionIntervalMs; }
    public boolean isPacketChecksEnabled() { return packetChecksEnabled; }
    public boolean isPacketChecksBedrock() { return packetChecksBedrock; }
    public boolean isPacketChecksCancel() { return packetChecksCancel; }
    public int getPacketAlertIntervalSeconds() { return packetAlertIntervalSeconds; }
    public boolean isPacketRuleDisabled(clre20.zeroSentinel.check.PacketRule rule) { return packetRulesDisabled.contains(rule); }
    public int getLimitNameItem() { return limitNameItem; }
    public int getLimitTabComplete() { return limitTabComplete; }
    public int getLimitPluginMessage() { return limitPluginMessage; }
    public int getLimitBookPages() { return limitBookPages; }
    public int getLimitBookPageChars() { return limitBookPageChars; }
    public int getLimitBookTitle() { return limitBookTitle; }
    public int getLimitSignLine() { return limitSignLine; }
    public boolean isTimerEnabled() { return timerEnabled; }
    public boolean isTimerBedrock() { return timerBedrock; }
    public boolean isTimerLegacy() { return timerLegacy; }
    public int getTimerDriftMs() { return timerDriftMs; }
    public int getTimerAlertIntervalSeconds() { return timerAlertIntervalSeconds; }
    /** 資料庫連線設定（只在啟動時套用，重載不會切換資料庫） */
    public clre20.zeroSentinel.storage.StorageConfig getStorageConfig() { return storageConfig; }
    public clre20.zeroSentinel.check.PacketRule.Action getPacketAction(clre20.zeroSentinel.check.PacketRule r) {
        return packetActions.getOrDefault(r, r.defaultAction());
    }
    public int getPacketCrashKickAfter() { return packetCrashKickAfter; }
    public int getPacketCrashRemoveAfterSeconds() { return packetCrashRemoveAfterSeconds; }
    public int getPacketCrashRepeatKickMinutes() { return packetCrashRepeatKickMinutes; }
    public int getPacketCrashTrustPerViolation() { return packetCrashTrustPerViolation; }
    public int getPacketCrashTrustPerKick() { return packetCrashTrustPerKick; }
    public int getPacketBadTrustPerViolation() { return packetBadTrustPerViolation; }
    public boolean isTransactionTimeoutEnabled() { return transactionTimeoutEnabled; }
    public boolean isTransactionTimeoutLegacy() { return transactionTimeoutLegacy; }
    public int getTransactionTimeoutSeconds() { return transactionTimeoutSeconds; }
    public int getTransactionTimeoutAlertIntervalSeconds() { return transactionTimeoutAlertIntervalSeconds; }
    public boolean isReachEnabled() { return reachEnabled; }
    public boolean isReachLegacy() { return reachLegacy; }
    public double getReachMaxDistance() { return reachMaxDistance; }
    public double getReachHitboxExpand() { return reachHitboxExpand; }
    public int getReachAlertIntervalSeconds() { return reachAlertIntervalSeconds; }
    public boolean isBedrockReachEnabled() { return bedrockReachEnabled; }
    public double getBedrockReachMaxDistance() { return bedrockReachMaxDistance; }
    public int getBedrockReachExtraMs() { return bedrockReachExtraMs; }
    public boolean isHitboxesEnabled() { return hitboxesEnabled; }
    public double getHitboxesExpand() { return hitboxesExpand; }
    public int getHitboxesAlertIntervalSeconds() { return hitboxesAlertIntervalSeconds; }
    public boolean isPostEnabled() { return postEnabled; }
    public boolean isPostLegacy() { return postLegacy; }
    public int getPostAlertIntervalSeconds() { return postAlertIntervalSeconds; }
    public int getCombatTransactionIntervalMs() { return combatTransactionIntervalMs; }
    public boolean isHitboxesDebug() { return hitboxesDebug; }
    public boolean isWorldEnabled() { return worldEnabled; }
    public int getWorldMaxChunks() { return worldMaxChunks; }
    public int getWorldSnapshotRadius() { return worldSnapshotRadius; }
    public boolean isMovementEnabled() { return movementEnabled && worldEnabled; }
    public boolean isMovementDebug() { return movementDebug; }
    public boolean isMovementCheckEnabled() { return movementCheckEnabled; }
    public double getMovementMinOffset() { return movementMinOffset; }
    public double getMovementDecay() { return movementDecay; }
    public double getMovementBufferLimit() { return movementBufferLimit; }
    public int getMovementAlertIntervalSeconds() { return movementAlertIntervalSeconds; }
    public boolean isMovementSetbackEnabled() { return movementSetbackEnabled; }
    public double getMovementSetbackBuffer() { return movementSetbackBuffer; }
    public int getMovementSetbackCooldownMs() { return movementSetbackCooldownMs; }
    public int getMovementSetbackMaxAgeSeconds() { return movementSetbackMaxAgeSeconds; }
    public double getMovementSetbackMaxDistance() { return movementSetbackMaxDistance; }
}
