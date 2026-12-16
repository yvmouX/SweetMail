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
