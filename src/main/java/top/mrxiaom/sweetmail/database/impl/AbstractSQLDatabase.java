package top.mrxiaom.sweetmail.database.impl;

import org.bukkit.Bukkit;
import org.bukkit.command.ConsoleCommandSender;
import org.jetbrains.annotations.NotNull;
import top.mrxiaom.sweetmail.SweetMail;
import top.mrxiaom.sweetmail.database.IMailDatabaseReloadable;
import top.mrxiaom.sweetmail.database.entry.DraftLoadResult;
import top.mrxiaom.sweetmail.database.entry.DraftRecord;
import top.mrxiaom.sweetmail.database.entry.DraftSaveResult;
import top.mrxiaom.sweetmail.database.entry.Mail;
import top.mrxiaom.sweetmail.database.entry.MailCountInfo;
import top.mrxiaom.sweetmail.database.entry.MailWithStatus;
import top.mrxiaom.sweetmail.utils.ListX;
import top.mrxiaom.sweetmail.utils.Util;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.sql.*;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

import static top.mrxiaom.sweetmail.func.AbstractPluginHolder.t;

public abstract class AbstractSQLDatabase implements IMailDatabaseReloadable {
    protected String TABLE_BOX, TABLE_STATUS, TABLE_DRAFT;
    protected final SweetMail plugin = SweetMail.getInstance();

    protected abstract Connection getConnection() throws SQLException;
    protected abstract IStatementSchema schema();

    protected static String checkDriver(String driver) {
        return Util.isPresent(driver) ? driver : null;
    }

    protected void createTables() {
        try (Connection conn = getConnection()) {
            try (PreparedStatement ps = conn.prepareStatement(
                    "CREATE TABLE if NOT EXISTS `" + TABLE_BOX + "`(" +
                            "`uuid` VARCHAR(32) PRIMARY KEY," +
                            "`sender` VARCHAR(32)," +
                            "`data` MEDIUMBLOB," +
                            "`time` TIMESTAMP" +
                    ");")) {
                ps.execute();
            }
            try (PreparedStatement ps = conn.prepareStatement(
                    "CREATE TABLE if NOT EXISTS `" + TABLE_STATUS + "`(" +
                            "`uuid` VARCHAR(32)," +
                            "`receiver` VARCHAR(32)," +
                            "`read` TINYINT(1) DEFAULT 0," +
                            "`used` TINYINT(1) DEFAULT 0," +
                            "PRIMARY KEY(`uuid`, `receiver`)" +
                    ");")) {
                ps.execute();
            }
            try (PreparedStatement ps = conn.prepareStatement(
                    "CREATE TABLE if NOT EXISTS `" + TABLE_DRAFT + "`(" +
                            "`player` VARCHAR(64) PRIMARY KEY," +
                            "`data` MEDIUMBLOB," +
                            "`version` BIGINT NOT NULL DEFAULT 0," +
                            "`updated_at` BIGINT NOT NULL DEFAULT 0" +
                    ");")) {
                ps.execute();
            }
            // 为高频查询字段自动创建二级索引，避免收件箱/发件箱/未读计数及清理任务全表扫描
            ensureIndex(conn, TABLE_STATUS, "idx_" + TABLE_STATUS + "_rcv_ur", "`receiver`, `used`, `read`, `uuid`");
            ensureIndex(conn, TABLE_BOX, "idx_" + TABLE_BOX + "_snd_t", "`sender`, `time`");
            ensureIndex(conn, TABLE_BOX, "idx_" + TABLE_BOX + "_t", "`time`");
        } catch (SQLException e) {
            handleException(e);
        }
    }

    private void ensureIndex(Connection conn, String tableName, String indexName, String columnsSql) {
        try {
            if (hasIndex(conn, tableName, indexName)) {
                return;
            }
            try (PreparedStatement ps = conn.prepareStatement(
                    "CREATE INDEX `" + indexName + "` ON `" + tableName + "`(" + columnsSql + ");"
            )) {
                ps.execute();
            }
            plugin.info("已为数据表 " + tableName + " 创建索引 " + indexName);
        } catch (SQLException e) {
            String msg = e.getMessage();
            String lower = msg == null ? "" : msg.toLowerCase(Locale.ROOT);
            if (e.getErrorCode() == 1061 || lower.contains("already exists") || lower.contains("duplicate key name")) {
                return;
            }
            handleException(e);
        }
    }

