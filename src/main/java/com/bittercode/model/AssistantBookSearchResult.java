package com.bittercode.model;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * Kết quả tìm sách cho Trợ lý AI, kèm cờ fallback (true nếu là sách dự phòng BESTSELLER/NEW).
 */
public final class AssistantBookSearchResult {

    private final List<AssistantBookSummary> books;
    private final boolean fallback;
    private final List<String> keywords;

    public AssistantBookSearchResult(List<AssistantBookSummary> books, boolean fallback, List<String> keywords) {
        this.books = books != null
                ? Collections.unmodifiableList(new ArrayList<>(books))
                : Collections.emptyList();
        this.fallback = fallback;
        this.keywords = keywords != null
                ? Collections.unmodifiableList(new ArrayList<>(keywords))
                : Collections.emptyList();
    }

    public List<AssistantBookSummary> getBooks() {
        return books;
    }

    public boolean isFallback() {
        return fallback;
    }

    public List<String> getKeywords() {
        return keywords;
    }
}
