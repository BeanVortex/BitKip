package io.beanvortex.bitkip.repo;

import com.zaxxer.hikari.HikariConfig;
import com.zaxxer.hikari.HikariDataSource;
import io.beanvortex.bitkip.config.AppConfigs;

import java.sql.Connection;
import java.sql.SQLException;
import java.time.LocalDateTime;
import java.util.LinkedList;
import java.util.List;

import static io.beanvortex.bitkip.repo.DownloadsRepo.COL_ID;
import static io.beanvortex.bitkip.utils.IOUtils.backupDb;

public class DatabaseHelper {


    static final String QUEUE_DOWNLOAD_TABLE_NAME = "queue_download";
    public static final String DOWNLOADS_TABLE_NAME = "downloads";
    public static final String QUEUES_TABLE_NAME = "queues";
    static final String SCHEDULE_TABLE_NAME = "schedules";

    public static String COL_DOWNLOAD_ID = "download_id",
            COL_QUEUE_ID = "queue_id";

    private static final HikariDataSource dataSource;

    static {
        HikariConfig config = new HikariConfig();
        config.setJdbcUrl("jdbc:sqlite:" + AppConfigs.dataPath + "bitkip.db"); // JDBC URL
        config.setMaximumPoolSize(10); // Maximum number of connections in the pool
        config.setMinimumIdle(2); // Minimum number of idle connections
        config.setIdleTimeout(30000); // Timeout for idle connections (in milliseconds)
        config.setMaxLifetime(1800000); // Maximum lifetime of a connection (in milliseconds)
        config.setConnectionTimeout(30000); // Timeout for acquiring a connection (in milliseconds)
        config.setPoolName("BitKipDBPool"); // Name of the connection pool
        config.setConnectionInitSql("PRAGMA foreign_keys=ON;");
        dataSource = new HikariDataSource(config);
    }


    synchronized static Connection openConnection() throws SQLException {
        return dataSource.getConnection();
    }


    synchronized static void runSQL(String sql, boolean ignoreStackTrace) {
        try (var conn = openConnection();
             var stmt = conn.createStatement()) {
            stmt.execute(sql);
        } catch (SQLException e) {
            if (!ignoreStackTrace)
                throw new RuntimeException(e);
        }
    }

    public synchronized static void updateCols(String[] columns, String[] values, String table, int id) {
        var length = columns.length;
        if (length != values.length)
            throw new RuntimeException("columns and values do not match by length");

        var builder = new StringBuilder("UPDATE ");
        builder.append(table).append(" SET ");
        for (int i = 0; i < length; i++) {
            boolean isInteger = false;
            try {
                Integer.parseInt(values[i]);
                isInteger = true;
            } catch (Exception ignore) {
            }
            var val = values[i];
            if (!isInteger && !val.equals("NULL"))
                val = "\"" + val + "\"";
            builder.append(columns[i]).append("=").append(val);
            if (i != length - 1)
                builder.append(",");
        }
        builder.append(" WHERE ").append(COL_ID).append("=").append(id).append(";");
        DatabaseHelper.runSQL(builder.toString(), false);
    }

    public synchronized static void updateCol(String column, String value, String table, int id) {

        boolean isInteger = false;
        try {
            Integer.parseInt(value);
            isInteger = true;
        } catch (Exception ignore) {
        }
        if (!isInteger && !value.equals("NULL"))
            value = "\"" + value + "\"";

        var sql = """
                UPDATE %s SET %s=%s WHERE %s=%d;
                """
                .formatted(table, column, value, COL_ID, id);

        DatabaseHelper.runSQL(sql, false);
    }


    // Index 0 = schema v1, index 1 = v2, and so on. Never edit old entries, only append.
    private static final List<List<String>> MIGRATIONS = List.of(
            List.of(
                    "ALTER TABLE downloads ADD COLUMN status VARCHAR NOT NULL DEFAULT Paused",
                    "UPDATE downloads " +
                            "SET status = CASE " +
                            "    WHEN complete_date IS NULL THEN 'Paused' " +
                            "    ELSE 'Completed' " +
                            "END;",
                    "ALTER TABLE downloads ADD COLUMN credential VARCHAR DEFAULT ''",
                    "ALTER TABLE downloads ADD COLUMN turnoff_mode VARCHAR DEFAULT 'NOTHING'",
                    "ALTER TABLE downloads ADD COLUMN show_complete_dialog INTEGER DEFAULT 0",
                    "ALTER TABLE downloads ADD COLUMN open_after_complete INTEGER DEFAULT 0",
                    "ALTER TABLE downloads ADD COLUMN add_to_queue_date VARCHAR DEFAULT '%s'".formatted(LocalDateTime.now().toString()),
                    "ALTER TABLE downloads ADD COLUMN resumable INTEGER DEFAULT 1",
                    "ALTER TABLE queues    ADD COLUMN download_from_top INTEGER DEFAULT 1;",
                    "ALTER TABLE queues    ADD COLUMN has_folder INTEGER DEFAULT 0;",
                    "ALTER TABLE queues    ADD COLUMN simultaneously_download INTEGER DEFAULT 1;",
                    "ALTER TABLE queues    ADD COLUMN speed_limit VARCHAR DEFAULT '0';",
                    "ALTER TABLE queues    ADD COLUMN schedule_id INTEGER DEFAULT NULL REFERENCES schedules(id) ON DELETE CASCADE"
            )
    );

    public static void migrate() {
        try (var con = openConnection()) {
            int version;
            try (var st = con.createStatement();
                 var rs = st.executeQuery("PRAGMA user_version")) {
                version = rs.getInt(1);
            }
            if (version >= MIGRATIONS.size())
                return;

            backupDb();

            var downloadsColumns = new LinkedList<String>();
            try  (var st = con.createStatement();
                  var dmTBInfo = st.executeQuery("PRAGMA table_info(downloads)")) {
                while (dmTBInfo.next()) {
                    downloadsColumns.add(dmTBInfo.getString("name"));
                }
            }

            var queuesColumns = new LinkedList<String>();
            try  (var st = con.createStatement();
                  var dmTBInfo = st.executeQuery("PRAGMA table_info(queues)")) {
                while (dmTBInfo.next()) {
                    queuesColumns.add(dmTBInfo.getString("name"));
                }
            }

            try (var st = con.createStatement()) {
                for (int v = version; v < MIGRATIONS.size(); v++) {
                    outer: for (var sql : MIGRATIONS.get(v)) {
                        // preventing already existed column exception that can happen because of the previous version of BitKip
                        for (var col : downloadsColumns)
                            if (sql.contains(col))
                                continue outer;
                        for (var col : queuesColumns)
                            if (sql.contains(col))
                                continue outer;
                        st.execute(sql);
                    }
                    st.execute("PRAGMA user_version = " + (v + 1));
                }
            } catch (SQLException ignore) {
            }
        } catch (SQLException e) {
            throw new RuntimeException(e);
        }
    }


}
