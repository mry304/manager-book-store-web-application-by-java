package com.bittercode.service.impl;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.logging.Level;
import java.util.logging.Logger;

import com.bittercode.constant.ResponseCode;
import com.bittercode.constant.db.ConsignmentDBConstants;
import com.bittercode.model.AdminNotification;
import com.bittercode.model.StoreException;
import com.bittercode.service.AdminNotificationService;
import com.bittercode.util.DBUtil;

/**
 * Triển khai AdminNotificationService sử dụng JDBC thuần.
 */
public class AdminNotificationServiceImpl implements AdminNotificationService {
    private static final Logger LOGGER = Logger.getLogger(AdminNotificationServiceImpl.class.getName());

    @Override
    public long countUnread() throws StoreException {
        String sql = "SELECT COUNT(*) FROM " + ConsignmentDBConstants.TABLE_ADMIN_NOTIFICATIONS
                + " WHERE is_read = 0";
        try (Connection con = DBUtil.getConnection();
             PreparedStatement ps = con.prepareStatement(sql);
             ResultSet rs = ps.executeQuery()) {
            return rs.next() ? rs.getLong(1) : 0L;
        } catch (SQLException e) {
            LOGGER.log(Level.SEVERE, "Error counting unread admin notifications", e);
            throw new StoreException(ResponseCode.INTERNAL_SERVER_ERROR);
        }
    }

