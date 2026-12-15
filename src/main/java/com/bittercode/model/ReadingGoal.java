package com.bittercode.model;

import java.io.Serializable;
import java.time.LocalDateTime;

/**
 * Model đại diện mục tiêu số cuốn sách đọc trong năm của khách hàng (bảng reading_goals).
 */
public class ReadingGoal implements Serializable {
    private static final long serialVersionUID = 1L;

    private long id;
    private String username;
    private int goalYear;
    private int targetBooks;
    private int completedBooks;
    private LocalDateTime createdAt;
    private LocalDateTime updatedAt;

    public ReadingGoal() {
    }

    public ReadingGoal(long id, String username, int goalYear, int targetBooks, int completedBooks,
                       LocalDateTime createdAt, LocalDateTime updatedAt) {
        this.id = id;
        this.username = username;
        this.goalYear = goalYear;
        this.targetBooks = targetBooks;
        this.completedBooks = completedBooks;
        this.createdAt = createdAt;
        this.updatedAt = updatedAt;
    }

    public long getId() {
        return id;
    }

    public void setId(long id) {
        this.id = id;
    }

    public String getUsername() {
        return username;
    }

    public void setUsername(String username) {
        this.username = username;
    }

    public int getGoalYear() {
        return goalYear;
    }

    public void setGoalYear(int goalYear) {
        this.goalYear = goalYear;
    }

    public int getTargetBooks() {
        return targetBooks;
    }

    public void setTargetBooks(int targetBooks) {
        this.targetBooks = targetBooks;
    }

    public int getCompletedBooks() {
        return completedBooks;
    }

    public void setCompletedBooks(int completedBooks) {
        this.completedBooks = completedBooks;
    }

    public LocalDateTime getCreatedAt() {
        return createdAt;
    }

    public void setCreatedAt(LocalDateTime createdAt) {
        this.createdAt = createdAt;
    }

    public LocalDateTime getUpdatedAt() {
        return updatedAt;
    }

    public void setUpdatedAt(LocalDateTime updatedAt) {
        this.updatedAt = updatedAt;
    }

    public boolean isReached() {
        return targetBooks > 0 && completedBooks >= targetBooks;
    }
}
