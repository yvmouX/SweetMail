package top.mrxiaom.sweetmail.database;

import org.bukkit.Bukkit;
import org.bukkit.configuration.MemoryConfiguration;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.HandlerList;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerQuitEvent;
import org.jetbrains.annotations.NotNull;
import top.mrxiaom.sweetmail.SweetMail;
import top.mrxiaom.sweetmail.database.entry.DraftLoadResult;
import top.mrxiaom.sweetmail.database.entry.DraftSaveResult;
import top.mrxiaom.sweetmail.database.entry.Mail;
import top.mrxiaom.sweetmail.database.entry.MailCountInfo;
import top.mrxiaom.sweetmail.database.entry.MailWithStatus;
import top.mrxiaom.sweetmail.database.impl.MySQLDatabase;
import top.mrxiaom.sweetmail.database.impl.SQLiteDatabase;
import top.mrxiaom.sweetmail.events.MailSentEvent;
import top.mrxiaom.sweetmail.func.AbstractPluginHolder;
import top.mrxiaom.sweetmail.func.DraftManager;
import top.mrxiaom.sweetmail.utils.Config;
import top.mrxiaom.sweetmail.utils.ListX;
import top.mrxiaom.sweetmail.utils.scheduler.IRunTask;

import java.io.File;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

public class MailDatabase extends AbstractPluginHolder implements IMailDatabase, Listener {
    private final File configFile;
    YamlConfiguration config;
    private final MySQLDatabase mysql;
    private final SQLiteDatabase sqlite;
    private final IMailDatabaseReloadable[] databases;
    volatile IMailDatabaseReloadable database = null;
    private final Set<String> canUsePlayers = ConcurrentHashMap.newKeySet();
    private final ConcurrentHashMap<UUID, MailCountInfo> cachedCountInfo = new ConcurrentHashMap<>();
    private final Set<UUID> refreshingCountPlayers = ConcurrentHashMap.newKeySet();
    private final AtomicBoolean cleanupRunning = new AtomicBoolean(false);
    private IRunTask cleanupTask;

    public MailDatabase(SweetMail plugin) {
        super(plugin);
        mysql = new MySQLDatabase(plugin);
        sqlite = new SQLiteDatabase(plugin);
        databases = new IMailDatabaseReloadable[] { mysql, sqlite };
        this.configFile = new File(plugin.getDataFolder(), "database.yml");
        registerEvents(this);
        register();
    }

    private static String normalizeKey(String player) {
        return player.toLowerCase(Locale.ROOT);
    }

    @EventHandler
    public void onPlayerQuit(PlayerQuitEvent e) {
        Player player = e.getPlayer();
        UUID uuid = player.getUniqueId();
        cachedCountInfo.remove(uuid);
        refreshingCountPlayers.remove(uuid);
        String key = plugin.getPlayerKey(player);
        if (key != null) {
            canUsePlayers.remove(normalizeKey(key));
        }
    }

    public boolean hasUnUsed(String player) {
        return player != null && canUsePlayers.contains(normalizeKey(player));
    }

    public boolean ok() {
        IMailDatabaseReloadable db = database;
        return db != null && db.ok();
    }

    public String generateMailUUID() {
        return UUID.randomUUID().toString().replace("-", "");
    }

