package com.bittercode.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.bittercode.model.BookshelfItem;
import com.bittercode.model.ReadingGoal;
import com.bittercode.model.ReadingStatus;
import com.bittercode.model.StoreException;
import com.bittercode.model.VirtualShelf;
import com.bittercode.service.BookshelfService.BookshelfSnapshot;
import com.bittercode.service.BookshelfService.ProgressUpdateResult;
import com.bittercode.service.impl.BookshelfServiceImpl;
import com.bittercode.util.DBUtil;

/**
 * Kiểm thử tích hợp CSDL cho BookshelfServiceImpl trên MySQL thật.
 * - Dữ liệu thử dùng tiền tố riêng: user "T_BS_", đơn "T_BS_ORD_", sách "TBS-" và "UB-TBS-".
 * - Dọn sạch toàn bộ dữ liệu thử trong @AfterEach (tuân thủ thứ tự FK ON DELETE RESTRICT).
 *
 * Cách chạy:
 *   mvn test -Dtest=BookshelfServiceImplDbTest
 */
class BookshelfServiceImplDbTest {

    private static final String USER_PREFIX = "T_BS_";
    private static final String ORDER_PREFIX = "T_BS_ORD_";
    private static final String BOOK_PREFIX = "TBS-";
    private static final String USED_BOOK_PREFIX = "UB-TBS-";

    private BookshelfServiceImpl service;
    private String userA;
    private String userB;
    private String suffix;

    @BeforeEach
    void setUp() throws Exception {
        Clock fixedClock = Clock.fixed(Instant.parse("2026-06-15T08:00:00Z"), BookshelfService.VIETNAM_ZONE);
        service = new BookshelfServiceImpl(fixedClock);
        suffix = UUID.randomUUID().toString().substring(0, 8);
        userA = USER_PREFIX + "A_" + suffix;
        userB = USER_PREFIX + "B_" + suffix;
        insertTestUser(userA);
        insertTestUser(userB);
    }

    @AfterEach
    void tearDown() {
        try (Connection con = DBUtil.getConnection()) {
            // Xóa theo đúng thứ tự tránh lỗi FK ON DELETE RESTRICT tới books(barcode)
            execUpdate(con, "DELETE FROM bookshelf_items WHERE username LIKE ?", USER_PREFIX + "%");
            execUpdate(con, "DELETE FROM bookshelf_shelves WHERE username LIKE ?", USER_PREFIX + "%");
            execUpdate(con, "DELETE FROM reading_goals WHERE username LIKE ?", USER_PREFIX + "%");
            execUpdate(con, "DELETE FROM order_details WHERE order_id LIKE ?", ORDER_PREFIX + "%");
            execUpdate(con, "DELETE FROM orders WHERE order_id LIKE ?", ORDER_PREFIX + "%");
            execUpdate(con, "DELETE FROM books WHERE barcode LIKE ? OR barcode LIKE ?",
                    BOOK_PREFIX + "%", USED_BOOK_PREFIX + "%");
            execUpdate(con, "DELETE FROM users WHERE username LIKE ?", USER_PREFIX + "%");
        } catch (Exception ignored) {
            // Không che khuất lỗi assertion nếu có
        }
    }

