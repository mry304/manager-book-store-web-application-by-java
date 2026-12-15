package com.bittercode.model;

/**
 * Trạng thái đọc sách suy ra hoàn toàn từ progress_percent (0..100), KHÔNG lưu trong CSDL.
 */
public enum ReadingStatus {
    NOT_STARTED("Chưa đọc"),
    READING("Đang đọc"),
    FINISHED("Đã đọc");

    private final String displayName;

    ReadingStatus(String displayName) {
        this.displayName = displayName;
    }

    public String getDisplayName() {
        return displayName;
    }

    public static ReadingStatus fromProgress(int progressPercent) {
        if (progressPercent <= 0) {
            return NOT_STARTED;
        }
        if (progressPercent >= 100) {
            return FINISHED;
        }
        return READING;
    }
}