    @Override
    public void reloadConfig(MemoryConfiguration cfg) {
        stopCleanupTask();
        boolean enable = cfg.getBoolean("cleanup.enable", true);
        int intervalMinutes = Math.max(5, cfg.getInt("cleanup.interval-minutes", 60));
        int keepClaimedDays = cfg.getInt("cleanup.keep-claimed-days", 30);
        int keepAllDays = cfg.getInt("cleanup.keep-all-days", 0);
        int batchSize = Math.max(50, cfg.getInt("cleanup.batch-size", 500));
        if (!enable || (keepClaimedDays <= 0 && keepAllDays <= 0)) {
            return;
        }
        long periodTicks = intervalMinutes * 60L * 20L;
        long initialDelayTicks = Math.min(periodTicks, 60L * 20L);
        cleanupTask = plugin.getScheduler().runTaskTimerAsync(() -> {
            if (!ok() || !cleanupRunning.compareAndSet(false, true)) {
                return;
            }
            try {
                long now = System.currentTimeMillis();
                long claimedCutoff = keepClaimedDays > 0 ? now - TimeUnit.DAYS.toMillis(keepClaimedDays) : 0L;
                long allCutoff = keepAllDays > 0 ? now - TimeUnit.DAYS.toMillis(keepAllDays) : 0L;
                int cleaned = cleanupOldMails(claimedCutoff, allCutoff, batchSize);
                if (cleaned > 0) {
                    info("自动清理了 " + cleaned + " 条过期历史邮件状态记录");
                }
            } catch (Throwable t) {
                warn("执行历史邮件自动清理任务时发生异常", t);
            } finally {
                cleanupRunning.set(false);
            }
        }, initialDelayTicks, periodTicks);
    }

    private void stopCleanupTask() {
        if (cleanupTask != null) {
            cleanupTask.cancel();
            cleanupTask = null;
        }
    }

    @Override
    public void sendMail(Mail mail) {
        IMailDatabaseReloadable db = database;
        if (db == null) return;
        db.sendMail(mail);
        plugin.getScheduler().runTask(() -> {
            MailSentEvent event = new MailSentEvent(mail);
            Bukkit.getPluginManager().callEvent(event);
        });
    }

    @Override
    public ListX<MailWithStatus> getOutBox(String player, int page, int perPage) {
        if (player == null || !ok()) {
            ListX<MailWithStatus> list = new ListX<>();
            list.setMaxCount(0);
            return list;
        }
        return database.getOutBox(player, page, perPage);
    }

    @Override
    public ListX<MailWithStatus> getInBox(boolean unread, String player, int page, int perPage) {
        if (player == null || !ok()) {
            ListX<MailWithStatus> list = new ListX<>();
            list.setMaxCount(0);
            return list;
        }
        ListX<MailWithStatus> inBox = database.getInBox(unread, player, page, perPage);
        if (inBox.isEmpty()) {
            inBox.setMaxCount(0);
        }
        boolean flag = false;
        for (MailWithStatus mail : inBox) {
            if (!mail.used) {
                flag = true;
                break;
            }
        }
        String norm = normalizeKey(player);
        if (flag) {
            canUsePlayers.add(norm);
        } else {
            canUsePlayers.remove(norm);
        }
        return inBox;
    }

    @Override
    public List<MailWithStatus> getInBoxUnused(String player) {
        return getInBoxUnused(player, 0);
    }

    @Override
    public List<MailWithStatus> getInBoxUnused(String player, int limit) {
        if (player == null || !ok()) return new ArrayList<>();
        List<MailWithStatus> inBox = database.getInBoxUnused(player, limit);
        String norm = normalizeKey(player);
        if (!inBox.isEmpty()) {
            canUsePlayers.add(norm);
        } else {
            canUsePlayers.remove(norm);
        }
        return inBox;
    }

    @Override
    public MailCountInfo getInBoxCount(String player) {
        if (player == null || !ok()) return MailCountInfo.ZERO;
        return database.getInBoxCount(player);
    }

    @NotNull
    public MailCountInfo getInBoxCount(Player player) {
        return getInBoxCount(player, false);
    }

    @NotNull
    public MailCountInfo getInBoxCount(Player player, boolean refresh) {
        UUID uuid = player.getUniqueId();
        if (!refresh) {
            MailCountInfo cached = cachedCountInfo.get(uuid);
            if (cached != null) return cached;
        }
        String key = plugin.getPlayerKey(player);
        MailCountInfo info = getInBoxCount(key);
        if (player.isOnline()) {
            cachedCountInfo.put(uuid, info);
        }
        return info;
    }

