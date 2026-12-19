package top.mrxiaom.sweetmail.func;

import com.google.common.collect.Iterables;
import com.google.common.io.ByteArrayDataInput;
import com.google.common.io.ByteArrayDataOutput;
import org.bukkit.Bukkit;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.MemoryConfiguration;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.HandlerList;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerQuitEvent;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;
import top.mrxiaom.sweetmail.SweetMail;
import top.mrxiaom.sweetmail.database.MailDatabase;
import top.mrxiaom.sweetmail.database.entry.DraftLoadResult;
import top.mrxiaom.sweetmail.database.entry.DraftSaveResult;
import top.mrxiaom.sweetmail.func.data.Draft;
import top.mrxiaom.sweetmail.func.data.MailIcon;
import top.mrxiaom.sweetmail.utils.Config;
import top.mrxiaom.sweetmail.utils.Util;
import top.mrxiaom.sweetmail.utils.scheduler.IRunTask;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.util.*;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import java.util.function.BiConsumer;
import java.util.function.Consumer;

import static top.mrxiaom.sweetmail.utils.Util.mkdirs;

public class DraftManager extends AbstractPluginHolder implements Listener {

    public static class DraftLoadOutcome {
        @Nullable
        public final Draft draft;
        public final boolean error;

        private DraftLoadOutcome(@Nullable Draft draft, boolean error) {
            this.draft = draft;
            this.error = error;
        }

        public static DraftLoadOutcome ok(@NotNull Draft draft) {
            return new DraftLoadOutcome(draft, false);
        }

        public static DraftLoadOutcome error() {
            return new DraftLoadOutcome(null, true);
        }
    }

    public final File dataFolder;
    private final ConcurrentHashMap<String, Draft> draftMap = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<String, CompletableFuture<Void>> playerTaskChain = new ConcurrentHashMap<>();
    private final Map<String, MailIcon> mailIcons = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
    private String defaultTitle;
    private volatile boolean useDatabase = true;
    private volatile boolean autoMigrateLocal = true;
    private volatile boolean archiveMigratedLocal = true;
    private final Set<String> advReceiversBlackList = new TreeSet<>(String.CASE_INSENSITIVE_ORDER);
    private final List<String> allPlayers = new ArrayList<>();
    private IRunTask bungeeTimer;

    public DraftManager(SweetMail plugin) {
        super(plugin);
        dataFolder = new File(plugin.getDataFolder(), "draft");
        registerEvents(this);
        register();
    }

    private static String normalizeKey(String playerKey) {
        return playerKey.toLowerCase(Locale.ROOT);
    }

    public boolean useDatabaseStorage() {
        MailDatabase db = plugin.getMailDatabase();
        return useDatabase && db != null && db.ok();
    }

    @Override
    public void onDisable() {
        stopBungeeTimer();
        flushPendingTasks();
        HandlerList.unregisterAll(this);
    }

    private void stopBungeeTimer() {
        if (bungeeTimer != null) {
            allPlayers.clear();
            bungeeTimer.cancel();
            bungeeTimer = null;
        }
    }

    public void flushPendingTasks() {
        if (playerTaskChain.isEmpty()) return;
        CompletableFuture<?>[] futures = playerTaskChain.values().toArray(new CompletableFuture[0]);
        if (futures.length == 0) return;
        try {
            CompletableFuture.allOf(futures).get(5L, TimeUnit.SECONDS);
        } catch (Throwable t) {
            warn("等待草稿异步保存任务完成时出错或超时", t);
        }
    }

    @EventHandler
    public void onPlayerQuit(PlayerQuitEvent e) {
        evictCache(e.getPlayer());
    }

    public void evictCache(@Nullable Player player) {
        if (player == null) return;
        evictCache(plugin.getPlayerKey(player));
    }

    public void evictCache(@Nullable String playerKey) {
        if (playerKey == null || playerKey.isEmpty()) return;
        draftMap.remove(normalizeKey(playerKey));
    }

    public void receiveBungee(ByteArrayDataInput in) {
        if (bungeeTimer == null) return;
        try {
            if (in.readUTF().equals("ALL")) {
                allPlayers.clear();
                Collections.addAll(allPlayers, in.readUTF().split(", "));
            }
        } catch (Throwable t) {
            warn(t);
        }
    }

    public List<String> getAllPlayers() {
        return Collections.unmodifiableList(allPlayers);
    }

    public String defaultTitle() {
        return defaultTitle;
    }

