package com.bittercode.service;

import java.sql.Connection;
import java.util.List;

import com.bittercode.model.AdminNotification;
import com.bittercode.model.StoreException;

/**
 * Service quản lý thông báo dành cho quản trị viên (bảng admin_notifications).
 */
public interface AdminNotificationService {

    /** Đếm số lượng thông báo chưa đọc. */
    long countUnread() throws StoreException;

    /** Lấy danh sách thông báo gần nhất theo giới hạn. */
    List<AdminNotification> listRecent(int limit) throws StoreException;

    /** Đánh dấu đã đọc các thông báo khớp cả type và refId; trả về số dòng được cập nhật. */
    int markReadByRef(String type, String refId) throws StoreException;

    /** Kiểm tra đã tồn tại thông báo theo cặp (type, refId) trong transaction của bên gọi. */
    boolean existsByTypeAndRef(Connection con, String type, String refId) throws StoreException;

    /**
     * Chèn thông báo admin mới nếu chưa tồn tại cặp (type, refId), tham gia transaction của bên gọi
     * (không tự commit, rollback hay đóng Connection).
     */
    boolean createIfNotExists(Connection con, String type, String refId, String message) throws StoreException;

    List<AdminNotification> listPage(boolean unreadOnly, int limit, int offset) throws StoreException;

    boolean markRead(long id) throws StoreException;

    int markAllRead(Connection con) throws StoreException;

    int markAllRead() throws StoreException;

    long countUnreadConsignment() throws StoreException;
}
