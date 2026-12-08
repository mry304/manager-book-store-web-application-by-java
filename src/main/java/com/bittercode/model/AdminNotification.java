package com.bittercode.model;

import java.io.Serializable;
import java.sql.Timestamp;

/**
 * POJO ánh xạ bảng admin_notifications.
 */
public class AdminNotification implements Serializable {
    private static final long serialVersionUID = 1L;

    private long id;
    private String type;
    private String refId;
    private String message;
    private boolean read;
    private Timestamp createdAt;

    public AdminNotification() {
    }

    public long getId() {
        return id;
    }

    public void setId(long id) {
        this.id = id;
    }

    public String getType() {
        return type;
    }

    public void setType(String type) {
        this.type = type;
    }

    public String getRefId() {
        return refId;
    }

    public void setRefId(String refId) {
        this.refId = refId;
    }

    public String getMessage() {
        return message;
    }

    public void setMessage(String message) {
        this.message = message;
    }

    public boolean isRead() {
        return read;
    }

    public void setRead(boolean read) {
        this.read = read;
    }

    public Timestamp getCreatedAt() {
        return createdAt;
    }

    public void setCreatedAt(Timestamp createdAt) {
        this.createdAt = createdAt;
    }
}
