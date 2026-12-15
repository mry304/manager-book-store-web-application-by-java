package com.bittercode.model;

import java.io.Serializable;
import java.time.LocalDateTime;

/**
 * Model đại diện một kệ sách tùy chỉnh trong tủ sách ảo của khách hàng (bảng bookshelf_shelves).
 */
public class VirtualShelf implements Serializable {
    private static final long serialVersionUID = 1L;

    private long id;
    private String username;
    private String name;
    private int sortOrder;
    private String woodTheme;
    private LocalDateTime createdAt;
    private LocalDateTime updatedAt;

    public VirtualShelf() {
    }

    public VirtualShelf(long id, String username, String name, int sortOrder, String woodTheme,
                        LocalDateTime createdAt, LocalDateTime updatedAt) {
        this.id = id;
        this.username = username;
        this.name = name;
        this.sortOrder = sortOrder;
        this.woodTheme = woodTheme;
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

    public String getName() {
        return name;
    }

    public void setName(String name) {
        this.name = name;
    }

    public int getSortOrder() {
        return sortOrder;
    }

    public void setSortOrder(int sortOrder) {
        this.sortOrder = sortOrder;
    }

    public String getWoodTheme() {
        return woodTheme;
    }

    public void setWoodTheme(String woodTheme) {
        this.woodTheme = woodTheme;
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
}
