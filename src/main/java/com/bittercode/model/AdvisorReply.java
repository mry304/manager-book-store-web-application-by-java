package com.bittercode.model;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * Kết quả trả về từ BookAdvisorService.advise(...).
 */
public final class AdvisorReply {

    private final String text;
    private final List<BookCard> books;
    private final boolean usedFallback;
    private final Integer totalTokens;
    private final String requestId;

    public AdvisorReply(String text, List<BookCard> books, boolean usedFallback,
                        Integer totalTokens, String requestId) {
        this.text = text != null ? text : "";
        this.books = books != null
                ? Collections.unmodifiableList(new ArrayList<>(books))
                : Collections.emptyList();
        this.usedFallback = usedFallback;
        this.totalTokens = totalTokens;
        this.requestId = requestId;
    }

    public String getText() {
        return text;
    }

    public List<BookCard> getBooks() {
        return books;
    }

    public boolean isUsedFallback() {
        return usedFallback;
    }

    public Integer getTotalTokens() {
        return totalTokens;
    }

    public String getRequestId() {
        return requestId;
    }
}
