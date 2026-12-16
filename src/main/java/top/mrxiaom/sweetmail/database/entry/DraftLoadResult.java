package top.mrxiaom.sweetmail.database.entry;

import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

public class DraftLoadResult {
    public enum Status {
        FOUND,
        NOT_FOUND,
        ERROR
    }

    private static final DraftLoadResult NOT_FOUND_INSTANCE = new DraftLoadResult(Status.NOT_FOUND, null);
    private static final DraftLoadResult ERROR_INSTANCE = new DraftLoadResult(Status.ERROR, null);

    public final Status status;
    @Nullable
    public final DraftRecord record;

    private DraftLoadResult(@NotNull Status status, @Nullable DraftRecord record) {
        this.status = status;
        this.record = record;
    }

    public static DraftLoadResult found(@NotNull DraftRecord record) {
        return new DraftLoadResult(Status.FOUND, record);
    }

    public static DraftLoadResult notFound() {
        return NOT_FOUND_INSTANCE;
    }

    public static DraftLoadResult error() {
        return ERROR_INSTANCE;
    }

    public boolean isFound() {
        return status == Status.FOUND && record != null;
    }

    public boolean isNotFound() {
        return status == Status.NOT_FOUND;
    }

    public boolean isError() {
        return status == Status.ERROR;
    }
}
