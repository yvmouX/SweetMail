package top.mrxiaom.sweetmail.database.entry;

import org.jetbrains.annotations.NotNull;

public class DraftRecord {
    public final String player;
    public final String data;
    public final long version;
    public final long updatedAt;

    public DraftRecord(@NotNull String player, @NotNull String data, long version, long updatedAt) {
        this.player = player;
        this.data = data;
        this.version = version;
        this.updatedAt = updatedAt;
    }
}
