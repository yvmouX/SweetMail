package top.mrxiaom.sweetmail.config.gui;

import com.google.common.collect.Lists;
import de.tr7zw.changeme.nbtapi.NBT;
import org.bukkit.OfflinePlayer;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.MemoryConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.event.inventory.ClickType;
import org.bukkit.event.inventory.InventoryAction;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryType;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryView;
import org.bukkit.inventory.ItemStack;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;
import top.mrxiaom.sweetmail.Messages;
import top.mrxiaom.sweetmail.SweetMail;
import top.mrxiaom.sweetmail.attachments.IAttachment;
import top.mrxiaom.sweetmail.config.AbstractMenuConfig;
import top.mrxiaom.sweetmail.config.gui.entry.IconSlot;
import top.mrxiaom.sweetmail.database.entry.Mail;
import top.mrxiaom.sweetmail.database.entry.MailWithStatus;
import top.mrxiaom.sweetmail.depend.PAPI;
import top.mrxiaom.sweetmail.func.AbstractPluginHolder;
import top.mrxiaom.sweetmail.gui.IGui;
import top.mrxiaom.sweetmail.utils.InventorySpaceUtil;
import top.mrxiaom.sweetmail.utils.ItemStackUtil;
import top.mrxiaom.sweetmail.utils.ListX;
import top.mrxiaom.sweetmail.utils.Pair;
import top.mrxiaom.sweetmail.utils.Util;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static top.mrxiaom.sweetmail.config.gui.entry.IconSlot.loadSlot;
import static top.mrxiaom.sweetmail.utils.Pair.replace;

public class MenuInBoxConfig extends AbstractMenuConfig<MenuInBoxConfig.Gui> {
    String titleAll, titleAllOther, titleUnread, titleUnreadOther;
    Icon iconAll;
    Icon iconUnread;
    Icon iconOut;
    Icon iconPrevPage;
    Icon iconNextPage;
    Icon iconGetAll;
    String iconGetAllRedirect;
    IconSlot iconSlot;
    int slotsCount;
    int claimAllBatchLimit = 100;
    int claimAllSummaryThreshold = 5;
    public MenuInBoxConfig(SweetMail plugin) {
        super(plugin, "menus/inbox.yml");
    }

    public int getSlotsCount() {
        return slotsCount;
    }

    @Override
    public void reloadConfig(MemoryConfiguration cfg) {
        super.reloadConfig(cfg);
        claimAllBatchLimit = cfg.getInt("inbox.claim-all-batch-limit", 100);
        claimAllSummaryThreshold = cfg.getInt("inbox.claim-all-summary-threshold", 5);

        titleAll = config.getString("title-all", "&0收件箱 全部 ( %page%/%max_page% 页)");
        titleAllOther = config.getString("title-all-other", "&0%target% 的收件箱 全部 ( %page%/%max_page% 页)");
        titleUnread = config.getString("title-unread", "&0收件箱 未读 ( %page%/%max_page% 页)");
        titleUnreadOther = config.getString("title-unread-other", "&0%target% 的收件箱 未读 ( %page%/%max_page% 页)");
        slotsCount = 0;
        for (char c : inventory) {
            if (c == '格') slotsCount++;
        }
    }

    @Override
    protected String getTitleText(Gui gui, Player player) {
        boolean other = !gui.target.equals(player.getName());
        String title = gui.unread
                ? (other ? titleUnreadOther : titleUnread)
                : (other ? titleAllOther : titleAll);
        int maxPage = gui.inBox.getMaxPage(getSlotsCount());
        return PAPI.setPlaceholders(player, replace(
                title,
                Pair.of("%target%", gui.target),
                Pair.of("%page%", gui.page),
                Pair.of("%max_page%", maxPage > 0 ? maxPage : "?")
        ));
    }

    @Override
    protected void clearMainIcons() {
        iconAll = iconUnread = iconPrevPage = iconNextPage = iconGetAll = null;
        iconGetAllRedirect = null;
    }

    @Override
    protected boolean loadMainIcon(ConfigurationSection section, String key, Icon loadedIcon) {
        switch (key) {
            case "全":
                iconAll = loadedIcon;
                return true;
            case "读":
                iconUnread = loadedIcon;
                return true;
            case "发":
                iconOut = loadedIcon;
                return true;
            case "上":
                iconPrevPage = loadedIcon;
                return true;
            case "下":
                iconNextPage = loadedIcon;
                return true;
            case "领":
                iconGetAll = loadedIcon;
                iconGetAllRedirect = section.getString(key + ".redirect");
                return true;
            case "格":
                iconSlot = loadSlot(section, key, loadedIcon);
                return true;
        }
        return false;
    }