    @Override
    public void reloadConfig(MemoryConfiguration config) {
        String storage = config.getString("draft.storage", "database");
        if (storage == null) storage = "database";
        String normalizedStorage = storage.trim().toLowerCase(Locale.ROOT);
        if (normalizedStorage.equals("database")) {
            useDatabase = true;
        } else if (normalizedStorage.equals("file")) {
            useDatabase = false;
        } else {
            warn("[config.yml] 配置中的 draft.storage 无效: " + storage + "，将回退为 database");
            useDatabase = true;
        }
        autoMigrateLocal = config.getBoolean("draft.auto-migrate-local", true);
        archiveMigratedLocal = config.getBoolean("draft.archive-migrated-local", true);

        if (!useDatabase && !dataFolder.exists()) {
            mkdirs(dataFolder);
        }
        config.addDefault("preset-icons", null);
        draftMap.clear();
        mailIcons.clear();
        ConfigurationSection section = config.getConfigurationSection("preset-icons");
        if (section != null) for (String key : section.getKeys(false)) {
            String display = section.getString(key + ".display", key);
            String item = section.getString(key + ".item");
            if (item != null) {
                mailIcons.put(key, new MailIcon(display, item));
            }
        }
        if (!mailIcons.containsKey("default")) {
            warn("[config.yml] preset-icons 缺少 default");
        }
        advReceiversBlackList.clear();
        advReceiversBlackList.addAll(config.getStringList("blacklist-players"));
        defaultTitle = config.getString("default.title", "未命名邮件");

        stopBungeeTimer();
        if (Bukkit.spigot().getConfig().getBoolean("settings.bungeecord", false)) {
            bungeeTimer = plugin.getScheduler().runTaskTimer(() -> {
                Player player = Iterables.getFirst(Bukkit.getOnlinePlayers(), null);
                if (player == null) return;
                ByteArrayDataOutput out = Util.newDataOutput();
                out.writeUTF("PlayerList");
                out.writeUTF("ALL");
                byte[] payload = out.toByteArray();
                plugin.getScheduler().runAtEntity(player, p -> {
                    if (p.isOnline()) {
                        p.sendPluginMessage(plugin, "BungeeCord", payload);
                    }
                });
            }, Bukkit.getOnlinePlayers().isEmpty() ? 200L : 10L, 60L);
        }

        if (useDatabaseStorage() && autoMigrateLocal && dataFolder.isDirectory()) {
            migrateAllLocalDraftsAsync();
        }
    }

    /**
     * 按玩家串行化异步任务，避免同一玩家并发读写引发竞态或伪冲突
     */
    public CompletableFuture<Void> runPlayerAsync(String playerKey, Runnable action) {
        String norm = normalizeKey(playerKey);
        CompletableFuture<Void> next = new CompletableFuture<>();
        CompletableFuture<Void> prev = playerTaskChain.put(norm, next);
        Runnable runner = () -> {
            try {
                action.run();
            } catch (Throwable t) {
                warn(t);
            } finally {
                next.complete(null);
                playerTaskChain.remove(norm, next);
            }
        };
        if (prev == null || prev.isDone()) {
            plugin.getScheduler().runTaskAsync(runner);
        } else {
            prev.whenComplete((v, err) -> plugin.getScheduler().runTaskAsync(runner));
        }
        return next;
    }

    @Nullable
    public Draft getCachedDraft(Player player) {
        if (player == null) return null;
        String key = plugin.getPlayerKey(player);
        if (key == null) return null;
        return draftMap.get(normalizeKey(key));
    }

    public Draft getDraft(Player player) {
        String key = plugin.getPlayerKey(player);
        if (key == null) {
            return new Draft(this, player == null ? "" : player.getName());
        }
        String norm = normalizeKey(key);
        Draft cached = draftMap.get(norm);
        if (cached != null) {
            return cached;
        }
        return loadDraftOrEmptySync(key);
    }

    public Draft loadDraftOrEmptySync(String playerKey) {
        DraftLoadOutcome outcome = loadDraftSync(playerKey);
        if (outcome.draft != null) {
            return outcome.draft;
        }
        return new Draft(this, playerKey);
    }

