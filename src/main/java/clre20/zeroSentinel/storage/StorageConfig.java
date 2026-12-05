package clre20.zeroSentinel.storage;

import java.nio.file.Path;
import java.util.regex.Pattern;

/**
 * 資料庫連線設定：SQLite（預設，單一伺服器）或 MySQL / MariaDB（多台伺服器共用信用點數與事件）。
 */
public record StorageConfig(Type type, Path sqliteFile, String host, int port, String database,
                            String username, String password, String parameters, String tablePrefix) {

    public enum Type {
        SQLITE,
        MYSQL
    }

    private static final Pattern PREFIX = Pattern.compile("[A-Za-z0-9_]{0,32}");
    private static final Pattern NAME = Pattern.compile("[A-Za-z0-9_$\\-]{1,64}");
    private static final Pattern HOST = Pattern.compile("[A-Za-z0-9.\\-:\\[\\]]{1,253}");

    public static StorageConfig sqlite(Path file) {
        return new StorageConfig(Type.SQLITE, file, "", 0, "", "", "", "", "");
    }

    /** 檢查設定，錯誤時丟出 IllegalArgumentException（訊息直接顯示給管理員） */
    public StorageConfig validate() {
        if (type == Type.MYSQL) {
            if (!HOST.matcher(host).matches()) {
                throw new IllegalArgumentException("storage.database.mysql.host 格式錯誤：" + host);
            }
            if (port < 1 || port > 65535) {
                throw new IllegalArgumentException("storage.database.mysql.port 必須是 1～65535");
            }
            if (!NAME.matcher(database).matches()) {
                throw new IllegalArgumentException("storage.database.mysql.database 只能包含英數字、_、-、$");
            }
            if (!PREFIX.matcher(tablePrefix).matches()) {
                throw new IllegalArgumentException("storage.database.mysql.table-prefix 只能包含英數字與 _（最多 32 字）");
            }
            String lower = parameters == null ? "" : parameters.toLowerCase(java.util.Locale.ROOT);
            for (String bad : new String[]{"allowloadlocalinfile", "allowurlinlocalinfile", "autodeserialize",
                    "allowmultiqueries"}) {
                if (lower.contains(bad)) {
                    throw new IllegalArgumentException("storage.database.mysql.parameters 不允許 " + bad
                            + "（避免資料庫被用來讀取伺服器檔案或執行任意程式）");
                }
            }
        }
        return this;
    }

    public String jdbcUrl() {
        if (type == Type.SQLITE) {
            return "jdbc:sqlite:" + sqliteFile.toAbsolutePath();
        }
        String p = parameters == null || parameters.isBlank() ? "" : "?" + parameters;
        return "jdbc:mysql://" + host + ":" + port + "/" + database + p;
    }

    /** 資料表名稱（只有 MySQL 加前綴） */
    public String table(String name) {
        return type == Type.MYSQL ? tablePrefix + name : name;
    }
}
