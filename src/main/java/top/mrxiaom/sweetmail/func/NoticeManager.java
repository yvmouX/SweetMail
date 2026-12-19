package top.mrxiaom.sweetmail.func;

import com.google.common.io.ByteArrayDataOutput;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.event.ClickEvent;
import org.bukkit.configuration.MemoryConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.HandlerList;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import top.mrxiaom.sweetmail.Messages;
import top.mrxiaom.sweetmail.SweetMail;
import top.mrxiaom.sweetmail.database.entry.MailCountInfo;
import top.mrxiaom.sweetmail.utils.Util;

import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;

public class NoticeManager extends AbstractPluginHolder implements Listener {
    private static final int BUNGEE_CHUNK_MAX_BYTES = 24000;

    boolean noticeBungee;
    String noticeSenderKey;
    String noticeReceiverKey;
    boolean noticeCheckOnJoin;
    int mergeDelayTicks = 20;
    private final ConcurrentHashMap<UUID, AtomicInteger> pendingOnlineNotice = new ConcurrentHashMap<>();

    public NoticeManager(SweetMail plugin) {
        super(plugin);
        registerEvents(this);
        registerBungee();
        register();
    }

    @Override
    public void onDisable() {
        pendingOnlineNotice.clear();
        HandlerList.unregisterAll(this);
    }

    @Override
    public void reloadConfig(MemoryConfiguration config) {
        noticeBungee = config.getBoolean("bungeecord.enable", true);
        noticeSenderKey = config.getString("bungeecord.sender-key", "");
        noticeReceiverKey = config.getString("bungeecord.receiver-key", "");

        noticeCheckOnJoin = config.getBoolean("notice.check-on-join", true);
        mergeDelayTicks = Math.max(0, config.getInt("notice.merge-delay-ticks", 20));
    }

    @EventHandler
    public void onPlayerJoin(PlayerJoinEvent e) {
        Player player = e.getPlayer();
        if (noticeCheckOnJoin && player.hasPermission("sweetmail.notice")) {
            checkUnreadAsync(player);
        }
    }

    @EventHandler
    public void onPlayerQuit(PlayerQuitEvent e) {
        pendingOnlineNotice.remove(e.getPlayer().getUniqueId());
    }

    public void checkUnreadAsync(Player player) {
        plugin.getScheduler().runTaskAsync(() -> {
            if (!player.isOnline()) return;
            MailCountInfo mailCountInfo = plugin.getMailDatabase().getInBoxCount(player, true);
            if (mailCountInfo.unreadCount > 0) {
                notice(player, Messages.Join.text.str(), mailCountInfo.unreadCount);
            }
        });
    }

    @Override
    public void receiveBungee(String subChannel, DataInputStream in) throws IOException {
        if (noticeBungee && subChannel.equals("SweetMail_Notice")) {
            String key = in.readUTF();
            if (!key.contains(noticeReceiverKey)) return;
            int length = in.readInt();
            for (int i = 0; i < length; i++) {
                Util.getOnlinePlayerByNameOrUUID(in.readUTF()).ifPresent(p -> scheduleOnlineNotice(p, 1));
            }
        }
    }

    public void noticeNew(List<String> receivers) {
        if (receivers.isEmpty()) return;
        List<String> remotePlayers = new ArrayList<>();
        for (String s : receivers) {
            Player player = Util.getOnlinePlayerByNameOrUUID(s).orElse(null);
            if (player != null) {
                scheduleOnlineNotice(player, 1);
            } else {
                remotePlayers.add(s);
            }
        }
        noticeToBungee(remotePlayers);
    }