    /**
     * 同步从当前存储后端加载玩家最新草稿（仅应在异步线程或 file 模式下调用）
     */
    public DraftLoadOutcome loadDraftSync(String playerKey) {
        if (playerKey == null || playerKey.isEmpty()) {
            return DraftLoadOutcome.error();
        }
        String norm = normalizeKey(playerKey);
        if (!useDatabaseStorage()) {
            File file = findLocalDraftFile(playerKey);
            if (file == null) {
                file = new File(dataFolder, playerKey + ".yml");
            }
            Draft draft = Draft.loadFromFile(this, file, playerKey);
            draftMap.put(norm, draft);
            return DraftLoadOutcome.ok(draft);
        }

        MailDatabase db = plugin.getMailDatabase();
        DraftLoadResult res = db.loadDraft(playerKey);
        if (res.isError()) {
            return DraftLoadOutcome.error();
        }
        if (res.isFound() && res.record != null) {
            Draft draft = Draft.loadFromYamlString(this, res.record.data, playerKey, res.record.version);
            draftMap.put(norm, draft);
            return DraftLoadOutcome.ok(draft);
        }

        if (autoMigrateLocal) {
            File localFile = findLocalDraftFile(playerKey);
            if (localFile != null && localFile.isFile()) {
                YamlConfiguration cfg = Config.load(localFile);
                Draft migrated = Draft.loadFromConfig(this, cfg, playerKey);
                long updatedAt = migrated.lastEditTime != null ? migrated.lastEditTime : localFile.lastModified();
                DraftSaveResult saved = db.saveDraft(playerKey, migrated.serializeToYamlString(), -1L, updatedAt);
                if (saved.isSuccess()) {
                    migrated.setDbVersion(saved.newVersion);
                    handleMigratedLocalFile(localFile);
                    info("已自动将玩家 " + playerKey + " 的本地草稿迁移至数据库");
                    draftMap.put(norm, migrated);
                    return DraftLoadOutcome.ok(migrated);
                }
                if (saved.isConflict()) {
                    DraftLoadResult retry = db.loadDraft(playerKey);
                    if (retry.isFound() && retry.record != null) {
                        Draft draft = Draft.loadFromYamlString(this, retry.record.data, playerKey, retry.record.version);
                        draftMap.put(norm, draft);
                        return DraftLoadOutcome.ok(draft);
                    }
                    return DraftLoadOutcome.error();
                }
                return DraftLoadOutcome.error();
            }
        }

        Draft fresh = new Draft(this, playerKey);
        fresh.setDbVersion(-1L);
        draftMap.put(norm, fresh);
        return DraftLoadOutcome.ok(fresh);
    }

    /**
     * 异步加载玩家最新草稿，并在玩家所在实体线程回调
     */
    public void loadDraftAsync(Player player, BiConsumer<Draft, Boolean> entityCallback) {
        String key = plugin.getPlayerKey(player);
        if (key == null) {
            plugin.getScheduler().runAtEntity(player, p -> entityCallback.accept(null, true));
            return;
        }
        runPlayerAsync(key, () -> {
            DraftLoadOutcome outcome = loadDraftSync(key);
            if (!player.isOnline()) {
                evictCache(key);
                return;
            }
            plugin.getScheduler().runAtEntity(player, p -> {
                if (p.isOnline()) {
                    entityCallback.accept(outcome.draft, outcome.error);
                }
            });
        });
    }

    /**
     * 同步持久化草稿（仅应在异步线程或 file 模式下调用）
     */
    public DraftSaveResult saveDraftSync(Draft draft) {
        return saveDraftDataSync(draft, draft.serializeToYamlString());
    }

    private DraftSaveResult saveDraftDataSync(Draft draft, String serializedData) {
        if (!useDatabaseStorage()) {
            try {
                File file = new File(dataFolder, draft.sender + ".yml");
                YamlConfiguration cfg = new YamlConfiguration();
                if (serializedData != null && !serializedData.isEmpty()) {
                    cfg.loadFromString(serializedData);
                }
                Config.save(cfg, file);
                return DraftSaveResult.success(0L);
            } catch (Throwable t) {
                warn("保存本地草稿文件失败: " + draft.sender, t);
                return DraftSaveResult.error();
            }
        }

        long expectedVersion = draft.getDbVersion();
        DraftSaveResult result = plugin.getMailDatabase().saveDraft(
                draft.sender,
                serializedData,
                expectedVersion,
                System.currentTimeMillis()
        );
        if (result.isSuccess()) {
            draft.setDbVersion(result.newVersion);
        } else if (result.isConflict()) {
            warn("玩家 " + draft.sender + " 的草稿保存发生跨服版本冲突 (expectedVersion=" + expectedVersion + ")，已拒绝覆盖");
        }
        return result;
    }

