package com.bittercode.service;

import java.sql.Connection;
import java.util.List;
import java.util.Map;
import java.util.Set;

import com.bittercode.model.StoreException;
import com.bittercode.model.UsedBook;

/**
 * Service quản lý quy trình ký gửi sách cũ.
 */
public interface ConsignmentService {

    /** Cặp (barcode, quantity) đại diện cho một dòng sách trong yêu cầu đặt hàng. */
    final class PurchaseLine {
        private final String barcode;
        private final int quantity;

        public PurchaseLine(String barcode, int quantity) {
            this.barcode = barcode;
            this.quantity = quantity;
        }

        public String getBarcode() {
            return barcode;
        }

        public int getQuantity() {
            return quantity;
        }
    }

    /** Khách gửi yêu cầu ký gửi mới (tạo used_books, used_book_images và admin_notifications trong 1 transaction). */
    long submit(String username, String title, String author, String publisher, String description,
                int originalPrice, int resalePrice, int conditionPercent, List<String> imageFileNames)
            throws StoreException;

    /** Lấy danh sách yêu cầu ký gửi của một khách hàng. */
    List<UsedBook> listByConsignor(String username) throws StoreException;

    /** Lấy chi tiết yêu cầu ký gửi nếu đúng chủ sở hữu; trả null nếu không tồn tại hoặc không phải chủ. */
    UsedBook getByIdForOwner(long id, String username) throws StoreException;

    /** Lấy danh sách yêu cầu ký gửi cho Admin (hỗ trợ lọc trạng thái và phân trang). */
    List<UsedBook> listForAdmin(String statusFilter, int limit, int offset) throws StoreException;

    /** Lấy chi tiết yêu cầu ký gửi theo id. */
    UsedBook getById(long id) throws StoreException;

    /** Admin duyệt ký gửi: tạo sách mới trong bảng books (quantity=1) và chuyển trạng thái LISTED. */
    boolean approve(long id, String adminUsername) throws StoreException;

    /** Admin từ chối ký gửi với lý do tối thiểu 10 ký tự. */
    boolean reject(long id, String adminUsername, String reason) throws StoreException;

    /** Admin yêu cầu bổ sung thông tin (ghi chú >= 10 ký tự, đặt hạn bổ sung +7 ngày). */
    boolean requestMoreInfo(long id, String adminUsername, String note) throws StoreException;

    /** Khách hàng phản hồi yêu cầu bổ sung thông tin khi chưa quá hạn, đưa về PENDING_REVIEW và báo Admin. */
    boolean respondToInfoRequest(long id, String username, String title, String author, String publisher,
                                 String description, int originalPrice, int resalePrice, int conditionPercent,
                                 List<String> newImageFileNames) throws StoreException;

    /** Đánh dấu REJECTED cho các yêu cầu NEED_MORE_INFO đã quá hạn bổ sung; có thể chạy lại an toàn. */
    int expireOverdueInfoRequests() throws StoreException;

    /** Đánh dấu SOLD cho các sách ký gửi đang LISTED thuộc đơn hàng (tham gia transaction của caller). */
    int markSoldForOrder(Connection con, String orderId) throws StoreException;

    /** Đưa sách ký gửi SOLD của đơn hàng trở lại LISTED khi đơn bị hủy sau xác nhận (tham gia transaction của caller). */
    int relistForOrder(Connection con, String orderId) throws StoreException;

    /**
     * Kiểm tra và khóa các dòng sách ký gửi trong giao dịch tạo đơn của bên gọi (không commit/rollback/đóng con).
     */
    void assertUsedBooksPurchasable(Connection con, String username, List<PurchaseLine> lines) throws StoreException;

    /**
     * Lấy thông tin công khai (id, book_barcode, condition_percent, description, status) cho các sách ký gửi LISTED.
     */
    Map<String, UsedBook> findListedByBarcodes(List<String> barcodes) throws StoreException;

    /** Kiểm tra một barcode có thuộc sách ký gửi trong used_books hay không. */
    boolean isConsignedBookBarcode(String barcode) throws StoreException;

    /** Lọc tập các barcode thuộc bảng used_books trong một lần truy vấn. */
    Set<String> findUsedBookBarcodes(List<String> barcodes) throws StoreException;
}
