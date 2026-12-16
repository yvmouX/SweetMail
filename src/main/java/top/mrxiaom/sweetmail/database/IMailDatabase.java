package top.mrxiaom.sweetmail.database;

import org.jetbrains.annotations.NotNull;
import top.mrxiaom.sweetmail.database.entry.DraftLoadResult;
import top.mrxiaom.sweetmail.database.entry.DraftSaveResult;
import top.mrxiaom.sweetmail.database.entry.Mail;
import top.mrxiaom.sweetmail.database.entry.MailCountInfo;
import top.mrxiaom.sweetmail.database.entry.MailWithStatus;
import top.mrxiaom.sweetmail.utils.ListX;

import java.util.List;

public interface IMailDatabase {
    /**
     * 发送邮件
     * @param mail 邮件实例
     */
    void sendMail(Mail mail);

    /**
     * 拉取发件箱
     * @param player 玩家
     * @param page 页码
     * @param perPage 每页数量
     * @return 邮件列表
     */
    ListX<MailWithStatus> getOutBox(String player, int page, int perPage);

    /**
     * 拉取收件箱
     * @param unread true 为未读，false 为全部
     * @param player 玩家名
     * @param page 页码
     * @param perPage 每页数量
     * @return 邮件列表
     */
    ListX<MailWithStatus> getInBox(boolean unread, String player, int page, int perPage);

    List<MailWithStatus> getInBoxUnused(String player);

    default List<MailWithStatus> getInBoxUnused(String player, int limit) {
        return getInBoxUnused(player);
    }

    MailCountInfo getInBoxCount(String player);

    /**
     * 将邮件标记为已读
     * @param uuid 邮件 UUID
     * @param receiver 接收邮件的玩家
     */
    void markRead(String uuid, String receiver);

    /**
     * 全部标为已读
     * @param receiver 接收邮件的玩家
     */
    void markAllRead(String receiver);

    /**
     * 将邮件标记为已接收附件
     * @param uuidList 邮件 UUID 列表
     * @param receiver 接收邮件的玩家
     */
    void markUsed(List<String> uuidList, String receiver);

    /**
     * 原子占位：仅当 used=0 时更新为 used=1, read=1，返回成功占位的 UUID 列表（杜绝跨服/并发重复领取）
     */
    List<String> tryClaimMails(List<String> uuidList, String receiver);

    /**
     * 回滚尚未成功发放至背包的邮件占位状态（将 used 从 1 恢复为 0）
     */
    void rollbackClaimedMails(List<String> uuidList, String receiver);

    /**
     * 按时间阈值分批清理过期历史邮件状态及孤立邮件正文，返回本次清理的状态条数
     * @param claimedCutoffMs 已读且已领邮件的过期截止时间戳（<= 0 表示跳过）
     * @param allCutoffMs 全部邮件（含未领）的过期截止时间戳（<= 0 表示跳过）
     * @param batchSize 单轮最大清理条数
     */
    int cleanupOldMails(long claimedCutoffMs, long allCutoffMs, int batchSize);

    /**
     * 彻底删除邮件
     * @param uuid 邮件 UUID
     */
    void deleteMail(String uuid);

    /**
     * 读取玩家草稿记录
     * @param player 玩家标识
     * @return 草稿读取结果
     */
    @NotNull
    DraftLoadResult loadDraft(String player);

    /**
     * 保存玩家草稿记录（乐观锁版本号校验）
     * @param player 玩家标识
     * @param data 序列化草稿内容
     * @param expectedVersion 期望版本号，小于 0 表示首次插入
     * @param updatedAt 更新时间戳（毫秒）
     * @return 保存结果
     */
    @NotNull
    DraftSaveResult saveDraft(String player, String data, long expectedVersion, long updatedAt);
}