    /**
     * 兼容调用 Draft#save()：在调用线程立即序列化快照并进入每玩家串行队列异步落库
     */
    public void saveDraft(Draft draft) {
        String snapshot = draft.serializeToYamlString();
        runPlayerAsync(draft.sender, () -> saveDraftDataSync(draft, snapshot));
    }

    /**
     * 异步保存草稿并在玩家所在实体线程回调结果
     */
    public void saveDraftAsync(Player player, Draft draft, @Nullable Consumer<DraftSaveResult> entityCallback) {
        saveSnapshotAsync(player, draft, draft.serializeToYamlString(), null, entityCallback);
    }

    /**
     * 异步保存已序列化的草稿快照；如提供 rollbackYamlOnOffline，当玩家在落库后、回发实体线程前离线时自动回滚数据库草稿
     */
    public void saveSnapshotAsync(
            Player player,
            Draft draft,
            String newYaml,
            @Nullable String rollbackYamlOnOffline,
            @Nullable Consumer<DraftSaveResult> entityCallback
    ) {
        runPlayerAsync(draft.sender, () -> {
            DraftSaveResult result = saveDraftDataSync(draft, newYaml);
            if (result.isSuccess() && rollbackYamlOnOffline != null) {
                if (!player.isOnline()) {
                    rollbackOfflineRemoval(player, draft, rollbackYamlOnOffline);
                    return;
                }
                Runnable onRetired = () -> runPlayerAsync(draft.sender, () -> rollbackOfflineRemoval(player, draft, rollbackYamlOnOffline));
                plugin.getScheduler().runAtEntityWithFallback(player, p -> {
                    if (!p.isOnline()) {
                        onRetired.run();
                        return;
                    }
                    if (entityCallback != null) {
                        entityCallback.accept(result);
                    }
                }, onRetired);
                return;
            }
            if (entityCallback != null) {
                plugin.getScheduler().runAtEntity(player, p -> {
                    if (p.isOnline()) {
                        entityCallback.accept(result);
                    }
                });
            }
        });
    }

    private void rollbackOfflineRemoval(Player player, Draft draft, String rollbackYaml) {
        DraftSaveResult rb = saveDraftDataSync(draft, rollbackYaml);
        if (rb.isSuccess()) {
            warn("玩家 " + player.getName() + " 在取出草稿附件期间离线，已自动回滚数据库草稿以防物品丢失");
        } else {
            warn("玩家 " + player.getName() + " 在取出草稿附件期间离线，自动回滚草稿失败 (status=" + rb.status + ")");
        }
    }

    /**
     * 在玩家串行队列中确保草稿已加载、执行修改并保存，若保存失败或冲突自动回滚内存字段，随后回调实体线程
     */
    public void modifyAndSaveAsync(Player player, Consumer<Draft> modifier, @Nullable Consumer<DraftSaveResult> entityCallback) {
        String key = plugin.getPlayerKey(player);
        if (key == null) {
            if (entityCallback != null) {
                plugin.getScheduler().runAtEntity(player, p -> {
                    if (p.isOnline()) entityCallback.accept(DraftSaveResult.error());
                });
            }
            return;
        }
        runPlayerAsync(key, () -> {
            Draft draft = draftMap.get(normalizeKey(key));
            if (draft == null) {
                DraftLoadOutcome loaded = loadDraftSync(key);
                if (loaded.error || loaded.draft == null) {
                    if (entityCallback != null) {
                        plugin.getScheduler().runAtEntity(player, p -> {
                            if (p.isOnline()) entityCallback.accept(DraftSaveResult.error());
                        });
                    }
                    return;
                }
                draft = loaded.draft;
            }
            Draft backup = draft.deepClone();
            modifier.accept(draft);
            DraftSaveResult result = saveDraftSync(draft);
            if (!result.isSuccess()) {
                draft.copyFrom(backup);
            }
            if (entityCallback != null) {
                plugin.getScheduler().runAtEntity(player, p -> {
                    if (p.isOnline()) entityCallback.accept(result);
                });
            }
        });
    }

    public void sendMessageIfNotEmpty(@Nullable Player player, @Nullable String message) {
        if (player == null || !player.isOnline()) return;
        if (message == null || message.isEmpty()) return;
        t(player, plugin.prefix() + message);
    }