    @Override
    public List<AdminNotification> listRecent(int limit) throws StoreException {
        int safeLimit = Math.max(1, limit);
        String sql = "SELECT id, type, ref_id, message, is_read, created_at FROM "
                + ConsignmentDBConstants.TABLE_ADMIN_NOTIFICATIONS
                + " ORDER BY created_at DESC, id DESC LIMIT ?";
        List<AdminNotification> notifications = new ArrayList<>();
        try (Connection con = DBUtil.getConnection();
             PreparedStatement ps = con.prepareStatement(sql)) {
            ps.setInt(1, safeLimit);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    AdminNotification item = new AdminNotification();
                    item.setId(rs.getLong("id"));
                    item.setType(rs.getString("type"));
                    item.setRefId(rs.getString("ref_id"));
                    item.setMessage(rs.getString("message"));
                    item.setRead(rs.getBoolean("is_read"));
                    item.setCreatedAt(rs.getTimestamp("created_at"));
                    notifications.add(item);
                }
            }
            return notifications;
        } catch (SQLException e) {
            LOGGER.log(Level.SEVERE, "Error listing recent admin notifications", e);
            throw new StoreException(ResponseCode.INTERNAL_SERVER_ERROR);
        }
    }

    @Override
    public int markReadByRef(String type, String refId) throws StoreException {
        if (type == null || type.trim().isEmpty() || refId == null || refId.trim().isEmpty()) {
            return 0;
        }
        String sql = "UPDATE " + ConsignmentDBConstants.TABLE_ADMIN_NOTIFICATIONS
                + " SET is_read = 1 WHERE type = ? AND ref_id = ? AND is_read = 0";
        try (Connection con = DBUtil.getConnection();
             PreparedStatement ps = con.prepareStatement(sql)) {
            ps.setString(1, type.trim());
            ps.setString(2, refId.trim());
            return ps.executeUpdate();
        } catch (SQLException e) {
            LOGGER.log(Level.SEVERE, "Error marking admin notifications read", e);
            throw new StoreException(ResponseCode.INTERNAL_SERVER_ERROR);
        }
    }

    @Override
    public boolean existsByTypeAndRef(Connection con, String type, String refId) throws StoreException {
        if (con == null) {
            throw new StoreException(ResponseCode.BAD_REQUEST);
        }
        if (isBlank(type) || isBlank(refId)) {
            return false;
        }
        String sql = "SELECT 1 FROM " + ConsignmentDBConstants.TABLE_ADMIN_NOTIFICATIONS
                + " WHERE type = ? AND ref_id = ? LIMIT 1";
        try (PreparedStatement ps = con.prepareStatement(sql)) {
            ps.setString(1, type.trim());
            ps.setString(2, refId.trim());
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next();
            }
        } catch (SQLException e) {
            LOGGER.log(Level.SEVERE, "Error checking admin notification existence", e);
            throw new StoreException(ResponseCode.INTERNAL_SERVER_ERROR);
        }
    }

    @Override
    public boolean createIfNotExists(Connection con, String type, String refId, String message) throws StoreException {
        if (con == null) {
            throw new StoreException(ResponseCode.BAD_REQUEST);
        }
        if (isBlank(type) || isBlank(refId)) {
            return false;
        }
        String cleanType = type.trim();
        String cleanRefId = refId.trim();
        if (existsByTypeAndRef(con, cleanType, cleanRefId)) {
            return false;
        }
        String safeMessage = message == null ? "" : message.trim();
        if (safeMessage.length() > 500) {
            safeMessage = safeMessage.substring(0, 500);
        }
        String sql = "INSERT INTO " + ConsignmentDBConstants.TABLE_ADMIN_NOTIFICATIONS
                + " (type, ref_id, message, is_read) VALUES (?, ?, ?, 0)";
        try (PreparedStatement ps = con.prepareStatement(sql)) {
            ps.setString(1, cleanType);
            ps.setString(2, cleanRefId);
            ps.setString(3, safeMessage);
            return ps.executeUpdate() == 1;
        } catch (SQLException e) {
            LOGGER.log(Level.SEVERE, "Error inserting deduplicated admin notification", e);
            throw new StoreException(ResponseCode.INTERNAL_SERVER_ERROR);
        }
    }

    @Override
    public List<AdminNotification> listPage(boolean unreadOnly, int limit, int offset) throws StoreException {
        int safeLimit = Math.max(1, limit);
        int safeOffset = Math.max(0, offset);
        String sql = "SELECT id, type, ref_id, message, is_read, created_at FROM "
                + ConsignmentDBConstants.TABLE_ADMIN_NOTIFICATIONS
                + (unreadOnly ? " WHERE is_read = 0" : "")
                + " ORDER BY created_at DESC, id DESC LIMIT ? OFFSET ?";
        List<AdminNotification> list = new ArrayList<>();
        try (Connection con = DBUtil.getConnection();
             PreparedStatement ps = con.prepareStatement(sql)) {
            ps.setInt(1, safeLimit);
            ps.setInt(2, safeOffset);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    list.add(mapRow(rs));
                }
            }
            return list;
        } catch (SQLException e) {
            LOGGER.log(Level.SEVERE, "Error listing paginated admin notifications", e);
            throw new StoreException(ResponseCode.INTERNAL_SERVER_ERROR);
        }
    }

    @Override
    public boolean markRead(long id) throws StoreException {
        if (id <= 0) {
            return false;
        }
        String updateSql = "UPDATE " + ConsignmentDBConstants.TABLE_ADMIN_NOTIFICATIONS
                + " SET is_read = 1 WHERE id = ? AND is_read = 0";
        String existsSql = "SELECT 1 FROM " + ConsignmentDBConstants.TABLE_ADMIN_NOTIFICATIONS
                + " WHERE id = ? LIMIT 1";
        try (Connection con = DBUtil.getConnection()) {
            try (PreparedStatement ps = con.prepareStatement(updateSql)) {
                ps.setLong(1, id);
                if (ps.executeUpdate() > 0) {
                    return true;
                }
            }
            try (PreparedStatement checkPs = con.prepareStatement(existsSql)) {
                checkPs.setLong(1, id);
                try (ResultSet rs = checkPs.executeQuery()) {
                    return rs.next();
                }
            }
        } catch (SQLException e) {
            LOGGER.log(Level.SEVERE, "Error marking admin notification as read: id=" + id, e);
            throw new StoreException(ResponseCode.INTERNAL_SERVER_ERROR);
        }
    }

    @Override
    public int markAllRead(Connection con) throws StoreException {
        if (con == null) {
            throw new StoreException(ResponseCode.BAD_REQUEST);
        }
        String sql = "UPDATE " + ConsignmentDBConstants.TABLE_ADMIN_NOTIFICATIONS
                + " SET is_read = 1 WHERE is_read = 0";
        try (PreparedStatement ps = con.prepareStatement(sql)) {
            return ps.executeUpdate();
        } catch (SQLException e) {
            LOGGER.log(Level.SEVERE, "Error marking all admin notifications as read", e);
            throw new StoreException(ResponseCode.INTERNAL_SERVER_ERROR);
        }
    }

    @Override
    public int markAllRead() throws StoreException {
        try (Connection con = DBUtil.getConnection()) {
            boolean previousAutoCommit = con.getAutoCommit();
            con.setAutoCommit(false);
            try {
                int updated = markAllRead(con);
                con.commit();
                return updated;
            } catch (SQLException | StoreException e) {
                try {
                    con.rollback();
                } catch (SQLException rollbackEx) {
                    LOGGER.log(Level.WARNING, "Rollback failed after markAllRead error", rollbackEx);
                }
                if (e instanceof StoreException) {
                    throw (StoreException) e;
                }
                LOGGER.log(Level.SEVERE, "Error committing markAllRead", e);
                throw new StoreException(ResponseCode.INTERNAL_SERVER_ERROR);
            } finally {
                try {
                    con.setAutoCommit(previousAutoCommit);
                } catch (SQLException resetEx) {
                    LOGGER.log(Level.WARNING, "Failed to restore autoCommit after markAllRead", resetEx);
                }
            }
        } catch (SQLException e) {
            LOGGER.log(Level.SEVERE, "Error opening connection for markAllRead", e);
            throw new StoreException(ResponseCode.INTERNAL_SERVER_ERROR);
        }
    }

    @Override
    public long countUnreadConsignment() throws StoreException {
        String sql = "SELECT COUNT(*) FROM " + ConsignmentDBConstants.TABLE_ADMIN_NOTIFICATIONS
                + " WHERE is_read = 0 AND type LIKE 'CONSIGNMENT!_%' ESCAPE '!'";
        try (Connection con = DBUtil.getConnection();
             PreparedStatement ps = con.prepareStatement(sql);
             ResultSet rs = ps.executeQuery()) {
            return rs.next() ? rs.getLong(1) : 0L;
        } catch (SQLException e) {
            LOGGER.log(Level.SEVERE, "Error counting unread consignment notifications", e);
            throw new StoreException(ResponseCode.INTERNAL_SERVER_ERROR);
        }
    }

    private AdminNotification mapRow(ResultSet rs) throws SQLException {
        AdminNotification item = new AdminNotification();
        item.setId(rs.getLong("id"));
        item.setType(rs.getString("type"));
        item.setRefId(rs.getString("ref_id"));
        item.setMessage(rs.getString("message"));
        item.setRead(rs.getBoolean("is_read"));
        item.setCreatedAt(rs.getTimestamp("created_at"));
        return item;
    }

    private boolean isBlank(String value) {
        return value == null || value.trim().isEmpty();
    }
}
