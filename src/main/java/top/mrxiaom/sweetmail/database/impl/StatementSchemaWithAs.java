package top.mrxiaom.sweetmail.database.impl;

import top.mrxiaom.sweetmail.database.entry.MailWithStatus;
import top.mrxiaom.sweetmail.utils.ListX;

import java.io.IOException;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.List;

import static top.mrxiaom.sweetmail.database.impl.AbstractSQLDatabase.resolveResult;

/**
 * 基于延迟关联 (Deferred Join) + 覆盖索引计数的查询方案，
 * 避免对大字段 MEDIUMBLOB 物化排序，兼容 MySQL 5/8 与 SQLite。
 */
public class StatementSchemaWithAs implements IStatementSchema {
    public static final StatementSchemaWithAs INSTANCE = new StatementSchemaWithAs();
    private StatementSchemaWithAs() {}

    @Override
    public void getOutBox(Connection conn, String tableBox, ListX<MailWithStatus> mailList, String player, int page, int perPage) throws SQLException, IOException {
        int offset = Math.max(0, (page - 1) * perPage);
        try (PreparedStatement ps = conn.prepareStatement(
                "SELECT A.`uuid`, A.`sender`, A.`data`, A.`time` " +
                "FROM (" +
                "  SELECT `uuid`, `time` FROM `" + tableBox + "` " +
                "  WHERE `sender` = ? " +
                "  ORDER BY `time` DESC " +
                "  LIMIT ? OFFSET ?" +
                ") AS P " +
                "INNER JOIN `" + tableBox + "` AS A ON A.`uuid` = P.`uuid` " +
                "ORDER BY P.`time` DESC;"
        )) {
            ps.setString(1, player);
            ps.setInt(2, perPage);
            ps.setInt(3, offset);
            try (ResultSet result = ps.executeQuery()) {
                while (result.next()) {
                    mailList.add(resolveResult(result, true));
                }
            }
        }
        try (PreparedStatement ps = conn.prepareStatement(
                "SELECT COUNT(*) FROM `" + tableBox + "` WHERE `sender` = ?;"
        )) {
            ps.setString(1, player);
            try (ResultSet result = ps.executeQuery()) {
                if (result.next()) {
                    mailList.setMaxCount(result.getInt(1));
                } else {
                    mailList.setMaxCount(0);
                }
            }
        }
    }

    @Override
    public void getInBox(Connection conn, String tableBox, String tableStatus, ListX<MailWithStatus> mailList, boolean unread, String player, int page, int perPage) throws SQLException, IOException {
        int offset = Math.max(0, (page - 1) * perPage);
        String conditions = unread
                ? "B.`receiver` = ? AND (B.`read` = 0 OR B.`used` = 0)"
                : "B.`receiver` = ?";
        try (PreparedStatement ps = conn.prepareStatement(
                "SELECT A.`uuid`, A.`sender`, A.`data`, A.`time`, P.`receiver`, P.`read`, P.`used` " +
                "FROM (" +
                "  SELECT B.`uuid`, B.`receiver`, B.`read`, B.`used`, A2.`time` " +
                "  FROM `" + tableStatus + "` AS B " +
                "  INNER JOIN `" + tableBox + "` AS A2 ON A2.`uuid` = B.`uuid` " +
                "  WHERE " + conditions + " " +
                "  ORDER BY B.`used` ASC, A2.`time` DESC " +
                "  LIMIT ? OFFSET ?" +
                ") AS P " +
                "INNER JOIN `" + tableBox + "` AS A ON A.`uuid` = P.`uuid` " +
                "ORDER BY P.`used` ASC, P.`time` DESC;"
        )) {
            ps.setString(1, player);
            ps.setInt(2, perPage);
            ps.setInt(3, offset);
            try (ResultSet result = ps.executeQuery()) {
                while (result.next()) {
                    mailList.add(resolveResult(result, false));
                }
            }
        }
        String countConditions = unread
                ? "`receiver` = ? AND (`read` = 0 OR `used` = 0)"
                : "`receiver` = ?";
        try (PreparedStatement ps = conn.prepareStatement(
                "SELECT COUNT(*) FROM `" + tableStatus + "` WHERE " + countConditions + ";"
        )) {
            ps.setString(1, player);
            try (ResultSet result = ps.executeQuery()) {
                if (result.next()) {
                    mailList.setMaxCount(result.getInt(1));
                } else {
                    mailList.setMaxCount(0);
                }
            }
        }
    }

    @Override
    public void getInBoxUnused(Connection conn, String tableBox, String tableStatus, List<MailWithStatus> mailList, String player) throws SQLException, IOException {
        getInBoxUnused(conn, tableBox, tableStatus, mailList, player, 0);
    }

    @Override
    public void getInBoxUnused(Connection conn, String tableBox, String tableStatus, List<MailWithStatus> mailList, String player, int limit) throws SQLException, IOException {
        if (limit > 0) {
            try (PreparedStatement ps = conn.prepareStatement(
                    "SELECT A.`uuid`, A.`sender`, A.`data`, A.`time`, P.`receiver`, P.`read`, P.`used` " +
                    "FROM (" +
                    "  SELECT B.`uuid`, B.`receiver`, B.`read`, B.`used`, A2.`time` " +
                    "  FROM `" + tableStatus + "` AS B " +
                    "  INNER JOIN `" + tableBox + "` AS A2 ON A2.`uuid` = B.`uuid` " +
                    "  WHERE B.`receiver` = ? AND B.`used` = 0 " +
                    "  ORDER BY A2.`time` DESC " +
                    "  LIMIT ?" +
                    ") AS P " +
                    "INNER JOIN `" + tableBox + "` AS A ON A.`uuid` = P.`uuid` " +
                    "ORDER BY P.`time` DESC;"
            )) {
                ps.setString(1, player);
                ps.setInt(2, limit);
                try (ResultSet result = ps.executeQuery()) {
                    while (result.next()) {
                        mailList.add(resolveResult(result, false));
                    }
                }
            }
        } else {
            try (PreparedStatement ps = conn.prepareStatement(
                    "SELECT A.`uuid`, A.`sender`, A.`data`, A.`time`, B.`receiver`, B.`read`, B.`used` " +
                    "FROM `" + tableStatus + "` AS B " +
                    "INNER JOIN `" + tableBox + "` AS A ON A.`uuid` = B.`uuid` " +
                    "WHERE B.`receiver` = ? AND B.`used` = 0 " +
                    "ORDER BY A.`time` DESC;"
            )) {
                ps.setString(1, player);
                try (ResultSet result = ps.executeQuery()) {
                    while (result.next()) {
                        mailList.add(resolveResult(result, false));
                    }
                }
            }
        }
    }
}