    private boolean hasIndex(Connection conn, String tableName, String indexName) throws SQLException {
        DatabaseMetaData meta = conn.getMetaData();
        try (ResultSet rs = meta.getIndexInfo(conn.getCatalog(), null, tableName, false, false)) {
            while (rs.next()) {
                String existing = rs.getString("INDEX_NAME");
                if (existing != null && existing.equalsIgnoreCase(indexName)) {
                    return true;
                }
            }
        }
        return false;
    }

    protected abstract String insertStatusSentence(boolean attachments);

    protected abstract String insertDraftIgnoreSentence();

    protected static String normalizeDraftKey(String player) {
        return player.toLowerCase(Locale.ROOT);
    }

    protected static String readBlobUtf8(ResultSet result, String column) throws IOException, SQLException {
        try (InputStream in = result.getBinaryStream(column)) {
            if (in == null) return "";
            try (ByteArrayOutputStream out = new ByteArrayOutputStream()) {
                byte[] buffer = new byte[1024 * 10];
                int len;
                while ((len = in.read(buffer)) != -1) {
                    out.write(buffer, 0, len);
                }
                return new String(out.toByteArray(), StandardCharsets.UTF_8);
            }
        }
    }

    @Override
    public void sendMail(Mail mail) {
        plugin.getScheduler().runTaskAsync(() -> {
            boolean success = false;
            try (Connection conn = getConnection()) {
                try (PreparedStatement ps = conn.prepareStatement(
                        "INSERT INTO `" + TABLE_BOX + "`(`uuid`,`sender`,`data`,`time`) VALUES(?, ?, ?, ?);"
                )) {
                    ps.setString(1, mail.uuid);
                    ps.setString(2, mail.sender);
                    byte[] bytes = mail.serialize().getBytes(StandardCharsets.UTF_8);
                    ps.setBytes(3, bytes);
                    ps.setTimestamp(4, Timestamp.valueOf(LocalDateTime.now()));
                    ps.execute();
                }
                try (PreparedStatement ps = conn.prepareStatement(insertStatusSentence(!mail.attachments.isEmpty()))) {
                    int batchCount = 0;
                    for (String receiver : new HashSet<>(mail.receivers)) {
                        ps.setString(1, mail.uuid);
                        ps.setString(2, receiver);
                        ps.addBatch();
                        if (++batchCount % 1000 == 0) {
                            ps.executeBatch();
                        }
                    }
                    if (batchCount % 1000 != 0) {
                        ps.executeBatch();
                    }
                }
                success = true;
            } catch (SQLException e) {
                handleException(e);
            }
            if (success) {
                mail.noticeSent();
            }
        });
    }

    @Override
    public ListX<MailWithStatus> getOutBox(String player, int page, int perPage) {
        ListX<MailWithStatus> mailList = new ListX<>();
        try (Connection conn = getConnection()) {
            schema().getOutBox(conn, TABLE_BOX, mailList, player, page, perPage);
        } catch (SQLException | IOException e) {
            handleException(e);
        }
        return mailList;
    }

    @Override
    public ListX<MailWithStatus> getInBox(boolean unread, String player, int page, int perPage) {
        ListX<MailWithStatus> mailList = new ListX<>();
        try (Connection conn = getConnection()) {
            schema().getInBox(conn, TABLE_BOX, TABLE_STATUS, mailList, unread, player, page, perPage);
        } catch (SQLException | IOException e) {
            handleException(e);
        }
        return mailList;
    }

    @Override
    public List<MailWithStatus> getInBoxUnused(String player) {
        return getInBoxUnused(player, 0);
    }

    @Override
    public List<MailWithStatus> getInBoxUnused(String player, int limit) {
        List<MailWithStatus> mailList = new ArrayList<>();
        try (Connection conn = getConnection()) {
            schema().getInBoxUnused(conn, TABLE_BOX, TABLE_STATUS, mailList, player, limit);
        } catch (SQLException | IOException e) {
            handleException(e);
        }
        return mailList;
    }

    @Override
    public MailCountInfo getInBoxCount(String player) {
        try (Connection conn = getConnection();
             PreparedStatement ps = conn.prepareStatement(
                     "SELECT " +
                     "  COUNT(*), " +
                     "  COALESCE(SUM(CASE WHEN `read` = 0 OR `used` = 0 THEN 1 ELSE 0 END), 0), " +
                     "  COALESCE(SUM(CASE WHEN `used` = 1 THEN 1 ELSE 0 END), 0) " +
                     "FROM `" + TABLE_STATUS + "` WHERE `receiver` = ?;"
             )) {
            ps.setString(1, player);
            try (ResultSet result = ps.executeQuery()) {
                if (result.next()) {
                    int totalCount = result.getInt(1);
                    int unreadCount = result.getInt(2);
                    int usedCount = result.getInt(3);
                    return new MailCountInfo(unreadCount, usedCount, totalCount);
                }
            }
        } catch (SQLException e) {
            handleException(e);
        }
        return MailCountInfo.ZERO;
    }