    private void scheduleOnlineNotice(Player player, int delta) {
        if (player == null || !player.isOnline() || delta <= 0) return;
        if (mergeDelayTicks <= 0) {
            plugin.getScheduler().runTaskAsync(() -> {
                if (!player.isOnline()) return;
                plugin.getMailDatabase().getInBoxCount(player, true);
                notice(player, delta == 1 ? Messages.Join.text_online.str() : Messages.Join.text_online_multi.str(), delta);
            });
            return;
        }
        UUID uuid = player.getUniqueId();
        boolean[] shouldSchedule = { false };
        pendingOnlineNotice.compute(uuid, (k, v) -> {
            if (v == null) {
                shouldSchedule[0] = true;
                return new AtomicInteger(delta);
            }
            v.addAndGet(delta);
            return v;
        });
        if (shouldSchedule[0]) {
            plugin.getScheduler().runTaskLaterAsync(() -> {
                AtomicInteger counter = pendingOnlineNotice.remove(uuid);
                if (counter == null || !player.isOnline()) return;
                int count = counter.get();
                if (count <= 0) return;
                plugin.getMailDatabase().getInBoxCount(player, true);
                String template = count == 1 ? Messages.Join.text_online.str() : Messages.Join.text_online_multi.str();
                notice(player, template, count);
            }, mergeDelayTicks);
        }
    }

    private void noticeToBungee(List<String> players) {
        if (!noticeBungee || players.isEmpty()) return;
        Player carrier = Util.getAnyPlayerOrNull();
        if (carrier == null) return;
        plugin.getScheduler().runTaskAsync(() -> {
            int senderKeyBytes = noticeSenderKey.getBytes(StandardCharsets.UTF_8).length + 2;
            int baseOverhead = senderKeyBytes + 4;
            List<String> chunk = new ArrayList<>();
            int chunkBytes = baseOverhead;
            for (String target : players) {
                if (target == null || target.isEmpty()) continue;
                int entryBytes = target.getBytes(StandardCharsets.UTF_8).length + 2;
                if (!chunk.isEmpty() && chunkBytes + entryBytes > BUNGEE_CHUNK_MAX_BYTES) {
                    sendBungeeChunk(carrier, chunk);
                    chunk = new ArrayList<>();
                    chunkBytes = baseOverhead;
                }
                chunk.add(target);
                chunkBytes += entryBytes;
            }
            if (!chunk.isEmpty()) {
                sendBungeeChunk(carrier, chunk);
            }
        });
    }

    private void sendBungeeChunk(Player carrier, List<String> chunk) {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (DataOutputStream msgOut = new DataOutputStream(bytes)) {
            msgOut.writeUTF(noticeSenderKey);
            msgOut.writeInt(chunk.size());
            for (String s : chunk) {
                msgOut.writeUTF(s);
            }
        } catch (Throwable t) {
            warn(t);
            return;
        }
        byte[] payload = bytes.toByteArray();
        if (payload.length > Short.MAX_VALUE) {
            warn("BungeeCord 通知分片超过 32767 字节限制，已跳过该分片");
            return;
        }
        ByteArrayDataOutput out = Util.newDataOutput();
        out.writeUTF("Forward");
        out.writeUTF("ALL");
        out.writeUTF("SweetMail_Notice");
        out.writeShort(payload.length);
        out.write(payload);
        byte[] messageBytes = out.toByteArray();
        Player sender = carrier.isOnline() ? carrier : Util.getAnyPlayerOrNull();
        if (sender != null) {
            plugin.getScheduler().runAtEntity(sender, p -> {
                if (p.isOnline()) {
                    p.sendPluginMessage(plugin, "BungeeCord", messageBytes);
                }
            });
        }
    }

    private void notice(Player player, String msg, int count) {
        if (msg == null || msg.isEmpty() || !player.hasPermission("sweetmail.notice")) return;
        Component component = Util.miniMessage(msg.replace("%count%", String.valueOf(count)));
        String msgJoinHover = Messages.Join.hover.str();
        String msgJoinCmd = Messages.Join.command.str();
        if (!msgJoinHover.isEmpty()) {
            component = component.hoverEvent(Util.miniMessage(msgJoinHover).asHoverEvent());
        }
        if (!msgJoinCmd.isEmpty()) {
            component = component.clickEvent(ClickEvent.runCommand(msgJoinCmd));
        }
        Util.sendMessage(player, component);
    }

    public static NoticeManager inst() {
        return instanceOf(NoticeManager.class);
    }
}
