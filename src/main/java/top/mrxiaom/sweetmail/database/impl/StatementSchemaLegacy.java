package top.mrxiaom.sweetmail.database.impl;

import top.mrxiaom.sweetmail.database.entry.MailWithStatus;
import top.mrxiaom.sweetmail.utils.ListX;

import java.io.IOException;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.List;

/**
 * 兼容旧版 MySQL 5 的查询方案：直接复用无 CTE 的延迟关联实现。
 */
public class StatementSchemaLegacy implements IStatementSchema {
    public static final StatementSchemaLegacy INSTANCE = new StatementSchemaLegacy();
    private StatementSchemaLegacy() {}

    @Override
    public void getOutBox(Connection conn, String tableBox, ListX<MailWithStatus> mailList, String player, int page, int perPage) throws SQLException, IOException {
        StatementSchemaWithAs.INSTANCE.getOutBox(conn, tableBox, mailList, player, page, perPage);
    }

    @Override
    public void getInBox(Connection conn, String tableBox, String tableStatus, ListX<MailWithStatus> mailList, boolean unread, String player, int page, int perPage) throws SQLException, IOException {
        StatementSchemaWithAs.INSTANCE.getInBox(conn, tableBox, tableStatus, mailList, unread, player, page, perPage);
    }

    @Override
    public void getInBoxUnused(Connection conn, String tableBox, String tableStatus, List<MailWithStatus> mailList, String player) throws SQLException, IOException {
        StatementSchemaWithAs.INSTANCE.getInBoxUnused(conn, tableBox, tableStatus, mailList, player);
    }

    @Override
    public void getInBoxUnused(Connection conn, String tableBox, String tableStatus, List<MailWithStatus> mailList, String player, int limit) throws SQLException, IOException {
        StatementSchemaWithAs.INSTANCE.getInBoxUnused(conn, tableBox, tableStatus, mailList, player, limit);
    }
}