    /**
     * 非阻塞获取玩家邮件计数（专供 PAPI 占位符在主/区域线程读取，缓存未命中时仅触发单次异步刷新）
     */
    @NotNull
    public MailCountInfo getInBoxCountCachedOrAsync(Player player) {
        if (player == null) return MailCountInfo.ZERO;
        UUID uuid = player.getUniqueId();
        MailCountInfo cached = cachedCountInfo.get(uuid);
        if (cached != null) {
            return cached;
        }
        if (ok() && player.isOnline() && refreshingCountPlayers.add(uuid)) {
            String key = plugin.getPlayerKey(player);
            plugin.getScheduler().runTaskAsync(() -> {
                try {
                    if (!player.isOnline()) return;
                    MailCountInfo info = getInBoxCount(key);
                    if (player.isOnline()) {
                        cachedCountInfo.put(uuid, info);
                    }
                } finally {
                    refreshingCountPlayers.remove(uuid);
                }
            });
        }
        return MailCountInfo.ZERO;
    }

    @Override
    public void markRead(String uuid, String receiver) {
        if (receiver == null || !ok()) return;
        database.markRead(uuid, receiver);
    }

    @Override
    public void markAllRead(String receiver) {
        if (receiver == null || !ok()) return;
        database.markAllRead(receiver);
    }

    @Override
    public void markUsed(List<String> uuidList, String receiver) {
        if (receiver == null || uuidList == null || uuidList.isEmpty() || !ok()) return;
        database.markUsed(uuidList, receiver);
    }

    @Override
    public List<String> tryClaimMails(List<String> uuidList, String receiver) {
        if (receiver == null || uuidList == null || uuidList.isEmpty() || !ok()) {
            return new ArrayList<>();
        }
        return database.tryClaimMails(uuidList, receiver);
    }

    @Override
    public void rollbackClaimedMails(List<String> uuidList, String receiver) {
        if (receiver == null || uuidList == null || uuidList.isEmpty() || !ok()) return;
        database.rollbackClaimedMails(uuidList, receiver);
    }

    @Override
    public int cleanupOldMails(long claimedCutoffMs, long allCutoffMs, int batchSize) {
        if (!ok()) return 0;
        return database.cleanupOldMails(claimedCutoffMs, allCutoffMs, batchSize);
    }

    @Override
    public void deleteMail(String uuid) {
        if (!ok()) return;
        database.deleteMail(uuid);
    }

    @Override
    public @NotNull DraftLoadResult loadDraft(String player) {
        if (player == null || player.isEmpty()) {
            return DraftLoadResult.notFound();
        }
        if (!ok()) {
            return DraftLoadResult.error();
        }
        return database.loadDraft(player);
    }

    @Override
    public @NotNull DraftSaveResult saveDraft(String player, String data, long expectedVersion, long updatedAt) {
        if (player == null || player.isEmpty() || !ok()) {
            return DraftSaveResult.error();
        }
        return database.saveDraft(player, data, expectedVersion, updatedAt);
    }

    public MailDatabase reload() {
        AbstractPluginHolder.get(DraftManager.class).ifPresent(DraftManager::flushPendingTasks);
        if (!configFile.exists()) {
            plugin.saveResource("database.yml", true);
        }
        config = Config.load(configFile);
        String type = config.getString("database.type", "sqlite").toLowerCase();

        for (IMailDatabaseReloadable db : databases) db.onDisable();
        switch (type) {
            case "mysql":
                database = mysql;
                break;
            case "sqlite":
            default:
                database = sqlite;
                break;
        }
        database.reload(config);
        return this;
    }

    @Override
    public void onDisable() {
        stopCleanupTask();
        HandlerList.unregisterAll(this);
        AbstractPluginHolder.get(DraftManager.class).ifPresent(DraftManager::flushPendingTasks);
        if (database != null) {
            database.onDisable();
            database = null;
        }
    }
}