    @Override
    protected ItemStack tryApplyMainIcon(Gui gui, String key, Player target, int iconIndex) {
        switch (key) {
            case "全":
                return iconAll.generateIcon(gui, target);
            case "读":
                return iconUnread.generateIcon(gui, target);
            case "发":
                return iconOut.generateIcon(gui, target);
            case "上":
                return iconPrevPage.generateIcon(gui, target);
            case "下":
                return iconNextPage.generateIcon(gui, target);
            case "领":
                String targetKey = plugin.getPlayerKey(target);
                if (plugin.getMailDatabase().hasUnUsed(targetKey)) {
                    return iconGetAll.generateIcon(gui, target);
                } else {
                    Icon icon = otherIcon.get(iconGetAllRedirect);
                    if (icon != null) {
                        return icon.generateIcon(gui, target);
                    }
                }
                break;
            case "格":
                ListX<MailWithStatus> inBox = gui.getInBox();
                if (iconIndex >= 0 && iconIndex < inBox.size()) {
                    MailWithStatus mail = inBox.get(iconIndex);
                    ItemStack icon = ItemStackUtil.resolveBundle(target, iconSlot.resolveBaseIcon(gui.getPlayer(), mail), mail.attachments);
                    String sender = mail.senderDisplay.trim().isEmpty()
                            ? Util.getPlayerName(mail.sender) : mail.senderDisplay;
                    String receiver = mail.receivers.size() == 1
                            ? Util.getPlayerName(mail.receivers.get(0))
                            : iconSlot.getReceiverAndSoOnMessage()
                            .replace("%player%", gui.getTarget())
                            .replace("%count%", String.valueOf(mail.receivers.size()));
                    ItemStack item = iconSlot.generateIcon(target, mail, icon,
                            Pair.of("%title%", mail.title),
                            Pair.of("%sender%", sender),
                            Pair.of("%pages%", String.valueOf(mail.content.size())),
                            Pair.of("%count%", String.join("", mail.content).length()),
                            Pair.of("%receiver%", receiver),
                            Pair.of("%receiver%", mail),
                            Pair.of("%time%", plugin.text().toString(mail.time))
                    );
                    NBT.modify(item, nbt -> {
                        nbt.setBoolean("SWEETMAIL_LEAK", true);
                    });
                    return item;
                } else {
                    Icon icon = otherIcon.get(iconSlot.getRedirect());
                    if (icon != null) {
                        return icon.generateIcon(gui, target);
                    }
                }
                break;
        }
        return null;
    }

    public static MenuInBoxConfig inst() {
        return instanceOf(MenuInBoxConfig.class);
    }

    public class Gui extends AbstractPluginHolder implements IGui {
        private final Player player;
        @NotNull
        private final String target;
        private boolean unread;
        private Inventory created;
        private int page = 1;
        ListX<MailWithStatus> inBox;
        private boolean refreshPlaceholdersCacheAfterClose = false;
        private boolean loading = false;
        public Gui(SweetMail plugin, Player player, @NotNull String target, boolean unread) {
            super(plugin);
            this.player = player;
            this.target = target;
            this.unread = unread;
        }

        @NotNull
        public String getTarget() {
            return target;
        }

        public ListX<MailWithStatus> getInBox() {
            return inBox;
        }

        public void refreshInbox() {
            String targetKey;
            if (plugin.isOnlineMode()) {
                OfflinePlayer offline = Util.getOfflinePlayer(target).orElse(null);
                targetKey = plugin.getPlayerKey(offline);
            } else {
                targetKey = target;
            }
            inBox = targetKey != null
                    ? plugin.getMailDatabase().getInBox(unread, targetKey, page, getSlotsCount())
                    : new ListX<>(-1);
        }

        public void refreshInboxAndInv() {
            refreshInbox();
            applyIcons(this, created, player);
            Util.updateInventory(player);
        }

        @Override
        public void open() {
            loading = true;
            // 异步调用数据库，完成后再打开菜单
            refreshInboxAsync(() -> plugin.getGuiManager().openGui(this));
        }