    @Test
    @DisplayName("Đồng bộ lazy chỉ lấy đơn COMPLETED, gộp DISTINCT barcode, chạy 2 lần không trùng, hiện sách INACTIVE và UB-")
    void testLazySyncCompletedOnlyDistinctIdempotentInactiveAndConsigned() throws Exception {
        String bookActive = BOOK_PREFIX + "ACT_" + suffix;
        String bookInactive = BOOK_PREFIX + "INA_" + suffix;
        String bookConsigned = USED_BOOK_PREFIX + suffix;
        String bookPending = BOOK_PREFIX + "PEN_" + suffix;
        String bookConfirmed = BOOK_PREFIX + "CNF_" + suffix;
        String bookCancelled = BOOK_PREFIX + "CAN_" + suffix;

        insertTestBook(bookActive, "Sách Đang Bán", "TG 1", "ACTIVE");
        insertTestBook(bookInactive, "Sách Ngừng Bán", "TG 2", "INACTIVE");
        insertTestBook(bookConsigned, "Sách Ký Gửi Cũ", "TG 3", "ACTIVE");
        insertTestBook(bookPending, "Sách Đơn Pending", "TG 4", "ACTIVE");
        insertTestBook(bookConfirmed, "Sách Đơn Confirmed", "TG 5", "ACTIVE");
        insertTestBook(bookCancelled, "Sách Đơn Cancelled", "TG 6", "ACTIVE");

        // 2 đơn COMPLETED mua trùng bookActive (quantity > 1) + bookInactive + bookConsigned
        String ordComp1 = ORDER_PREFIX + "C1_" + suffix;
        String ordComp2 = ORDER_PREFIX + "C2_" + suffix;
        insertTestOrder(ordComp1, userA, "COMPLETED", 300000);
        insertTestOrderDetail(ordComp1, bookActive, 2, 200000);
        insertTestOrderDetail(ordComp1, bookInactive, 1, 100000);

        insertTestOrder(ordComp2, userA, "COMPLETED", 200000);
        insertTestOrderDetail(ordComp2, bookActive, 1, 100000);
        insertTestOrderDetail(ordComp2, bookConsigned, 1, 100000);

        // Các đơn chưa hoàn thành hoặc đã hủy -> KHÔNG được đồng bộ
        String ordPen = ORDER_PREFIX + "P_" + suffix;
        String ordCnf = ORDER_PREFIX + "F_" + suffix;
        String ordCan = ORDER_PREFIX + "X_" + suffix;
        insertTestOrder(ordPen, userA, "PENDING", 100000);
        insertTestOrderDetail(ordPen, bookPending, 1, 100000);
        insertTestOrder(ordCnf, userA, "CONFIRMED", 100000);
        insertTestOrderDetail(ordCnf, bookConfirmed, 1, 100000);
        insertTestOrder(ordCan, userA, "CANCELLED", 100000);
        insertTestOrderDetail(ordCan, bookCancelled, 1, 100000);

        // Chạy đồng bộ lần 1: khách mới có 3 sách COMPLETED -> tự tạo "Kệ của tôi" (oak) chứa đủ 3 sách (position 0..2), kho rỗng
        BookshelfSnapshot snap1 = service.syncAndLoadSnapshot(userA);
        assertEquals(1, snap1.getShelves().size(), "Lần đồng bộ đầu phải tạo sẵn 1 kệ mặc định");
        VirtualShelf defaultShelf = snap1.getShelves().get(0);
        assertEquals(BookshelfServiceImpl.DEFAULT_FIRST_SHELF_NAME, defaultShelf.getName());
        assertEquals(BookshelfServiceImpl.DEFAULT_FIRST_SHELF_THEME, defaultShelf.getWoodTheme());
        assertEquals(3, snap1.getItems().size());

        Map<String, BookshelfItem> byBarcode = new HashMap<>();
        for (int i = 0; i < snap1.getItems().size(); i++) {
            BookshelfItem item = snap1.getItems().get(i);
            byBarcode.put(item.getBookBarcode(), item);
            assertEquals(defaultShelf.getId(), item.getShelfId(), "Lần đồng bộ đầu phải xếp sách lên 'Kệ của tôi'");
            assertEquals(i, item.getPosition(), "Position trên kệ mặc định phải liền mạch 0..n-1");
            assertEquals(0, item.getProgressPercent());
            assertEquals(ReadingStatus.NOT_STARTED, item.getReadingStatus());
        }

        assertTrue(byBarcode.containsKey(bookActive));
        assertTrue(byBarcode.containsKey(bookInactive), "Sách INACTIVE vẫn phải hiện trên tủ");
        assertTrue(byBarcode.containsKey(bookConsigned));
        assertFalse(byBarcode.containsKey(bookPending));
        assertFalse(byBarcode.containsKey(bookConfirmed));
        assertFalse(byBarcode.containsKey(bookCancelled));

        assertTrue(byBarcode.get(bookConsigned).isConsigned(), "Sách UB- phải có isConsigned = true");
        assertFalse(byBarcode.get(bookActive).isConsigned());

        // Chạy đồng bộ lần 2 liên tiếp -> không tạo thêm kệ và không sinh trùng sách
        BookshelfSnapshot snap2 = service.syncAndLoadSnapshot(userA);
        assertEquals(1, snap2.getShelves().size(), "Lần đồng bộ thứ hai không được tạo thêm kệ");
        assertEquals(3, snap2.getItems().size());
        for (int i = 0; i < snap2.getItems().size(); i++) {
            assertEquals(i, snap2.getItems().get(i).getPosition(), "Position phải liền mạch 0..n-1");
        }
    }

