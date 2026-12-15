package com.bittercode.service;

import java.time.ZoneId;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

import com.bittercode.model.BookshelfItem;
import com.bittercode.model.ReadingGoal;
import com.bittercode.model.StoreException;
import com.bittercode.model.VirtualShelf;

/**
 * Nghiệp vụ Quản lý kệ sách ảo và thử thách đọc (UC10).
 */
public interface BookshelfService {

    ZoneId VIETNAM_ZONE = ZoneId.of("Asia/Ho_Chi_Minh");

    int MAX_SHELVES_PER_USER = 12;
    int MIN_SHELF_NAME_LENGTH = 1;
    int MAX_SHELF_NAME_LENGTH = 60;
    int MIN_PROGRESS_PERCENT = 0;
    int MAX_PROGRESS_PERCENT = 100;
    int MIN_GOAL_TARGET_BOOKS = 1;
    int MAX_GOAL_TARGET_BOOKS = 200;

    Set<String> ALLOWED_WOOD_THEMES = Collections.unmodifiableSet(new LinkedHashSet<>(Arrays.asList(
            "oak", "walnut", "maple", "mahogany", "espresso"
    )));

    String ERR_VALIDATION = "VALIDATION_ERROR";
    String ERR_NOT_FOUND = "NOT_FOUND";
    String ERR_CONFLICT = "CONFLICT";
    String ERR_SHELF_LIMIT = "SHELF_LIMIT_REACHED";
    String ERR_DB = "DB_ERROR";

    /**
     * Đồng bộ lazy các sách từ đơn COMPLETED của username vào kho (shelf_id NULL),
     * sau đó tải toàn bộ dữ liệu khởi tạo tủ sách cho năm hiện tại (theo Asia/Ho_Chi_Minh).
     */
    BookshelfSnapshot syncAndLoadSnapshot(String username) throws StoreException;

    /**
     * Chỉ chạy bước đồng bộ lazy sách đã mua (trả về số bản ghi được thêm mới).
     */
    int syncPurchasedBooks(String username) throws StoreException;

    VirtualShelf createShelf(String username, String name, String woodTheme) throws StoreException;

    VirtualShelf renameShelf(String username, long shelfId, String newName) throws StoreException;

    VirtualShelf setShelfTheme(String username, long shelfId, String woodTheme) throws StoreException;

    List<VirtualShelf> reorderShelves(String username, List<Long> shelfIds) throws StoreException;

    /**
     * Xóa kệ thuộc sở hữu của username; sách trên kệ quay về kho (shelf_id NULL)
     * và kho được đánh lại position liền mạch 0..n-1.
     */
    List<BookshelfItem> deleteShelf(String username, long shelfId) throws StoreException;

    /**
     * Di chuyển sách tới kệ đích (hoặc về kho nếu targetShelfId == null) tại vị trí targetPosition
     * (nếu targetPosition == null thì đưa vào cuối). Đánh lại position 0..n-1 cho cả nơi đi và nơi đến.
     */
    BookshelfItem moveItem(String username, String bookBarcode, Long targetShelfId, Integer targetPosition)
            throws StoreException;

    /**
     * Sắp xếp lại toàn bộ sách trong một kệ (hoặc trong kho khi shelfId == null) theo danh sách barcode.
     */
    List<BookshelfItem> reorderItems(String username, Long shelfId, List<String> orderedBarcodes)
            throws StoreException;

    /**
     * Cập nhật tiến độ đọc 0..100 cho sách thuộc sở hữu của username.
     */
    ProgressUpdateResult updateProgress(String username, String bookBarcode, int progressPercent)
            throws StoreException;

    /**
     * Tạo mới hoặc cập nhật mục tiêu số cuốn sách đọc cho năm hiện tại (Asia/Ho_Chi_Minh).
     */
    ReadingGoal setCurrentYearGoal(String username, int targetBooks) throws StoreException;

    /**
     * Xóa mục tiêu đọc của năm hiện tại (trả 404 nếu chưa có mục tiêu).
     */
    GoalSnapshot deleteCurrentYearGoal(String username) throws StoreException;

    /**
     * Snapshot mục tiêu đọc của năm hiện tại (kể cả khi khách chưa đặt mục tiêu).
     */
    final class GoalSnapshot {
        private final int year;
        private final ReadingGoal goal;
        private final int completedBooks;

        public GoalSnapshot(int year, ReadingGoal goal, int completedBooks) {
            this.year = year;
            this.goal = goal;
            this.completedBooks = Math.max(0, completedBooks);
        }

        public int getYear() {
            return year;
        }

        public ReadingGoal getGoal() {
            return goal;
        }

        public int getCompletedBooks() {
            return completedBooks;
        }

        public Integer getTargetBooks() {
            return goal != null ? goal.getTargetBooks() : null;
        }

        public boolean isReached() {
            return goal != null && goal.getTargetBooks() > 0 && completedBooks >= goal.getTargetBooks();
        }
    }

    /**
     * Snapshot toàn bộ tủ sách ảo trả cho GET /api/bookshelf/init.
     */
    final class BookshelfSnapshot {
        private final List<VirtualShelf> shelves;
        private final List<BookshelfItem> items;
        private final GoalSnapshot goal;

        public BookshelfSnapshot(List<VirtualShelf> shelves, List<BookshelfItem> items, GoalSnapshot goal) {
            this.shelves = shelves != null ? Collections.unmodifiableList(shelves) : Collections.emptyList();
            this.items = items != null ? Collections.unmodifiableList(items) : Collections.emptyList();
            this.goal = goal;
        }

        public List<VirtualShelf> getShelves() {
            return shelves;
        }

        public List<BookshelfItem> getItems() {
            return items;
        }

        public GoalSnapshot getGoal() {
            return goal;
        }
    }

    /**
     * Kết quả cập nhật tiến độ đọc cho một quyển sách.
     */
    final class ProgressUpdateResult {
        private final BookshelfItem item;
        private final boolean justFinished;
        private final GoalSnapshot goal;
        private final boolean goalReached;

        public ProgressUpdateResult(BookshelfItem item, boolean justFinished, GoalSnapshot goal, boolean goalReached) {
            this.item = item;
            this.justFinished = justFinished;
            this.goal = goal;
            this.goalReached = goalReached;
        }

        public BookshelfItem getItem() {
            return item;
        }

        public boolean isJustFinished() {
            return justFinished;
        }

        public GoalSnapshot getGoal() {
            return goal;
        }

        public boolean isGoalReached() {
            return goalReached;
        }
    }
}
