package top.mrxiaom.sweetmail.gui;

import org.bukkit.entity.Player;
import org.bukkit.inventory.Inventory;
import org.jetbrains.annotations.NotNull;
import top.mrxiaom.sweetmail.Messages;
import top.mrxiaom.sweetmail.SweetMail;
import top.mrxiaom.sweetmail.func.AbstractPluginHolder;
import top.mrxiaom.sweetmail.func.DraftManager;
import top.mrxiaom.sweetmail.func.data.Draft;

public abstract class AbstractDraftGui extends AbstractPluginHolder implements IGui {
    protected final Player player;
    protected Draft draft;
    protected boolean busy = false;
    protected final Runnable reopen;
    protected Inventory created;

    public AbstractDraftGui(SweetMail plugin, Player player) {
        super(plugin);
        this.player = player;
        this.draft = DraftManager.inst().getCachedDraft(player);
        this.reopen = () -> plugin.getScheduler().runAtEntity(this.player, p -> {
            if (p.isOnline()) {
                open();
            }
        });
    }

    @Override
    public void open() {
        if (draft != null) {
            plugin.getScheduler().runAtEntity(player, p -> {
                if (p.isOnline()) {
                    plugin.getGuiManager().openGui(this);
                }
            });
            return;
        }
        if (busy) return;
        busy = true;
        DraftManager.inst().loadDraftAsync(player, (loaded, error) -> {
            busy = false;
            if (!player.isOnline()) return;
            if (error || loaded == null) {
                DraftManager.inst().sendMessageIfNotEmpty(player, Messages.Draft.database_error.str());
                return;
            }
            this.draft = loaded;
            plugin.getGuiManager().openGui(this);
        });
    }

    @NotNull
    @Override
    public Inventory getInventory() {
        return created;
    }

    public Draft getDraft() {
        return draft;
    }

    @Override
    public Player getPlayer() {
        return player;
    }
}