    @Test
    @DisplayName("Khách không có sách COMPLETED -> KHÔNG tạo kệ rỗng; đã có kệ hoặc đã có sách (kể cả sau khi xóa hết kệ) -> sách mới vào kho")
    void testFirstSyncNoBooksAndSubsequentSyncGoesToWarehouse() throws Exception {
        // 1. Khách chưa mua sách nào -> đồng bộ đầu KHÔNG tạo kệ rỗng
        BookshelfSnapshot emptySnap = service.syncAndLoadSnapshot(userB);
        assertTrue(emptySnap.getShelves().isEmpty(), "Không có sách COMPLETED thì không được tạo kệ rỗng");
        assertTrue(emptySnap.getItems().isEmpty());

        // 2. Khách tự tạo 1 kệ trước khi có đơn COMPLETED -> lần đồng bộ sau đưa sách mới vào KHO (không tạo thêm 'Kệ của tôi')
        VirtualShelf manualShelf = service.createShelf(userB, "Kệ riêng", "walnut");
        String bManual = BOOK_PREFIX + "MAN_" + suffix;
        insertTestBook(bManual, "Sách Mua Sau Khi Tạo Kệ", "TG M", "ACTIVE");
        String ordB = ORDER_PREFIX + "BM_" + suffix;
        insertTestOrder(ordB, userB, "COMPLETED", 100000);
        insertTestOrderDetail(ordB, bManual, 1, 100000);

        BookshelfSnapshot snapAfterManual = service.syncAndLoadSnapshot(userB);
        assertEquals(1, snapAfterManual.getShelves().size());
        assertEquals(manualShelf.getId(), snapAfterManual.getShelves().get(0).getId());
        assertEquals(1, snapAfterManual.getItems().size());
        assertNull(snapAfterManual.getItems().get(0).getShelfId(), "Đã có kệ từ trước -> sách mới đồng bộ phải vào kho");

        // 3. Khách đã đồng bộ lần đầu -> xóa hết kệ (sách về kho) -> mua thêm sách mới -> sách mới vào kho, KHÔNG tạo lại 'Kệ của tôi'
        String b1 = BOOK_PREFIX + "F1_" + suffix;
        String b2 = BOOK_PREFIX + "F2_" + suffix;
        insertTestBook(b1, "Sách Đợt 1", "TG 1", "ACTIVE");
        insertTestBook(b2, "Sách Đợt 2", "TG 2", "ACTIVE");

        String ord1 = ORDER_PREFIX + "A1_" + suffix;
        insertTestOrder(ord1, userA, "COMPLETED", 100000);
        insertTestOrderDetail(ord1, b1, 1, 100000);

        BookshelfSnapshot firstA = service.syncAndLoadSnapshot(userA);
        assertEquals(1, firstA.getShelves().size());
        long autoShelfId = firstA.getShelves().get(0).getId();

        // Xóa sạch kệ của userA -> b1 quay về kho
        service.deleteShelf(userA, autoShelfId);

        // Mua thêm b2 và đồng bộ lại -> không tạo kệ mới, cả b1 & b2 đều ở kho với position 0, 1
        String ord2 = ORDER_PREFIX + "A2_" + suffix;
        insertTestOrder(ord2, userA, "COMPLETED", 100000);
        insertTestOrderDetail(ord2, b2, 1, 100000);

        BookshelfSnapshot secondA = service.syncAndLoadSnapshot(userA);
        assertTrue(secondA.getShelves().isEmpty(), "Đã có item trước đó -> dù xóa hết kệ cũng không tạo lại kệ mặc định");
        assertEquals(2, secondA.getItems().size());
        for (int i = 0; i < secondA.getItems().size(); i++) {
            assertNull(secondA.getItems().get(i).getShelfId());
            assertEquals(i, secondA.getItems().get(i).getPosition());
        }
    }