    private void migrateAllLocalDraftsAsync() {
        plugin.getScheduler().runTaskAsync(() -> {
            File[] files = dataFolder.listFiles((dir, name) -> name.toLowerCase(Locale.ROOT).endsWith(".yml"));
            if (files == null || files.length == 0) return;
            for (File file : files) {
                if (!file.isFile()) continue;
                String fileName = file.getName();
                String fallbackName = fileName.substring(0, fileName.length() - 4);
                YamlConfiguration cfg = Config.load(file);
                String sender = cfg.getString("sender");
                if (sender == null || sender.trim().isEmpty()) {
                    sender = fallbackName;
                }
                final String targetPlayer = sender;
                runPlayerAsync(targetPlayer, () -> {
                    if (!file.isFile() || !useDatabaseStorage()) return;
                    MailDatabase db = plugin.getMailDatabase();
                    DraftLoadResult existing = db.loadDraft(targetPlayer);
                    if (existing.isError()) {
                        warn("检查本地草稿 " + fileName + " 对应的数据库记录失败，跳过本次迁移");
                        return;
                    }
                    if (existing.isFound()) {
                        info("跳过迁移本地草稿 " + fileName + "：数据库中已存在玩家 " + targetPlayer + " 的草稿");
                        return;
                    }
                    cfg.set("sender", targetPlayer);
                    long updatedAt = cfg.contains("last-edit") ? cfg.getLong("last-edit") : file.lastModified();
                    DraftSaveResult saved = db.saveDraft(targetPlayer, cfg.saveToString(), -1L, updatedAt);
                    if (saved.isSuccess()) {
                        handleMigratedLocalFile(file);
                        info("已自动将本地草稿 " + fileName + "（玩家 " + targetPlayer + "）迁移至数据库");
                    } else if (saved.isConflict()) {
                        info("跳过迁移本地草稿 " + fileName + "：其他服务器已先写入玩家 " + targetPlayer + " 的草稿");
                    } else {
                        warn("迁移本地草稿 " + fileName + " 至数据库失败，保留原文件待下次重试");
                    }
                });
            }
        });
    }

    @Nullable
    private File findLocalDraftFile(String playerKey) {
        if (!dataFolder.isDirectory()) return null;
        File exact = new File(dataFolder, playerKey + ".yml");
        if (exact.isFile()) return exact;
        String target = playerKey + ".yml";
        File[] files = dataFolder.listFiles();
        if (files != null) {
            for (File f : files) {
                if (f.isFile() && f.getName().equalsIgnoreCase(target)) {
                    return f;
                }
            }
        }
        return null;
    }

    private void handleMigratedLocalFile(File file) {
        if (!file.isFile()) return;
        if (archiveMigratedLocal) {
            File migratedDir = new File(dataFolder, "migrated");
            if (!migratedDir.exists()) {
                mkdirs(migratedDir);
            }
            File target = new File(migratedDir, file.getName());
            if (target.exists()) {
                String name = file.getName();
                String base = name.endsWith(".yml") ? name.substring(0, name.length() - 4) : name;
                target = new File(migratedDir, base + "_" + System.currentTimeMillis() + ".yml");
            }
            try {
                Files.move(file.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING);
            } catch (IOException e) {
                warn("归档已迁移的本地草稿文件失败: " + file.getName(), e);
            }
        } else {
            if (!file.delete()) {
                warn("删除已迁移的本地草稿文件失败: " + file.getName());
            }
        }
    }

    @Nullable
    public MailIcon getMailIcon(String key) {
        if (key.startsWith("!")) return null;
        MailIcon s = mailIcons.get(key);
        if (s == null) {
            s = mailIcons.get("default");
            if (s == null) {
                return new MailIcon(null, "PAPER");
            }
        }
        return s;
    }

    public Map<String, MailIcon> getMailIcons() {
        return mailIcons;
    }

    public boolean isInAdvanceReceiversBlackList(String player) {
        return advReceiversBlackList.contains(player);
    }

    public List<String> generateReceivers(Draft draft) {
        List<String> receivers = new ArrayList<>();
        if (draft.extensiveReceivers != null) {
            receivers.addAll(draft.advReceivers());
            receivers.removeIf(draft.manager::isInAdvanceReceiversBlackList);
        } else if (!draft.receiver.isEmpty()) {
            receivers.add(draft.receiver);
        }
        return receivers;
    }

    public static DraftManager inst() {
        return instanceOf(DraftManager.class);
    }
}