        public void refreshInboxAsync() {
            refreshInboxAsync(null);
        }
        public void refreshInboxAsync(@Nullable Runnable post) {
            loading = true;
            plugin.getScheduler().runTaskAsync(() -> refreshInboxImpl(post));
        }

        private void refreshInboxImpl(@Nullable Runnable post) {
            loading = true;
            String targetKey;
            if (plugin.isOnlineMode()) {
                OfflinePlayer offline = Util.getOfflinePlayer(target).orElse(null);
                targetKey = plugin.getPlayerKey(offline);
            } else {
                targetKey = target;
            }
            inBox = targetKey != null
                    ? plugin.getMailDatabase().getInBox(unread, targetKey, page, getSlotsCount())
                    : new ListX<>(-1);
            plugin.getScheduler().runAtEntity(player, p -> {
                if (created != null && p.isOnline()) {
                    created.clear();
                    applyIcons(this, created, p);
                    Util.updateInventory(p);
                }
                loading = false;
                if (post != null) {
                    post.run();
                }
            });
        }

        @Override
        public Player getPlayer() {
            return player;
        }

        @Override
        public Inventory newInventory() {
            created = createInventory(this, player);
            applyIcons(this, created, player);
            return created;
        }

        @NotNull
        @Override
        public Inventory getInventory() {
            return created;
        }

