package top.mrxiaom.sweetmail.utils;

import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.HandlerList;
import org.bukkit.event.Listener;
import org.bukkit.event.player.AsyncPlayerChatEvent;
import org.bukkit.event.player.PlayerKickEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.player.PlayerTeleportEvent;
import org.bukkit.plugin.java.JavaPlugin;
import top.mrxiaom.sweetmail.SweetMail;

import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Consumer;

import static top.mrxiaom.sweetmail.func.AbstractPluginHolder.t;

public class ChatPrompter implements Listener {
    private static final Map<UUID, ChatPrompter> processing = new ConcurrentHashMap<>();
    public static boolean isProcessing(Player player) {
        return processing.containsKey(player.getUniqueId());
    }
    public static void submit(Player player, String content) {
        ChatPrompter prompter = processing.remove(player.getUniqueId());
        if (prompter != null) {
            HandlerList.unregisterAll(prompter);
            prompter.submitPrompt(content);
        }
    }
    Player player;
    Consumer<String> success;
    Runnable fail;
    String cancelPrompt;
    private ChatPrompter() {
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onPlayerChat(AsyncPlayerChatEvent e) {
        if (!e.getPlayer().getUniqueId().equals(player.getUniqueId())) {
            return;
        }
        processing.remove(player.getUniqueId(), this);
        e.setCancelled(true);
        HandlerList.unregisterAll(this);
        String message = e.getMessage();
        e.setMessage("");
        e.setFormat("");
        SweetMail instance = SweetMail.getInstance();
        if (instance != null && instance.isEnabled()) {
            instance.getScheduler().runAtEntity(player, p -> {
                if (p.isOnline()) {
                    submitPrompt(message);
                }
            });
        } else {
            submitPrompt(message);
        }
    }

    private void submitPrompt(String message) {
        if (message.equalsIgnoreCase(cancelPrompt)) {
            if (fail != null) fail.run();
        } else {
            if (success != null) success.accept(message);
        }
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onTeleport(PlayerTeleportEvent e) {
        if (!e.getPlayer().getUniqueId().equals(player.getUniqueId())) {
            return;
        }
        processing.remove(player.getUniqueId(), this);
        HandlerList.unregisterAll(this);
    }

    @EventHandler
    public void onPlayerQuit(PlayerQuitEvent e) {
        if (!e.getPlayer().getUniqueId().equals(player.getUniqueId())) {
            return;
        }
        processing.remove(player.getUniqueId(), this);
        HandlerList.unregisterAll(this);
    }

    @EventHandler
    public void onPlayerKick(PlayerKickEvent e) {
        if (!e.getPlayer().getUniqueId().equals(player.getUniqueId())) {
            return;
        }
        processing.remove(player.getUniqueId(), this);
        HandlerList.unregisterAll(this);
    }

    public static void prompt(JavaPlugin plugin, Player player, String tips, String cancelPrompt, Consumer<String> successCallback, Runnable failCallback) {
        ChatPrompter prompter = new ChatPrompter();
        prompter.player = player;
        prompter.cancelPrompt = cancelPrompt;
        prompter.success = successCallback;
        prompter.fail = failCallback;
        if (processing.putIfAbsent(player.getUniqueId(), prompter) != null) return;
        t(player, tips);
        Bukkit.getPluginManager().registerEvents(prompter, plugin);
    }
}