    public static MailWithStatus resolveResult(ResultSet result, boolean outbox) throws IOException, SQLException {
        String dataJson;
        try (InputStream in = result.getBinaryStream("data")) {
            try (ByteArrayOutputStream out = new ByteArrayOutputStream()) {
                byte[] buffer = new byte[1024 * 10];
                int len;
                while ((len = in.read(buffer)) != -1) {
                    out.write(buffer, 0, len);
                }
                dataJson = new String(out.toByteArray(), StandardCharsets.UTF_8);
            }
        }
        LocalDateTime time = result.getTimestamp("time").toLocalDateTime();
        boolean read = outbox || result.getInt("read") == 1;
        boolean used = outbox || result.getInt("used") == 1;
        return Mail.deserialize(dataJson, time, read, used);
    }

    @Override
    public void markRead(String uuid, String receiver) {
        try (Connection conn = getConnection()) {
            try (PreparedStatement ps = conn.prepareStatement("UPDATE `" + TABLE_STATUS + "` " +
                    "SET `read` = 1 " +
                    "WHERE `uuid` = ? AND `receiver` = ?;")) {
                ps.setString(1, uuid);
                ps.setString(2, receiver);
                ps.execute();
            }
        } catch (SQLException e) {
            handleException(e);
        }
    }

    @Override
    public void markAllRead(String receiver) {
        try (Connection conn = getConnection()) {
            try (PreparedStatement ps = conn.prepareStatement("UPDATE `" + TABLE_STATUS + "` " +
                    "SET `read` = 1 " +
                    "WHERE `receiver` = ? AND `read` = 0;")) {
                ps.setString(1, receiver);
                ps.execute();
            }
        } catch (SQLException e) {
            handleException(e);
        }
    }

    @Override
    public void markUsed(List<String> uuidList, String receiver) {
        if (uuidList == null || uuidList.isEmpty()) return;
        try (Connection conn = getConnection()) {
            try (PreparedStatement ps = conn.prepareStatement("UPDATE `" + TABLE_STATUS + "` " +
                    "SET `used` = 1, `read` = 1 " +
                    "WHERE `uuid` = ? AND `receiver` = ?;")) {
                for (String uuid : uuidList) {
                    ps.setString(1, uuid);
                    ps.setString(2, receiver);
                    ps.addBatch();
                }
                ps.executeBatch();
            }
        } catch (SQLException e) {
            handleException(e);
        }
    }

    @Override
    public List<String> tryClaimMails(List<String> uuidList, String receiver) {
        List<String> claimed = new ArrayList<>();
        if (uuidList == null || uuidList.isEmpty() || receiver == null || receiver.isEmpty()) {
            return claimed;
        }
        try (Connection conn = getConnection();
             PreparedStatement ps = conn.prepareStatement(
                     "UPDATE `" + TABLE_STATUS + "` " +
                     "SET `used` = 1, `read` = 1 " +
                     "WHERE `uuid` = ? AND `receiver` = ? AND `used` = 0;"
             )) {
            for (String uuid : uuidList) {
                ps.setString(1, uuid);
                ps.setString(2, receiver);
                if (ps.executeUpdate() > 0) {
                    claimed.add(uuid);
                }
            }
        } catch (SQLException e) {
            handleException(e);
        }
        return claimed;
    }

    @Override
    public void rollbackClaimedMails(List<String> uuidList, String receiver) {
        if (uuidList == null || uuidList.isEmpty() || receiver == null || receiver.isEmpty()) return;
        try (Connection conn = getConnection();
             PreparedStatement ps = conn.prepareStatement(
                     "UPDATE `" + TABLE_STATUS + "` " +
                     "SET `used` = 0 " +
                     "WHERE `uuid` = ? AND `receiver` = ? AND `used` = 1;"
             )) {
            for (String uuid : uuidList) {
                ps.setString(1, uuid);
                ps.setString(2, receiver);
                ps.addBatch();
            }
            ps.executeBatch();
        } catch (SQLException e) {
            handleException(e);
        }
    }