        @Override
        public void onClick(InventoryAction action, ClickType click, InventoryType.SlotType slotType, int slot, ItemStack currentItem, ItemStack cursor, InventoryView view, InventoryClickEvent event) {
            event.setCancelled(true);
            if (loading) return;
            Character c = getSlotKey(slot);
            if (c != null) switch (String.valueOf(c)) {
                case "全": {
                    if (!click.isShiftClick() && click.isLeftClick()) {
                        if (!unread) return;
                        unread = false;
                        loading = true;
                        open();
                    }
                    return;
                }
                case "读": {
                    if (!click.isShiftClick()) {
                        if (click.isLeftClick()) {
                            if (unread) return;
                            unread = true;
                            loading = true;
                            open();
                            return;
                        }
                        if (click.isRightClick()) {
                            loading = true;
                            String targetKey;
                            if (plugin.isOnlineMode()) {
                                OfflinePlayer offline = Util.getOfflinePlayer(target).orElse(null);
                                targetKey = plugin.getPlayerKey(offline);
                            } else {
                                targetKey = target;
                            }
                            refreshPlaceholdersCacheAfterClose = true;
                            plugin.getScheduler().runTaskAsync(() -> {
                                plugin.getMailDatabase().markAllRead(targetKey);
                                plugin.getScheduler().runAtEntity(player, p -> {
                                    if (p.isOnline()) {
                                        t(p, plugin.prefix() + Messages.InBox.read_all.str());
                                        open();
                                    } else {
                                        loading = false;
                                    }
                                });
                            });
                            return;
                        }
                    }
                    return;
                }
                case "发": {
                    if (!click.isShiftClick() && click.isLeftClick()) {
                        loading = true;
                        MenuOutBoxConfig.inst()
                                .new Gui(plugin, player, target)
                                .open();
                    }
                    return;
                }
                case "上": {
                    if (!click.isShiftClick() && click.isLeftClick()) {
                        if (page <= 1) return;
                        loading = true;
                        page--;
                        open();
                    }
                    return;
                }
                case "下": {
                    if (!click.isShiftClick() && click.isLeftClick()) {
                        int maxPage = inBox.getMaxPage(getSlotsCount());
                        if (maxPage > 0 && page >= maxPage) return;
                        loading = true;
                        page++;
                        open();
                    }
                    return;
                }
                case "领": {
                    if (!click.isShiftClick() && click.isLeftClick()) {
                        if (!player.getName().equals(target)) return; // 不可代领
                        if (inBox.isEmpty()) return;
                        loading = true;
                        int batchLimit = claimAllBatchLimit;
                        int summaryThreshold = claimAllSummaryThreshold;
                        plugin.getScheduler().runTaskAsync(() -> {
                            String targetKey;
                            if (plugin.isOnlineMode()) {
                                OfflinePlayer offline = Util.getOfflinePlayer(target).orElse(null);
                                targetKey = plugin.getPlayerKey(offline);
                            } else {
                                targetKey = target;
                            }
                            int fetchLimit = batchLimit > 0 ? batchLimit + 1 : 0;
                            List<MailWithStatus> rawUnused = plugin.getMailDatabase().getInBoxUnused(targetKey, fetchLimit);
                            if (rawUnused.isEmpty()) {
                                plugin.getScheduler().runAtEntity(player, p -> loading = false);
                                return;
                            }
                            boolean hasMoreBatch = batchLimit > 0 && rawUnused.size() > batchLimit;
                            List<MailWithStatus> batch = hasMoreBatch
                                    ? new ArrayList<>(rawUnused.subList(0, batchLimit))
                                    : rawUnused;

                            // 第一步：在玩家实体线程按 36 格背包快照精确预筛可装下的邮件，避免先占位再大量回滚
                            plugin.getScheduler().runAtEntity(player, p -> {
                                if (!p.isOnline()) {
                                    loading = false;
                                    return;
                                }
                                InventorySpaceUtil.InventorySnapshot simulator = InventorySpaceUtil.snapshot(p.getInventory());
                                List<String> outdatedUuids = new ArrayList<>();
                                Map<String, MailWithStatus> candidateMap = new LinkedHashMap<>();
                                int preSkipped = 0;
                                for (MailWithStatus mail : batch) {
                                    if (mail.used) continue;
                                    if (mail.isOutdated()) {
                                        outdatedUuids.add(mail.uuid);
                                        continue;
                                    }
                                    List<ItemStack> itemAttachments = InventorySpaceUtil.extractItemAttachments(mail.attachments, true);
                                    if (simulator.tryAddAll(itemAttachments)) {
                                        candidateMap.put(mail.uuid, mail);
                                    } else {
                                        preSkipped++;
                                    }
                                }
                                if (outdatedUuids.isEmpty() && candidateMap.isEmpty()) {
                                    if (preSkipped > 0) {
                                        t(p, plugin.prefix() + Messages.InBox.inventory_full_all.str(
                                                Pair.of("%skipped%", preSkipped)
                                        ));
                                    }
                                    loading = false;
                                    return;
                                }

                                final int skippedBeforeClaim = preSkipped;
                                // 第二步：在异步线程通过数据库原子占位 (WHERE used = 0)，彻底杜绝跨服/并发重复领取
                                plugin.getScheduler().runTaskAsync(() -> {
                                    if (!outdatedUuids.isEmpty()) {
                                        plugin.getMailDatabase().markUsed(outdatedUuids, targetKey);
                                    }
                                    List<String> claimedUuids = candidateMap.isEmpty()
                                            ? Collections.emptyList()
                                            : plugin.getMailDatabase().tryClaimMails(new ArrayList<>(candidateMap.keySet()), targetKey);
                                    if (!claimedUuids.isEmpty() && !player.isOnline()) {
                                        plugin.getMailDatabase().rollbackClaimedMails(claimedUuids, targetKey);
                                        return;
                                    }
                                    Runnable rollbackAllOnRetired = claimedUuids.isEmpty()
                                            ? null
                                            : () -> plugin.getScheduler().runTaskAsync(() ->
                                            plugin.getMailDatabase().rollbackClaimedMails(claimedUuids, targetKey)
                                    );
                                    // 第三步：切回实体线程二次确认背包空间并实际发放；若玩家于调度间隙离线则自动回滚占位
                                    plugin.getScheduler().runAtEntityWithFallback(player, p2 -> {
                                        if (!p2.isOnline()) {
                                            if (rollbackAllOnRetired != null) rollbackAllOnRetired.run();
                                            return;
                                        }
                                        boolean summarize = summaryThreshold > 0 && claimedUuids.size() >= summaryThreshold;
                                        List<String> runtimeRollback = new ArrayList<>();
                                        int claimedCount = 0;
                                        int totalSkipped = skippedBeforeClaim;
                                        for (String uuid : claimedUuids) {
                                            MailWithStatus mail = candidateMap.get(uuid);
                                            if (mail == null) continue;
                                            List<ItemStack> itemAttachments = InventorySpaceUtil.extractItemAttachments(mail.attachments, true);
                                            if (!InventorySpaceUtil.canFit(p2.getInventory(), itemAttachments)) {
                                                runtimeRollback.add(uuid);
                                                totalSkipped++;
                                                continue;
                                            }
                                            mail.used = true;
                                            mail.read = true;
                                            useAttachments(mail, !summarize, !summarize);
                                            claimedCount++;
                                        }
                                        if (!outdatedUuids.isEmpty()) {
                                            t(p2, plugin.prefix() + Messages.InBox.attachments_outdated.str());
                                        }
                                        if (claimedCount > 0 && summarize) {
                                            info("玩家 " + target + " 一键领取了 " + claimedCount + " 封邮件的附件");
                                            sendInBoxMessageIfNotEmpty(p2, Messages.InBox.claim_all_summary.str(
                                                    Pair.of("%claimed%", claimedCount)
                                            ));
                                        }
                                        if (totalSkipped > 0) {
                                            if (claimedCount == 0) {
                                                t(p2, plugin.prefix() + Messages.InBox.inventory_full_all.str(
                                                        Pair.of("%skipped%", totalSkipped)
                                                ));
                                            } else {
                                                t(p2, plugin.prefix() + Messages.InBox.inventory_full_partial.str(
                                                        Pair.of("%claimed%", claimedCount),
                                                        Pair.of("%skipped%", totalSkipped)
                                                ));
                                            }
                                        } else if (hasMoreBatch && claimedCount > 0) {
                                            sendInBoxMessageIfNotEmpty(p2, Messages.InBox.claim_all_more.str(
                                                    Pair.of("%claimed%", claimedCount)
                                            ));
                                        }
                                        if (claimedCount > 0 || !outdatedUuids.isEmpty()) {
                                            refreshPlaceholdersCacheAfterClose = true;
                                        }
                                        plugin.getScheduler().runTaskAsync(() -> {
                                            if (!runtimeRollback.isEmpty()) {
                                                plugin.getMailDatabase().rollbackClaimedMails(runtimeRollback, targetKey);
                                            }
                                            refreshInboxImpl(null);
                                        });
                                    }, rollbackAllOnRetired);
                                });
                            });
                        });
                    }
                    return;
                }
                case "格": {
                    int i = getKeyIndex(c, slot);
                    if (i < 0 || i >= inBox.size()) return;
                    MailWithStatus mail = inBox.get(i);
                    String targetKey;
                    if (plugin.isOnlineMode()) {
                        OfflinePlayer offline = Util.getOfflinePlayer(target).orElse(null);
                        targetKey = plugin.getPlayerKey(offline);
                    } else {
                        targetKey = target;
                    }
                    if (click.isLeftClick()) {
                        loading = true;
                        if (click.isShiftClick() && !mail.attachments.isEmpty() && !mail.used) {
                            // Shift+左键 领取附件：先预检背包空间 -> 异步数据库原子占位 -> 实体线程二次校验发放
                            if (mail.isOutdated()) {
                                mail.used = true;
                                mail.read = true;
                                refreshPlaceholdersCacheAfterClose = true;
                                t(player, plugin.prefix() + Messages.InBox.attachments_outdated.str());
                                plugin.getScheduler().runTaskAsync(() -> {
                                    plugin.getMailDatabase().markUsed(Lists.newArrayList(mail.uuid), targetKey);
                                    refreshInboxImpl(null);
                                });
                                return;
                            }
                            List<ItemStack> itemAttachments = InventorySpaceUtil.extractItemAttachments(mail.attachments, true);
                            if (!InventorySpaceUtil.canFit(player.getInventory(), itemAttachments)) {
                                int need = Math.max(1, InventorySpaceUtil.countMissingSlots(player.getInventory(), itemAttachments));
                                t(player, plugin.prefix() + Messages.InBox.inventory_full.str(
                                        Pair.of("%need%", need)
                                ));
                                loading = false;
                                return;
                            }
                            plugin.getScheduler().runTaskAsync(() -> {
                                List<String> claimed = plugin.getMailDatabase().tryClaimMails(Collections.singletonList(mail.uuid), targetKey);
                                if (claimed.isEmpty()) {
                                    plugin.getScheduler().runAtEntity(player, p -> {
                                        if (p.isOnline()) {
                                            sendInBoxMessageIfNotEmpty(p, Messages.InBox.already_claimed.str());
                                        }
                                        refreshInboxAsync();
                                    });
                                    return;
                                }
                                if (!player.isOnline()) {
                                    plugin.getMailDatabase().rollbackClaimedMails(claimed, targetKey);
                                    return;
                                }
                                Runnable rollbackOnRetired = () -> plugin.getScheduler().runTaskAsync(() ->
                                        plugin.getMailDatabase().rollbackClaimedMails(claimed, targetKey)
                                );
                                plugin.getScheduler().runAtEntityWithFallback(player, p -> {
                                    if (!p.isOnline()) {
                                        rollbackOnRetired.run();
                                        return;
                                    }
                                    if (!InventorySpaceUtil.canFit(p.getInventory(), itemAttachments)) {
                                        int need = Math.max(1, InventorySpaceUtil.countMissingSlots(p.getInventory(), itemAttachments));
                                        t(p, plugin.prefix() + Messages.InBox.inventory_full.str(
                                                Pair.of("%need%", need)
                                        ));
                                        plugin.getScheduler().runTaskAsync(() -> {
                                            plugin.getMailDatabase().rollbackClaimedMails(claimed, targetKey);
                                            refreshInboxImpl(null);
                                        });
                                        return;
                                    }
                                    mail.used = true;
                                    mail.read = true;
                                    refreshPlaceholdersCacheAfterClose = true;
                                    useAttachments(mail, true, true);
                                    refreshInboxAsync();
                                }, rollbackOnRetired);
                            });
                            return;
                        }
                        if (!mail.read) { // 只要是左键，无论何种方式，都标为已读
                            mail.read = true;
                            refreshPlaceholdersCacheAfterClose = true;
                            if (created != null) {
                                applyIcon(this, created::setItem, player, slot);
                            }
                            // 不需要等待标记已读完成，直接异步调用即可
                            plugin.getScheduler().runTaskAsync(() -> plugin.getMailDatabase().markRead(mail.uuid, targetKey));
                        }
                        // 左键 查看正文
                        plugin.getBookImpl().openBook(player, mail);
                        loading = false;
                        return;
                    }
                    if (click.isRightClick()) {
                        loading = true;
                        if (click.isShiftClick()) {
                            // Shift+右键 标记已读并刷新界面图标
                            plugin.getScheduler().runTaskAsync(() -> {
                                // 需要等待“邮件已读”标记完成，再刷新菜单，故将这些逻辑都放在一个 runAsync 内
                                if (!mail.read) {
                                    mail.read = true;
                                    refreshPlaceholdersCacheAfterClose = true;
                                    plugin.getMailDatabase().markRead(mail.uuid, targetKey);
                                }
                                refreshInboxImpl(null);
                            });
                        } else {
                            // 右键 预览附件
                            if (!mail.read) {
                                mail.read = true;
                                refreshPlaceholdersCacheAfterClose = true;
                            }
                            // 不需要等待标记已读完成，直接异步调用即可
                            plugin.getScheduler().runTaskAsync(() -> plugin.getMailDatabase().markRead(mail.uuid, targetKey));
                            // 打开附件浏览菜单
                            MenuViewAttachmentsConfig.inst()
                                    .new Gui(this, player, mail)
                                    .open();
                        }
                    }
                    return;
                }
                default: {
                    handleClick(player, click, c);
                    break;
                }
            }
        }