    @Test
    @DisplayName("Kệ sách: trùng tên trả 409; xóa kệ đưa sách về kho với position liền mạch 0..n-1; chống IDOR 404")
    void testShelfDuplicateConflictDeleteReindexAndIdor() throws Exception {
        String b1 = BOOK_PREFIX + "S1_" + suffix;
        String b2 = BOOK_PREFIX + "S2_" + suffix;
        String b3 = BOOK_PREFIX + "S3_" + suffix;
        insertTestBook(b1, "Sách 1", "TG 1", "ACTIVE");
        insertTestBook(b2, "Sách 2", "TG 2", "ACTIVE");
        insertTestBook(b3, "Sách 3", "TG 3", "ACTIVE");

        String ord = ORDER_PREFIX + "SH_" + suffix;
        insertTestOrder(ord, userA, "COMPLETED", 300000);
        insertTestOrderDetail(ord, b1, 1, 100000);
        insertTestOrderDetail(ord, b2, 1, 100000);
        insertTestOrderDetail(ord, b3, 1, 100000);
        service.syncPurchasedBooks(userA);

        VirtualShelf shelf1 = service.createShelf(userA, "Yêu thích", "walnut");
        assertEquals("walnut", shelf1.getWoodTheme());

        // Trùng tên kệ (khác hoa thường) -> 409 với đúng thông báo tiếng Việt
        StoreException dupEx = assertThrows(StoreException.class,
                () -> service.createShelf(userA, "yêu thích", "oak"));
        assertEquals(409, dupEx.getStatusCode());
        assertEquals("Bạn đã có một kệ tên tương tự", dupEx.getErrorMessage());

        // Chống IDOR: userB không thể đổi tên hoặc xóa kệ của userA
        StoreException idorEx = assertThrows(StoreException.class,
                () -> service.renameShelf(userB, shelf1.getId(), "Kệ hack"));
        assertEquals(404, idorEx.getStatusCode());

        // Đưa b1, b2 lên shelf1; đưa b3 về kho (vì đồng bộ lần đầu xếp vào 'Kệ của tôi')
        service.moveItem(userA, b1, shelf1.getId(), 0);
        service.moveItem(userA, b2, shelf1.getId(), 1);
        service.moveItem(userA, b3, null, 0);

        // Đảo thứ tự trên shelf1: [b2, b1]
        List<BookshelfItem> reordered = service.reorderItems(userA, shelf1.getId(), Arrays.asList(b2, b1));
        assertEquals(b2, reordered.get(0).getBookBarcode());
        assertEquals(0, reordered.get(0).getPosition());
        assertEquals(b1, reordered.get(1).getBookBarcode());
        assertEquals(1, reordered.get(1).getPosition());

        // Xóa shelf1 -> b2, b1 quay về kho cùng b3 và position liền mạch 0, 1, 2
        List<BookshelfItem> warehouseAfterDelete = service.deleteShelf(userA, shelf1.getId());
        assertEquals(3, warehouseAfterDelete.size());
        for (int i = 0; i < warehouseAfterDelete.size(); i++) {
            assertNull(warehouseAfterDelete.get(i).getShelfId());
            assertEquals(i, warehouseAfterDelete.get(i).getPosition());
        }
    }

    @Test
    @DisplayName("Tiến độ 0 -> 50 -> 100 -> 100 -> 80 kiểm tra started_at, finished_at, justFinished và mục tiêu năm")
    void testProgressTransitionsAndYearlyGoalCounting() throws Exception {
        String b1 = BOOK_PREFIX + "P1_" + suffix;
        String b2 = BOOK_PREFIX + "P2_" + suffix;
        insertTestBook(b1, "Cuốn 1", "TG 1", "ACTIVE");
        insertTestBook(b2, "Cuốn 2", "TG 2", "ACTIVE");

        String ord = ORDER_PREFIX + "PG_" + suffix;
        insertTestOrder(ord, userA, "COMPLETED", 200000);
        insertTestOrderDetail(ord, b1, 1, 100000);
        insertTestOrderDetail(ord, b2, 1, 100000);
        service.syncPurchasedBooks(userA);

        // Đặt mục tiêu năm 2026 = 1 cuốn
        ReadingGoal goal = service.setCurrentYearGoal(userA, 1);
        assertEquals(2026, goal.getGoalYear());
        assertEquals(1, goal.getTargetBooks());
        assertEquals(0, goal.getCompletedBooks());

        // Chèn sẵn b2 đã hoàn thành ở năm 2025 -> KHÔNG được tính vào mục tiêu năm 2026
        try (Connection con = DBUtil.getConnection();
             PreparedStatement ps = con.prepareStatement(
                     "UPDATE bookshelf_items SET progress_percent = 100, started_at = ?, finished_at = ? "
                             + "WHERE username = ? AND book_barcode = ?")) {
            ps.setObject(1, LocalDateTime.of(2025, 11, 1, 10, 0, 0));
            ps.setObject(2, LocalDateTime.of(2025, 12, 20, 18, 0, 0));
            ps.setString(3, userA);
            ps.setString(4, b2);
            ps.executeUpdate();
        }

        // 0 -> 50: đặt started_at, finished_at vẫn NULL
        ProgressUpdateResult r50 = service.updateProgress(userA, b1, 50);
        assertEquals(50, r50.getItem().getProgressPercent());
        assertEquals(ReadingStatus.READING, r50.getItem().getReadingStatus());
        assertNotNull(r50.getItem().getStartedAt());
        assertNull(r50.getItem().getFinishedAt());
        assertFalse(r50.isJustFinished());
        assertFalse(r50.isGoalReached());
        assertEquals(0, r50.getGoal().getCompletedBooks(), "Sách hoàn thành năm 2025 không được cộng vào năm 2026");

        LocalDateTime firstStartedAt = r50.getItem().getStartedAt();

        // 50 -> 100: giữ started_at, đặt finished_at, justFinished=true, goalReached=true (1/1)
        ProgressUpdateResult r100 = service.updateProgress(userA, b1, 100);
        assertEquals(100, r100.getItem().getProgressPercent());
        assertEquals(ReadingStatus.FINISHED, r100.getItem().getReadingStatus());
        assertEquals(firstStartedAt, r100.getItem().getStartedAt());
        assertNotNull(r100.getItem().getFinishedAt());
        assertEquals(2026, r100.getItem().getFinishedAt().getYear());
        assertTrue(r100.isJustFinished());
        assertTrue(r100.isGoalReached());
        assertEquals(1, r100.getGoal().getCompletedBooks());

        LocalDateTime firstFinishedAt = r100.getItem().getFinishedAt();

        // 100 -> 100: giữ nguyên finished_at, justFinished=false, goalReached=false
        ProgressUpdateResult r100Again = service.updateProgress(userA, b1, 100);
        assertEquals(firstFinishedAt, r100Again.getItem().getFinishedAt());
        assertFalse(r100Again.isJustFinished());
        assertFalse(r100Again.isGoalReached());

        // 100 -> 80: giữ started_at, xóa finished_at về NULL, completedBooks năm 2026 giảm về 0
        ProgressUpdateResult r80 = service.updateProgress(userA, b1, 80);
        assertEquals(80, r80.getItem().getProgressPercent());
        assertEquals(ReadingStatus.READING, r80.getItem().getReadingStatus());
        assertEquals(firstStartedAt, r80.getItem().getStartedAt());
        assertNull(r80.getItem().getFinishedAt());
        assertFalse(r80.isJustFinished());
        assertFalse(r80.isGoalReached());
        assertEquals(0, r80.getGoal().getCompletedBooks());
    }

