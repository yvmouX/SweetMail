package top.mrxiaom.sweetmail.database.entry;

import org.jetbrains.annotations.NotNull;

public class DraftSaveResult {
    public enum Status {
        SUCCESS,
        CONFLICT,
        ERROR
    }

    private static final DraftSaveResult CONFLICT_INSTANCE = new DraftSaveResult(Status.CONFLICT, -1L);
    private static final DraftSaveResult ERROR_INSTANCE = new DraftSaveResult(Status.ERROR, -1L);

    public final Status status;
    public final long newVersion;

    private DraftSaveResult(@NotNull Status status, long newVersion) {
        this.status = status;
        this.newVersion = newVersion;
    }

    public static DraftSaveResult success(long newVersion) {
        return new DraftSaveResult(Status.SUCCESS, newVersion);
    }

    public static DraftSaveResult conflict() {
        return CONFLICT_INSTANCE;
    }

    public static DraftSaveResult error() {
        return ERROR_INSTANCE;
    }

    public boolean isSuccess() {
        return status == Status.SUCCESS;
    }

    public boolean isConflict() {
        return status == Status.CONFLICT;
    }

    public boolean isError() {
        return status == Status.ERROR;
    }
}