        @Override
        public void onClose(InventoryView view) {
            if (refreshPlaceholdersCacheAfterClose && plugin.isEnabled()) {
                plugin.getScheduler().runTaskAsync(() -> {
                    plugin.getMailDatabase().getInBoxCount(player, true);
                });
            }
        }

        private void sendInBoxMessageIfNotEmpty(Player p, String msg) {
            if (p == null || !p.isOnline() || msg == null || msg.isEmpty()) return;
            t(p, plugin.prefix() + msg);
        }

        private void useAttachments(Mail mail, boolean notifyClaimed, boolean logIndividual) {
            try {
                for (IAttachment attachment : mail.attachments) {
                    if (attachment.isLegal()) {
                        attachment.use(player);
                        if (notifyClaimed) {
                            attachment.onClaimed(mail, player);
                        }
                    } else {
                        IAttachment.Internal.useIllegalDeny(player);
                    }
                }
                if (logIndividual) {
                    info("玩家 " + target + " 领取了 " + Util.getPlayerName(mail.sender) + " 的邮件 " + mail.title + " (" + mail.uuid + ") 的附件");
                }
            } catch (Throwable t) {
                warn("玩家 " + target + " 领取 " + Util.getPlayerName(mail.sender) + " 的邮件 " + mail.title + " (" + mail.uuid + ") 的附件时出现一个错误", t);
                t(player, plugin.prefix() +  Messages.InBox.attachments_fail.str());
            }
        }
    }
}