    // =========================================================================
    // Helper tạo dữ liệu test tạm trong DB thật
    // =========================================================================

    private void insertTestUser(String username) throws Exception {
        try (Connection con = DBUtil.getConnection();
             PreparedStatement ps = con.prepareStatement(
                     "INSERT INTO users (username, password, firstname, lastname, address, phone, mailid, usertype) "
                             + "VALUES (?, 'test_pw', 'Test', 'User', 'Addr', '0900000000', ?, 2)")) {
            ps.setString(1, username);
            ps.setString(2, username + "@test.local");
            ps.executeUpdate();
        }
    }

    private void insertTestBook(String barcode, String name, String author, String status) throws Exception {
        try (Connection con = DBUtil.getConnection();
             PreparedStatement ps = con.prepareStatement(
                     "INSERT INTO books (barcode, name, author, price, quantity, status) VALUES (?, ?, ?, 100000, 5, ?)")) {
            ps.setString(1, barcode);
            ps.setString(2, name);
            ps.setString(3, author);
            ps.setString(4, status);
            ps.executeUpdate();
        }
    }

    private void insertTestOrder(String orderId, String username, String status, double total) throws Exception {
        try (Connection con = DBUtil.getConnection();
             PreparedStatement ps = con.prepareStatement(
                     "INSERT INTO orders (order_id, username, total_amount, status) VALUES (?, ?, ?, ?)")) {
            ps.setString(1, orderId);
            ps.setString(2, username);
            ps.setDouble(3, total);
            ps.setString(4, status);
            ps.executeUpdate();
        }
    }

    private void insertTestOrderDetail(String orderId, String barcode, int qty, double amount) throws Exception {
        try (Connection con = DBUtil.getConnection();
             PreparedStatement ps = con.prepareStatement(
                     "INSERT INTO order_details (order_id, book_barcode, quantity, amount) VALUES (?, ?, ?, ?)")) {
            ps.setString(1, orderId);
            ps.setString(2, barcode);
            ps.setInt(3, qty);
            ps.setDouble(4, amount);
            ps.executeUpdate();
        }
    }

    private void execUpdate(Connection con, String sql, String... params) throws Exception {
        try (PreparedStatement ps = con.prepareStatement(sql)) {
            for (int i = 0; i < params.length; i++) {
                ps.setString(i + 1, params[i]);
            }
            ps.executeUpdate();
        }
    }
}