    @Override
    public int cleanupOldMails(long claimedCutoffMs, long allCutoffMs, int batchSize) {
        if (batchSize <= 0 || (claimedCutoffMs <= 0L && allCutoffMs <= 0L)) {
            return 0;
        }
        int deletedStatuses = 0;
        Set<String> candidateUuids = new LinkedHashSet<>();
        try (Connection conn = getConnection()) {
            int remaining = batchSize;
            if (claimedCutoffMs > 0L && remaining > 0) {
                int removed = deleteExpiredStatuses(conn, claimedCutoffMs, true, remaining, candidateUuids);
                deletedStatuses += removed;
                remaining -= removed;
            }
            if (allCutoffMs > 0L && remaining > 0) {
                int removed = deleteExpiredStatuses(conn, allCutoffMs, false, remaining, candidateUuids);
                deletedStatuses += removed;
            }
            long orphanCutoff = Math.max(claimedCutoffMs, allCutoffMs);
            if (!candidateUuids.isEmpty() || orphanCutoff > 0L) {
                deleteOrphanBoxes(conn, candidateUuids, orphanCutoff, batchSize);
            }
        } catch (SQLException e) {
            handleException(e);
        }
        return deletedStatuses;
    }

    private int deleteExpiredStatuses(Connection conn, long cutoffMs, boolean onlyClaimed, int limit, Set<String> candidateUuids) throws SQLException {
        List<String[]> pairs = new ArrayList<>();
        String sql = "SELECT S.`uuid`, S.`receiver` " +
                "FROM `" + TABLE_BOX + "` AS B " +
                "INNER JOIN `" + TABLE_STATUS + "` AS S ON S.`uuid` = B.`uuid` " +
                "WHERE B.`time` < ?" + (onlyClaimed ? " AND S.`read` = 1 AND S.`used` = 1" : "") + " " +
                "LIMIT ?;";
        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setTimestamp(1, new Timestamp(cutoffMs));
            ps.setInt(2, limit);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    String uuid = rs.getString(1);
                    String receiver = rs.getString(2);
                    pairs.add(new String[]{uuid, receiver});
                    candidateUuids.add(uuid);
                }
            }
        }
        if (pairs.isEmpty()) {
            return 0;
        }
        try (PreparedStatement ps = conn.prepareStatement(
                "DELETE FROM `" + TABLE_STATUS + "` WHERE `uuid` = ? AND `receiver` = ?;"
        )) {
            for (String[] pair : pairs) {
                ps.setString(1, pair[0]);
                ps.setString(2, pair[1]);
                ps.addBatch();
            }
            ps.executeBatch();
        }
        return pairs.size();
    }

    private void deleteOrphanBoxes(Connection conn, Set<String> candidateUuids, long cutoffMs, int limit) throws SQLException {
        Set<String> orphans = new LinkedHashSet<>();
        if (!candidateUuids.isEmpty()) {
            try (PreparedStatement ps = conn.prepareStatement(
                    "SELECT 1 FROM `" + TABLE_STATUS + "` WHERE `uuid` = ? LIMIT 1;"
            )) {
                for (String uuid : candidateUuids) {
                    ps.setString(1, uuid);
                    try (ResultSet rs = ps.executeQuery()) {
                        if (!rs.next()) {
                            orphans.add(uuid);
                        }
                    }
                }
            }
        }
        if (orphans.size() < limit && cutoffMs > 0L) {
            try (PreparedStatement ps = conn.prepareStatement(
                    "SELECT B.`uuid` FROM `" + TABLE_BOX + "` AS B " +
                    "LEFT JOIN `" + TABLE_STATUS + "` AS S ON S.`uuid` = B.`uuid` " +
                    "WHERE B.`time` < ? AND S.`uuid` IS NULL " +
                    "LIMIT ?;"
            )) {
                ps.setTimestamp(1, new Timestamp(cutoffMs));
                ps.setInt(2, limit - orphans.size());
                try (ResultSet rs = ps.executeQuery()) {
                    while (rs.next()) {
                        orphans.add(rs.getString(1));
                    }
                }
            }
        }
        if (orphans.isEmpty()) {
            return;
        }
        try (PreparedStatement ps = conn.prepareStatement(
                "DELETE FROM `" + TABLE_BOX + "` WHERE `uuid` = ?;"
        )) {
            for (String uuid : orphans) {
                ps.setString(1, uuid);
                ps.addBatch();
            }
            ps.executeBatch();
        }
    }

    @Override
    public void deleteMail(String uuid) {
        try (Connection conn = getConnection()) {
            try (PreparedStatement ps = conn.prepareStatement(
                    "DELETE FROM `" + TABLE_BOX + "` WHERE `uuid`=?;"
            )) {
                ps.setString(1, uuid);
                ps.execute();
            }
            try (PreparedStatement ps = conn.prepareStatement(
                    "DELETE FROM `" + TABLE_STATUS + "` WHERE `uuid`=?;"
            )) {
                ps.setString(1, uuid);
                ps.execute();
            }
        } catch (SQLException e) {
            handleException(e);
        }
    }

    @Override
    public @NotNull DraftLoadResult loadDraft(String player) {
        if (player == null || player.isEmpty()) {
            return DraftLoadResult.notFound();
        }
        String key = normalizeDraftKey(player);
        try (Connection conn = getConnection();
             PreparedStatement ps = conn.prepareStatement(
                     "SELECT `data`, `version`, `updated_at` FROM `" + TABLE_DRAFT + "` WHERE `player` = ?;"
             )) {
            ps.setString(1, key);
            try (ResultSet rs = ps.executeQuery()) {
                if (!rs.next()) {
                    return DraftLoadResult.notFound();
                }
                String data = readBlobUtf8(rs, "data");
                long version = rs.getLong("version");
                long updatedAt = rs.getLong("updated_at");
                return DraftLoadResult.found(new DraftRecord(key, data, version, updatedAt));
            }
        } catch (SQLException | IOException e) {
            handleException(e);
            return DraftLoadResult.error();
        }
    }

    @Override
    public @NotNull DraftSaveResult saveDraft(String player, String data, long expectedVersion, long updatedAt) {
        if (player == null || player.isEmpty()) {
            return DraftSaveResult.error();
        }
        String key = normalizeDraftKey(player);
        byte[] bytes = (data == null ? "" : data).getBytes(StandardCharsets.UTF_8);
        try (Connection conn = getConnection()) {
            if (expectedVersion < 0L) {
                try (PreparedStatement ps = conn.prepareStatement(insertDraftIgnoreSentence())) {
                    ps.setString(1, key);
                    ps.setBytes(2, bytes);
                    ps.setLong(3, updatedAt);
                    int affected = ps.executeUpdate();
                    return affected > 0 ? DraftSaveResult.success(1L) : DraftSaveResult.conflict();
                }
            } else {
                long nextVersion = expectedVersion + 1L;
                try (PreparedStatement ps = conn.prepareStatement(
                        "UPDATE `" + TABLE_DRAFT + "` SET `data` = ?, `version` = ?, `updated_at` = ? WHERE `player` = ? AND `version` = ?;"
                )) {
                    ps.setBytes(1, bytes);
                    ps.setLong(2, nextVersion);
                    ps.setLong(3, updatedAt);
                    ps.setString(4, key);
                    ps.setLong(5, expectedVersion);
                    int affected = ps.executeUpdate();
                    return affected > 0 ? DraftSaveResult.success(nextVersion) : DraftSaveResult.conflict();
                }
            }
        } catch (SQLException e) {
            handleException(e);
            return DraftSaveResult.error();
        }
    }

    public void handleException(Exception e) {
        String message = e.getMessage();
        if (e instanceof SQLException && message.contains("[SQLITE_ERROR]") && message.contains("near ")) {
            ConsoleCommandSender sender = Bukkit.getConsoleSender();
            t(sender, "&7[&d&lSweetMail&7]&c " + message);
            t(sender, "&7[&d&lSweetMail&7]&e 服务器自带的 SQLite JDBC 版本过低，不支持执行插件需要的查询语句。");
            t(sender, "&7[&d&lSweetMail&7]&e 这个问题通常只会在低版本服务端（如 1.8）出现。");
            t(sender, "&7[&d&lSweetMail&7]&e 请从以下链接下载新版本，替换掉服务端默认的 SQLite JDBC");
            t(sender, "&7[&d&lSweetMail&7]&b https://mirrors.huaweicloud.com/repository/maven/org/xerial/sqlite-jdbc/3.49.0.0/sqlite-jdbc-3.49.0.0.jar");
            t(sender, "&7[&d&lSweetMail&7]&e 如果不会操作，请使用 MySQL 代替");
        } else {
            plugin.warn("执行数据库语句时出现异常", e);
        }
    }
}
