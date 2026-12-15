package com.bittercode.service.impl;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.sql.Types;
import java.time.Clock;
import java.time.LocalDateTime;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.logging.Level;
import java.util.logging.Logger;
import java.util.regex.Pattern;

import com.bittercode.constant.db.BooksDBConstants;
import com.bittercode.constant.db.BookshelfDBConstants;
import com.bittercode.constant.db.UsersDBConstants;
import com.bittercode.model.BookshelfItem;
import com.bittercode.model.ReadingGoal;
import com.bittercode.model.StoreException;
import com.bittercode.model.VirtualShelf;
import com.bittercode.service.BookshelfService;
import com.bittercode.util.DBUtil;

/**
 * Triển khai JDBC thuần cho BookshelfService trên 3 bảng:
 * bookshelf_shelves, bookshelf_items, reading_goals.
 *
 * Múi giờ thống nhất: Asia/Ho_Chi_Minh cho cả "năm hiện tại" và giá trị DATETIME
 * started_at / finished_at được tính tại Java rồi truyền tường minh qua PreparedStatement.
 */
public class BookshelfServiceImpl implements BookshelfService {

    private static final Logger LOGGER = Logger.getLogger(BookshelfServiceImpl.class.getName());
    private static final Pattern CONTROL_CHARS = Pattern.compile("[\\p{Cntrl}]+");
    private static final int MYSQL_ERR_DUPLICATE_ENTRY = 1062;
    private static final int SYNC_APPEND_POSITION = Integer.MAX_VALUE;
    public static final String DEFAULT_FIRST_SHELF_NAME = "Kệ của tôi";
    public static final String DEFAULT_FIRST_SHELF_THEME = "oak";

    private static final String SQL_LOCK_USER_ROW =
            "SELECT " + UsersDBConstants.COLUMN_USERNAME + " FROM " + UsersDBConstants.TABLE_USERS
            + " WHERE " + UsersDBConstants.COLUMN_USERNAME + " = ? FOR UPDATE";

    private static final String SQL_HAS_ANY_ITEM =
            "SELECT 1 FROM " + BookshelfDBConstants.TABLE_ITEMS + " WHERE username = ? LIMIT 1";

    private static final String SQL_HAS_ANY_SHELF =
            "SELECT 1 FROM " + BookshelfDBConstants.TABLE_SHELVES + " WHERE username = ? LIMIT 1";

    // Lấy danh sách barcode DISTINCT thuộc đơn COMPLETED (KHÔNG lọc books.status = 'ACTIVE')
    private static final String SQL_SELECT_COMPLETED_BARCODES =
            "SELECT DISTINCT od.book_barcode "
            + "FROM orders o "
            + "INNER JOIN order_details od ON od.order_id = o.order_id "
            + "INNER JOIN " + BooksDBConstants.TABLE_BOOK + " b ON b." + BooksDBConstants.COLUMN_BARCODE + " = od.book_barcode "
            + "WHERE o.username = ? AND UPPER(o.status) = 'COMPLETED' "
            + "ORDER BY od.book_barcode ASC";

    private static final String SQL_INSERT_FIRST_SYNC_ITEM =
            "INSERT INTO " + BookshelfDBConstants.TABLE_ITEMS
            + " (username, book_barcode, shelf_id, position, progress_percent) "
            + "VALUES (?, ?, ?, ?, 0) "
            + "ON DUPLICATE KEY UPDATE position = position";

    // Đồng bộ lazy: chỉ lấy sách thuộc đơn COMPLETED, KHÔNG lọc books.status = 'ACTIVE'.
    // Dùng ON DUPLICATE KEY UPDATE vô hại (position = position) dựa trên UNIQUE(username, book_barcode)
    // để an toàn khi nhiều tab gọi đồng thời và không nuốt các lỗi FK/dữ liệu thực sự.
    private static final String SQL_SYNC_PURCHASED_BOOKS =
            "INSERT INTO " + BookshelfDBConstants.TABLE_ITEMS
            + " (username, book_barcode, shelf_id, position, progress_percent) "
            + "SELECT ?, src.book_barcode, NULL, ?, 0 FROM ("
            + "  SELECT DISTINCT od.book_barcode "
            + "  FROM orders o "
            + "  INNER JOIN order_details od ON od.order_id = o.order_id "
            + "  INNER JOIN " + BooksDBConstants.TABLE_BOOK + " b ON b." + BooksDBConstants.COLUMN_BARCODE + " = od.book_barcode "
            + "  WHERE o.username = ? AND UPPER(o.status) = 'COMPLETED'"
            + ") src "
            + "ON DUPLICATE KEY UPDATE position = position";

    private static final String SQL_HAS_UNINDEXED_WAREHOUSE =
            "SELECT 1 FROM " + BookshelfDBConstants.TABLE_ITEMS
            + " WHERE username = ? AND shelf_id IS NULL AND position = ? LIMIT 1";

    private static final String SQL_LIST_SHELVES =
            "SELECT id, username, name, sort_order, wood_theme, created_at, updated_at "
            + "FROM " + BookshelfDBConstants.TABLE_SHELVES
            + " WHERE username = ? ORDER BY sort_order ASC, id ASC";

    private static final String SQL_LOCK_SHELVES_BY_USER =
            "SELECT id, sort_order FROM " + BookshelfDBConstants.TABLE_SHELVES
            + " WHERE username = ? ORDER BY sort_order ASC, id ASC FOR UPDATE";

    private static final String SQL_FIND_SHELF_OWNED =
            "SELECT id, username, name, sort_order, wood_theme, created_at, updated_at "
            + "FROM " + BookshelfDBConstants.TABLE_SHELVES
            + " WHERE id = ? AND username = ?";

    private static final String SQL_LOCK_SHELF_OWNED =
            "SELECT id FROM " + BookshelfDBConstants.TABLE_SHELVES
            + " WHERE id = ? AND username = ? FOR UPDATE";

    private static final String SQL_INSERT_SHELF =
            "INSERT INTO " + BookshelfDBConstants.TABLE_SHELVES
            + " (username, name, sort_order, wood_theme) VALUES (?, ?, ?, ?)";

    private static final String SQL_RENAME_SHELF =
            "UPDATE " + BookshelfDBConstants.TABLE_SHELVES
            + " SET name = ? WHERE id = ? AND username = ?";

    private static final String SQL_SET_SHELF_THEME =
            "UPDATE " + BookshelfDBConstants.TABLE_SHELVES
            + " SET wood_theme = ? WHERE id = ? AND username = ?";

    private static final String SQL_UPDATE_SHELF_SORT =
            "UPDATE " + BookshelfDBConstants.TABLE_SHELVES
            + " SET sort_order = ? WHERE id = ? AND username = ?";

    private static final String SQL_DELETE_SHELF =
            "DELETE FROM " + BookshelfDBConstants.TABLE_SHELVES
            + " WHERE id = ? AND username = ?";

    // Truy vấn sách kèm metadata từ books — KHÔNG lọc books.status = 'ACTIVE'
    private static final String SQL_ITEM_SELECT_BASE =
            "SELECT bi.id, bi.username, bi.book_barcode, bi.shelf_id, bi.position, "
            + "bi.progress_percent, bi.started_at, bi.finished_at, bi.added_at, bi.updated_at, "
            + "b.name AS book_name, b.author AS book_author, b.image_url AS book_image_url, b.status AS book_status "
            + "FROM " + BookshelfDBConstants.TABLE_ITEMS + " bi "
            + "INNER JOIN " + BooksDBConstants.TABLE_BOOK + " b ON b." + BooksDBConstants.COLUMN_BARCODE + " = bi.book_barcode ";

    private static final String SQL_LIST_ALL_ITEMS =
            SQL_ITEM_SELECT_BASE
            + "WHERE bi.username = ? "
            + "ORDER BY (bi.shelf_id IS NULL) ASC, bi.shelf_id ASC, bi.position ASC, bi.id ASC";

    private static final String SQL_LIST_WAREHOUSE_ITEMS =
            SQL_ITEM_SELECT_BASE
            + "WHERE bi.username = ? AND bi.shelf_id IS NULL "
            + "ORDER BY bi.position ASC, bi.id ASC";

    private static final String SQL_LIST_SHELF_ITEMS =
            SQL_ITEM_SELECT_BASE
            + "WHERE bi.username = ? AND bi.shelf_id = ? "
            + "ORDER BY bi.position ASC, bi.id ASC";

    private static final String SQL_FIND_ITEM_OWNED =
            SQL_ITEM_SELECT_BASE
            + "WHERE bi.username = ? AND bi.book_barcode = ?";

    private static final String SQL_LOCK_ITEM_OWNED =
            "SELECT id, shelf_id, position, progress_percent, started_at, finished_at "
            + "FROM " + BookshelfDBConstants.TABLE_ITEMS
            + " WHERE username = ? AND book_barcode = ? FOR UPDATE";

    private static final String SQL_LOCK_WAREHOUSE_IDS =
            "SELECT id, book_barcode FROM " + BookshelfDBConstants.TABLE_ITEMS
            + " WHERE username = ? AND shelf_id IS NULL "
            + "ORDER BY position ASC, added_at ASC, id ASC FOR UPDATE";

    private static final String SQL_LOCK_SHELF_ITEM_IDS =
            "SELECT id, book_barcode FROM " + BookshelfDBConstants.TABLE_ITEMS
            + " WHERE username = ? AND shelf_id = ? "
            + "ORDER BY position ASC, added_at ASC, id ASC FOR UPDATE";

    private static final String SQL_SELECT_OWNED_BARCODES =
            "SELECT book_barcode FROM " + BookshelfDBConstants.TABLE_ITEMS
            + " WHERE username = ?";

    private static final String SQL_UPDATE_ITEM_SHELF =
            "UPDATE " + BookshelfDBConstants.TABLE_ITEMS
            + " SET shelf_id = ? WHERE id = ? AND username = ?";

    private static final String SQL_UPDATE_ITEM_POSITION =
            "UPDATE " + BookshelfDBConstants.TABLE_ITEMS
            + " SET position = ? WHERE id = ? AND username = ?";

    private static final String SQL_UPDATE_ITEM_PROGRESS =
            "UPDATE " + BookshelfDBConstants.TABLE_ITEMS
            + " SET progress_percent = ?, started_at = ?, finished_at = ? "
            + "WHERE id = ? AND username = ?";

    private static final String SQL_FIND_GOAL =
            "SELECT id, username, goal_year, target_books, created_at, updated_at "
            + "FROM " + BookshelfDBConstants.TABLE_GOALS
            + " WHERE username = ? AND goal_year = ?";

    private static final String SQL_UPSERT_GOAL =
            "INSERT INTO " + BookshelfDBConstants.TABLE_GOALS + " (username, goal_year, target_books) "
            + "VALUES (?, ?, ?) "
            + "ON DUPLICATE KEY UPDATE target_books = VALUES(target_books), updated_at = CURRENT_TIMESTAMP";

    private static final String SQL_DELETE_GOAL =
            "DELETE FROM " + BookshelfDBConstants.TABLE_GOALS
            + " WHERE username = ? AND goal_year = ?";

    private static final String SQL_COUNT_FINISHED_IN_YEAR =
            "SELECT COUNT(*) FROM " + BookshelfDBConstants.TABLE_ITEMS
            + " WHERE username = ? AND finished_at >= ? AND finished_at < ?";

    private final Clock clock;

    public BookshelfServiceImpl() {
        this(Clock.system(VIETNAM_ZONE));
    }

    public BookshelfServiceImpl(Clock clock) {
        if (clock == null) {
            throw new IllegalArgumentException("clock must not be null");
        }
        this.clock = clock;
    }

    @Override
    public BookshelfSnapshot syncAndLoadSnapshot(String username) throws StoreException {
        String cleanUser = requireUsername(username);
        try (Connection con = DBUtil.getConnection()) {
            syncPurchasedBooksInTransaction(con, cleanUser);

            List<VirtualShelf> shelves = listShelvesInConnection(con, cleanUser);
            List<BookshelfItem> items = listItemsInConnection(con, cleanUser);
            int currentYear = currentVietnamYear();
            GoalSnapshot goal = loadGoalSnapshotInConnection(con, cleanUser, currentYear);

            return new BookshelfSnapshot(shelves, items, goal);
        } catch (StoreException e) {
            throw e;
        } catch (SQLException e) {
            LOGGER.log(Level.SEVERE, "[BookshelfService] Error in syncAndLoadSnapshot", e);
            throw new StoreException(500, ERR_DB, "Không thể tải dữ liệu tủ sách lúc này. Vui lòng thử lại sau.");
        }
    }

    @Override
    public int syncPurchasedBooks(String username) throws StoreException {
        String cleanUser = requireUsername(username);
        try (Connection con = DBUtil.getConnection()) {
            return syncPurchasedBooksInTransaction(con, cleanUser);
        } catch (StoreException e) {
            throw e;
        } catch (SQLException e) {
            LOGGER.log(Level.SEVERE, "[BookshelfService] Error in syncPurchasedBooks", e);
            throw new StoreException(500, ERR_DB, "Không thể đồng bộ sách đã mua lúc này.");
        }
    }

    @Override
    public VirtualShelf createShelf(String username, String name, String woodTheme) throws StoreException {
        String cleanUser = requireUsername(username);
        String cleanName = validateAndNormalizeShelfName(name);
        String cleanTheme = validateAndNormalizeWoodTheme(woodTheme, true);

        try (Connection con = DBUtil.getConnection()) {
            boolean originalAutoCommit = con.getAutoCommit();
            con.setAutoCommit(false);
            try {
                List<Long> existingIds = lockUserShelfIds(con, cleanUser);
                if (existingIds.size() >= MAX_SHELVES_PER_USER) {
                    rollbackQuietly(con);
                    throw new StoreException(400, ERR_SHELF_LIMIT,
                            "Bạn chỉ có thể tạo tối đa " + MAX_SHELVES_PER_USER + " kệ sách.");
                }

                int nextSortOrder = existingIds.size();
                long newId;
                try (PreparedStatement ps = con.prepareStatement(SQL_INSERT_SHELF, Statement.RETURN_GENERATED_KEYS)) {
                    ps.setString(1, cleanUser);
                    ps.setString(2, cleanName);
                    ps.setInt(3, nextSortOrder);
                    if (cleanTheme != null) {
                        ps.setString(4, cleanTheme);
                    } else {
                        ps.setNull(4, Types.VARCHAR);
                    }
                    ps.executeUpdate();
                    try (ResultSet keys = ps.getGeneratedKeys()) {
                        if (!keys.next()) {
                            throw new SQLException("Failed to retrieve generated id for bookshelf_shelves");
                        }
                        newId = keys.getLong(1);
                    }
                }

                VirtualShelf created = findShelfOwnedInConnection(con, newId, cleanUser);
                con.commit();
                return created;
            } catch (StoreException e) {
                rollbackQuietly(con);
                throw e;
            } catch (SQLException e) {
                rollbackQuietly(con);
                if (isDuplicateKeyError(e)) {
                    throw new StoreException(409, ERR_CONFLICT, "Bạn đã có một kệ tên tương tự");
                }
                LOGGER.log(Level.SEVERE, "[BookshelfService] Error creating shelf", e);
                throw new StoreException(500, ERR_DB, "Không thể tạo kệ sách mới lúc này.");
            } finally {
                restoreAutoCommitQuietly(con, originalAutoCommit);
            }
        } catch (SQLException e) {
            LOGGER.log(Level.SEVERE, "[BookshelfService] Connection error in createShelf", e);
            throw new StoreException(500, ERR_DB, "Không thể tạo kệ sách mới lúc này.");
        }
    }

    @Override
    public VirtualShelf renameShelf(String username, long shelfId, String newName) throws StoreException {
        String cleanUser = requireUsername(username);
        if (shelfId <= 0) {
            throw new StoreException(400, ERR_VALIDATION, "Mã kệ sách không hợp lệ.");
        }
        String cleanName = validateAndNormalizeShelfName(newName);

        try (Connection con = DBUtil.getConnection()) {
            boolean originalAutoCommit = con.getAutoCommit();
            con.setAutoCommit(false);
            try {
                if (!lockShelfOwned(con, shelfId, cleanUser)) {
                    rollbackQuietly(con);
                    throw new StoreException(404, ERR_NOT_FOUND, "Không tìm thấy kệ sách.");
                }

                try (PreparedStatement ps = con.prepareStatement(SQL_RENAME_SHELF)) {
                    ps.setString(1, cleanName);
                    ps.setLong(2, shelfId);
                    ps.setString(3, cleanUser);
                    ps.executeUpdate();
                }

                VirtualShelf updated = findShelfOwnedInConnection(con, shelfId, cleanUser);
                con.commit();
                return updated;
            } catch (StoreException e) {
                rollbackQuietly(con);
                throw e;
            } catch (SQLException e) {
                rollbackQuietly(con);
                if (isDuplicateKeyError(e)) {
                    throw new StoreException(409, ERR_CONFLICT, "Bạn đã có một kệ tên tương tự");
                }
                LOGGER.log(Level.SEVERE, "[BookshelfService] Error renaming shelf id=" + shelfId, e);
                throw new StoreException(500, ERR_DB, "Không thể đổi tên kệ sách lúc này.");
            } finally {
                restoreAutoCommitQuietly(con, originalAutoCommit);
            }
        } catch (SQLException e) {
            LOGGER.log(Level.SEVERE, "[BookshelfService] Connection error in renameShelf", e);
            throw new StoreException(500, ERR_DB, "Không thể đổi tên kệ sách lúc này.");
        }
    }

    @Override
    public VirtualShelf setShelfTheme(String username, long shelfId, String woodTheme) throws StoreException {
        String cleanUser = requireUsername(username);
        if (shelfId <= 0) {
            throw new StoreException(400, ERR_VALIDATION, "Mã kệ sách không hợp lệ.");
        }
        String cleanTheme = validateAndNormalizeWoodTheme(woodTheme, false);

        try (Connection con = DBUtil.getConnection()) {
            boolean originalAutoCommit = con.getAutoCommit();
            con.setAutoCommit(false);
            try {
                if (!lockShelfOwned(con, shelfId, cleanUser)) {
                    rollbackQuietly(con);
                    throw new StoreException(404, ERR_NOT_FOUND, "Không tìm thấy kệ sách.");
                }

                try (PreparedStatement ps = con.prepareStatement(SQL_SET_SHELF_THEME)) {
                    ps.setString(1, cleanTheme);
                    ps.setLong(2, shelfId);
                    ps.setString(3, cleanUser);
                    ps.executeUpdate();
                }

                VirtualShelf updated = findShelfOwnedInConnection(con, shelfId, cleanUser);
                con.commit();
                return updated;
            } catch (StoreException e) {
                rollbackQuietly(con);
                throw e;
            } catch (SQLException e) {
                rollbackQuietly(con);
                LOGGER.log(Level.SEVERE, "[BookshelfService] Error updating theme for shelf id=" + shelfId, e);
                throw new StoreException(500, ERR_DB, "Không thể cập nhật tông gỗ của kệ lúc này.");
            } finally {
                restoreAutoCommitQuietly(con, originalAutoCommit);
            }
        } catch (SQLException e) {
            LOGGER.log(Level.SEVERE, "[BookshelfService] Connection error in setShelfTheme", e);
            throw new StoreException(500, ERR_DB, "Không thể cập nhật tông gỗ của kệ lúc này.");
        }
    }

    @Override
    public List<VirtualShelf> reorderShelves(String username, List<Long> shelfIds) throws StoreException {
        String cleanUser = requireUsername(username);
        if (shelfIds == null || shelfIds.isEmpty()) {
            throw new StoreException(400, ERR_VALIDATION, "Danh sách kệ cần sắp xếp không được rỗng.");
        }

        Set<Long> uniqueRequested = new LinkedHashSet<>();
        for (Long id : shelfIds) {
            if (id == null || id <= 0) {
                throw new StoreException(400, ERR_VALIDATION, "Danh sách chứa mã kệ sách không hợp lệ.");
            }
            if (!uniqueRequested.add(id)) {
                throw new StoreException(400, ERR_VALIDATION, "Danh sách thứ tự kệ chứa mã kệ bị trùng.");
            }
        }

        try (Connection con = DBUtil.getConnection()) {
            boolean originalAutoCommit = con.getAutoCommit();
            con.setAutoCommit(false);
            try {
                List<Long> ownedList = lockUserShelfIds(con, cleanUser);
                Set<Long> ownedSet = new HashSet<>(ownedList);

                // Chống IDOR: nếu có bất kỳ id nào không thuộc sở hữu user -> 404
                for (Long requestedId : uniqueRequested) {
                    if (!ownedSet.contains(requestedId)) {
                        rollbackQuietly(con);
                        throw new StoreException(404, ERR_NOT_FOUND, "Không tìm thấy kệ sách.");
                    }
                }

                if (uniqueRequested.size() != ownedSet.size()) {
                    rollbackQuietly(con);
                    throw new StoreException(400, ERR_VALIDATION,
                            "Danh sách thứ tự kệ phải bao gồm đầy đủ tất cả kệ hiện có.");
                }

                try (PreparedStatement ps = con.prepareStatement(SQL_UPDATE_SHELF_SORT)) {
                    int order = 0;
                    for (Long id : uniqueRequested) {
                        ps.setInt(1, order++);
                        ps.setLong(2, id);
                        ps.setString(3, cleanUser);
                        ps.addBatch();
                    }
                    ps.executeBatch();
                }

                List<VirtualShelf> result = listShelvesInConnection(con, cleanUser);
                con.commit();
                return result;
            } catch (StoreException e) {
                rollbackQuietly(con);
                throw e;
            } catch (SQLException e) {
                rollbackQuietly(con);
                LOGGER.log(Level.SEVERE, "[BookshelfService] Error reordering shelves", e);
                throw new StoreException(500, ERR_DB, "Không thể sắp xếp lại danh sách kệ lúc này.");
            } finally {
                restoreAutoCommitQuietly(con, originalAutoCommit);
            }
        } catch (SQLException e) {
            LOGGER.log(Level.SEVERE, "[BookshelfService] Connection error in reorderShelves", e);
            throw new StoreException(500, ERR_DB, "Không thể sắp xếp lại danh sách kệ lúc này.");
        }
    }

    @Override
    public List<BookshelfItem> deleteShelf(String username, long shelfId) throws StoreException {
        String cleanUser = requireUsername(username);
        if (shelfId <= 0) {
            throw new StoreException(400, ERR_VALIDATION, "Mã kệ sách không hợp lệ.");
        }

        try (Connection con = DBUtil.getConnection()) {
            boolean originalAutoCommit = con.getAutoCommit();
            con.setAutoCommit(false);
            try {
                // Luôn khóa toàn bộ kệ của user trước (thứ tự chuẩn: users -> bookshelf_shelves -> bookshelf_items)
                List<Long> ownedShelves = lockUserShelfIds(con, cleanUser);
                if (!ownedShelves.contains(shelfId)) {
                    rollbackQuietly(con);
                    throw new StoreException(404, ERR_NOT_FOUND, "Không tìm thấy kệ sách.");
                }

                // Khóa container theo đúng thứ tự compareContainerOrder: shelfId (non-null) trước, kho (NULL) sau để tránh deadlock với moveItem
                List<ItemIdBarcode> shelfItems = lockContainerItems(con, cleanUser, shelfId);
                List<ItemIdBarcode> existingWarehouse = lockContainerItems(con, cleanUser, null);

                // Xóa kệ -> FK ON DELETE SET NULL đưa sách trên kệ về kho (shelf_id = NULL)
                try (PreparedStatement psDel = con.prepareStatement(SQL_DELETE_SHELF)) {
                    psDel.setLong(1, shelfId);
                    psDel.setString(2, cleanUser);
                    int deleted = psDel.executeUpdate();
                    if (deleted == 0) {
                        rollbackQuietly(con);
                        throw new StoreException(404, ERR_NOT_FOUND, "Không tìm thấy kệ sách.");
                    }
                }

                // Đánh lại position cho toàn bộ kho 0..n-1 (giữ sách cũ của kho trước, nối tiếp sách vừa chuyển về)
                List<Long> combinedWarehouseIds = new ArrayList<>(existingWarehouse.size() + shelfItems.size());
                for (ItemIdBarcode row : existingWarehouse) {
                    combinedWarehouseIds.add(row.id);
                }
                for (ItemIdBarcode row : shelfItems) {
                    combinedWarehouseIds.add(row.id);
                }
                batchUpdateItemPositions(con, cleanUser, combinedWarehouseIds);

                // Đánh lại sort_order cho các kệ còn lại cho liền mạch 0..m-1 (dùng danh sách đã khóa từ đầu)
                List<Long> remainingShelves = new ArrayList<>(ownedShelves.size());
                for (Long id : ownedShelves) {
                    if (id != shelfId) {
                        remainingShelves.add(id);
                    }
                }
                if (!remainingShelves.isEmpty()) {
                    try (PreparedStatement psSort = con.prepareStatement(SQL_UPDATE_SHELF_SORT)) {
                        for (int i = 0; i < remainingShelves.size(); i++) {
                            psSort.setInt(1, i);
                            psSort.setLong(2, remainingShelves.get(i));
                            psSort.setString(3, cleanUser);
                            psSort.addBatch();
                        }
                        psSort.executeBatch();
                    }
                }

                List<BookshelfItem> updatedWarehouse = listContainerItemsInConnection(con, cleanUser, null);
                con.commit();
                return updatedWarehouse;
            } catch (StoreException e) {
                rollbackQuietly(con);
                throw e;
            } catch (SQLException e) {
                rollbackQuietly(con);
                LOGGER.log(Level.SEVERE, "[BookshelfService] Error deleting shelf id=" + shelfId, e);
                throw new StoreException(500, ERR_DB, "Không thể xóa kệ sách lúc này.");
            } finally {
                restoreAutoCommitQuietly(con, originalAutoCommit);
            }
        } catch (SQLException e) {
            LOGGER.log(Level.SEVERE, "[BookshelfService] Connection error in deleteShelf", e);
            throw new StoreException(500, ERR_DB, "Không thể xóa kệ sách lúc này.");
        }
    }

    @Override
    public BookshelfItem moveItem(String username, String bookBarcode, Long targetShelfId, Integer targetPosition)
            throws StoreException {
        String cleanUser = requireUsername(username);
        String cleanBarcode = requireBarcode(bookBarcode);
        if (targetShelfId != null && targetShelfId <= 0) {
            throw new StoreException(400, ERR_VALIDATION, "Mã kệ sách đích không hợp lệ.");
        }
        if (targetPosition != null && targetPosition < 0) {
            throw new StoreException(400, ERR_VALIDATION, "Vị trí đích không được âm.");
        }

        try (Connection con = DBUtil.getConnection()) {
            boolean originalAutoCommit = con.getAutoCommit();
            con.setAutoCommit(false);
            try {
                // Luôn khóa shelf đích trước khi khóa item để giữ thứ tự khóa nhất quán (users -> shelves -> items)
                if (targetShelfId != null && !lockShelfOwned(con, targetShelfId, cleanUser)) {
                    rollbackQuietly(con);
                    throw new StoreException(404, ERR_NOT_FOUND, "Không tìm thấy kệ sách đích.");
                }

                LockedItem lockedItem = lockItemOwned(con, cleanUser, cleanBarcode);
                if (lockedItem == null) {
                    rollbackQuietly(con);
                    throw new StoreException(404, ERR_NOT_FOUND, "Không tìm thấy sách trong tủ sách của bạn.");
                }

                Long sourceShelfId = lockedItem.shelfId;
                boolean sameContainer = Objects.equals(sourceShelfId, targetShelfId);

                if (sameContainer) {
                    List<ItemIdBarcode> container = lockContainerItems(con, cleanUser, sourceShelfId);
                    List<Long> ids = extractIdsWithout(container, lockedItem.id);
                    int insertIdx = clampInsertIndex(targetPosition, ids.size());
                    ids.add(insertIdx, lockedItem.id);
                    batchUpdateItemPositions(con, cleanUser, ids);
                } else {
                    // Khóa hai container theo thứ tự cố định (shelfId nhỏ trước, NULL sau cùng) để tránh deadlock
                    List<ItemIdBarcode> sourceList;
                    List<ItemIdBarcode> targetList;
                    if (compareContainerOrder(sourceShelfId, targetShelfId) <= 0) {
                        sourceList = lockContainerItems(con, cleanUser, sourceShelfId);
                        targetList = lockContainerItems(con, cleanUser, targetShelfId);
                    } else {
                        targetList = lockContainerItems(con, cleanUser, targetShelfId);
                        sourceList = lockContainerItems(con, cleanUser, sourceShelfId);
                    }

                    List<Long> sourceIds = extractIdsWithout(sourceList, lockedItem.id);
                    List<Long> targetIds = extractIdsWithout(targetList, lockedItem.id);
                    int insertIdx = clampInsertIndex(targetPosition, targetIds.size());
                    targetIds.add(insertIdx, lockedItem.id);

                    try (PreparedStatement psMove = con.prepareStatement(SQL_UPDATE_ITEM_SHELF)) {
                        if (targetShelfId != null) {
                            psMove.setLong(1, targetShelfId);
                        } else {
                            psMove.setNull(1, Types.BIGINT);
                        }
                        psMove.setLong(2, lockedItem.id);
                        psMove.setString(3, cleanUser);
                        psMove.executeUpdate();
                    }

                    batchUpdateItemPositions(con, cleanUser, sourceIds);
                    batchUpdateItemPositions(con, cleanUser, targetIds);
                }

                BookshelfItem updated = findItemOwnedInConnection(con, cleanUser, cleanBarcode);
                con.commit();
                return updated;
            } catch (StoreException e) {
                rollbackQuietly(con);
                throw e;
            } catch (SQLException e) {
                rollbackQuietly(con);
                LOGGER.log(Level.SEVERE, "[BookshelfService] Error moving item barcode=" + cleanBarcode, e);
                throw new StoreException(500, ERR_DB, "Không thể di chuyển sách lúc này.");
            } finally {
                restoreAutoCommitQuietly(con, originalAutoCommit);
            }
        } catch (SQLException e) {
            LOGGER.log(Level.SEVERE, "[BookshelfService] Connection error in moveItem", e);
            throw new StoreException(500, ERR_DB, "Không thể di chuyển sách lúc này.");
        }
    }

    @Override
    public List<BookshelfItem> reorderItems(String username, Long shelfId, List<String> orderedBarcodes)
            throws StoreException {
        String cleanUser = requireUsername(username);
        if (shelfId != null && shelfId <= 0) {
            throw new StoreException(400, ERR_VALIDATION, "Mã kệ sách không hợp lệ.");
        }
        if (orderedBarcodes == null || orderedBarcodes.isEmpty()) {
            throw new StoreException(400, ERR_VALIDATION, "Danh sách sách cần sắp xếp không được rỗng.");
        }

        List<String> cleanBarcodes = new ArrayList<>(orderedBarcodes.size());
        Set<String> uniqueRequested = new LinkedHashSet<>();
        for (String raw : orderedBarcodes) {
            if (raw == null || raw.trim().isEmpty()) {
                throw new StoreException(400, ERR_VALIDATION, "Danh sách chứa mã sách không hợp lệ.");
            }
            String trimmed = raw.trim();
            if (!uniqueRequested.add(trimmed)) {
                throw new StoreException(400, ERR_VALIDATION, "Danh sách sắp xếp chứa mã sách bị trùng.");
            }
            cleanBarcodes.add(trimmed);
        }

        try (Connection con = DBUtil.getConnection()) {
            boolean originalAutoCommit = con.getAutoCommit();
            con.setAutoCommit(false);
            try {
                if (shelfId != null && !lockShelfOwned(con, shelfId, cleanUser)) {
                    rollbackQuietly(con);
                    throw new StoreException(404, ERR_NOT_FOUND, "Không tìm thấy kệ sách.");
                }

                // Kiểm tra chống IDOR: mọi barcode client gửi phải thuộc sở hữu của username
                Set<String> allOwnedBarcodes = loadOwnedBarcodes(con, cleanUser);
                for (String bc : cleanBarcodes) {
                    if (!allOwnedBarcodes.contains(bc)) {
                        rollbackQuietly(con);
                        throw new StoreException(404, ERR_NOT_FOUND, "Không tìm thấy sách trong tủ sách của bạn.");
                    }
                }

                List<ItemIdBarcode> containerItems = lockContainerItems(con, cleanUser, shelfId);
                Map<String, Long> barcodeToId = new HashMap<>(containerItems.size());
                for (ItemIdBarcode row : containerItems) {
                    barcodeToId.put(row.barcode, row.id);
                }

                if (cleanBarcodes.size() != barcodeToId.size()) {
                    rollbackQuietly(con);
                    throw new StoreException(400, ERR_VALIDATION,
                            "Danh sách sắp xếp phải khớp đầy đủ các sách đang nằm trong kệ/kho này.");
                }
                List<Long> orderedIds = new ArrayList<>(cleanBarcodes.size());
                for (String bc : cleanBarcodes) {
                    Long id = barcodeToId.get(bc);
                    if (id == null) {
                        rollbackQuietly(con);
                        throw new StoreException(400, ERR_VALIDATION,
                                "Có sách không nằm trong kệ/kho đang sắp xếp.");
                    }
                    orderedIds.add(id);
                }

                batchUpdateItemPositions(con, cleanUser, orderedIds);

                List<BookshelfItem> updated = listContainerItemsInConnection(con, cleanUser, shelfId);
                con.commit();
                return updated;
            } catch (StoreException e) {
                rollbackQuietly(con);
                throw e;
            } catch (SQLException e) {
                rollbackQuietly(con);
                LOGGER.log(Level.SEVERE, "[BookshelfService] Error reordering items", e);
                throw new StoreException(500, ERR_DB, "Không thể sắp xếp lại sách lúc này.");
            } finally {
                restoreAutoCommitQuietly(con, originalAutoCommit);
            }
        } catch (SQLException e) {
            LOGGER.log(Level.SEVERE, "[BookshelfService] Connection error in reorderItems", e);
            throw new StoreException(500, ERR_DB, "Không thể sắp xếp lại sách lúc này.");
        }
    }

    @Override
    public ProgressUpdateResult updateProgress(String username, String bookBarcode, int progressPercent)
            throws StoreException {
        String cleanUser = requireUsername(username);
        String cleanBarcode = requireBarcode(bookBarcode);
        if (progressPercent < MIN_PROGRESS_PERCENT || progressPercent > MAX_PROGRESS_PERCENT) {
            throw new StoreException(400, ERR_VALIDATION, "Tiến độ đọc phải là số nguyên từ 0 đến 100.");
        }

        try (Connection con = DBUtil.getConnection()) {
            boolean originalAutoCommit = con.getAutoCommit();
            con.setAutoCommit(false);
            try {
                LockedItem locked = lockItemOwned(con, cleanUser, cleanBarcode);
                if (locked == null) {
                    rollbackQuietly(con);
                    throw new StoreException(404, ERR_NOT_FOUND, "Không tìm thấy sách trong tủ sách của bạn.");
                }

                LocalDateTime nowVn = currentVietnamDateTime();
                int currentYear = nowVn.getYear();
                GoalSnapshot goalBefore = loadGoalSnapshotInConnection(con, cleanUser, currentYear);

                LocalDateTime newStartedAt = locked.startedAt;
                if (progressPercent > 0 && newStartedAt == null) {
                    newStartedAt = nowVn;
                }

                LocalDateTime newFinishedAt;
                boolean justFinished = false;
                if (progressPercent == MAX_PROGRESS_PERCENT) {
                    if (locked.progressPercent < MAX_PROGRESS_PERCENT) {
                        newFinishedAt = nowVn;
                        justFinished = true;
                    } else {
                        newFinishedAt = locked.finishedAt != null ? locked.finishedAt : nowVn;
                    }
                } else {
                    newFinishedAt = null;
                }

                try (PreparedStatement ps = con.prepareStatement(SQL_UPDATE_ITEM_PROGRESS)) {
                    ps.setInt(1, progressPercent);
                    if (newStartedAt != null) {
                        ps.setObject(2, newStartedAt);
                    } else {
                        ps.setNull(2, Types.TIMESTAMP);
                    }
                    if (newFinishedAt != null) {
                        ps.setObject(3, newFinishedAt);
                    } else {
                        ps.setNull(3, Types.TIMESTAMP);
                    }
                    ps.setLong(4, locked.id);
                    ps.setString(5, cleanUser);
                    ps.executeUpdate();
                }

                BookshelfItem updatedItem = findItemOwnedInConnection(con, cleanUser, cleanBarcode);
                GoalSnapshot goalAfter = loadGoalSnapshotInConnection(con, cleanUser, currentYear);

                boolean goalReached = goalAfter != null
                        && goalAfter.getGoal() != null
                        && goalAfter.getGoal().getTargetBooks() > 0
                        && goalBefore.getCompletedBooks() < goalAfter.getGoal().getTargetBooks()
                        && goalAfter.getCompletedBooks() >= goalAfter.getGoal().getTargetBooks();

                con.commit();
                return new ProgressUpdateResult(updatedItem, justFinished, goalAfter, goalReached);
            } catch (StoreException e) {
                rollbackQuietly(con);
                throw e;
            } catch (SQLException e) {
                rollbackQuietly(con);
                LOGGER.log(Level.SEVERE, "[BookshelfService] Error updating progress for barcode=" + cleanBarcode, e);
                throw new StoreException(500, ERR_DB, "Không thể cập nhật tiến độ đọc lúc này.");
            } finally {
                restoreAutoCommitQuietly(con, originalAutoCommit);
            }
        } catch (SQLException e) {
            LOGGER.log(Level.SEVERE, "[BookshelfService] Connection error in updateProgress", e);
            throw new StoreException(500, ERR_DB, "Không thể cập nhật tiến độ đọc lúc này.");
        }
    }

    @Override
    public ReadingGoal setCurrentYearGoal(String username, int targetBooks) throws StoreException {
        String cleanUser = requireUsername(username);
        if (targetBooks < MIN_GOAL_TARGET_BOOKS || targetBooks > MAX_GOAL_TARGET_BOOKS) {
            throw new StoreException(400, ERR_VALIDATION,
                    "Mục tiêu đọc phải là số nguyên từ " + MIN_GOAL_TARGET_BOOKS + " đến " + MAX_GOAL_TARGET_BOOKS + " cuốn.");
        }

        int currentYear = currentVietnamYear();
        try (Connection con = DBUtil.getConnection()) {
            boolean originalAutoCommit = con.getAutoCommit();
            con.setAutoCommit(false);
            try {
                try (PreparedStatement ps = con.prepareStatement(SQL_UPSERT_GOAL)) {
                    ps.setString(1, cleanUser);
                    ps.setInt(2, currentYear);
                    ps.setInt(3, targetBooks);
                    ps.executeUpdate();
                }

                GoalSnapshot snapshot = loadGoalSnapshotInConnection(con, cleanUser, currentYear);
                con.commit();
                return snapshot.getGoal();
            } catch (SQLException e) {
                rollbackQuietly(con);
                LOGGER.log(Level.SEVERE, "[BookshelfService] Error setting reading goal", e);
                throw new StoreException(500, ERR_DB, "Không thể lưu mục tiêu đọc lúc này.");
            } finally {
                restoreAutoCommitQuietly(con, originalAutoCommit);
            }
        } catch (SQLException e) {
            LOGGER.log(Level.SEVERE, "[BookshelfService] Connection error in setCurrentYearGoal", e);
            throw new StoreException(500, ERR_DB, "Không thể lưu mục tiêu đọc lúc này.");
        }
    }

    @Override
    public GoalSnapshot deleteCurrentYearGoal(String username) throws StoreException {
        String cleanUser = requireUsername(username);
        int currentYear = currentVietnamYear();

        try (Connection con = DBUtil.getConnection()) {
            boolean originalAutoCommit = con.getAutoCommit();
            con.setAutoCommit(false);
            try {
                int deleted;
                try (PreparedStatement ps = con.prepareStatement(SQL_DELETE_GOAL)) {
                    ps.setString(1, cleanUser);
                    ps.setInt(2, currentYear);
                    deleted = ps.executeUpdate();
                }
                if (deleted == 0) {
                    rollbackQuietly(con);
                    throw new StoreException(404, ERR_NOT_FOUND, "Bạn chưa thiết lập mục tiêu đọc cho năm hiện tại.");
                }
                GoalSnapshot snapshot = loadGoalSnapshotInConnection(con, cleanUser, currentYear);
                con.commit();
                return snapshot;
            } catch (StoreException e) {
                rollbackQuietly(con);
                throw e;
            } catch (SQLException e) {
                rollbackQuietly(con);
                LOGGER.log(Level.SEVERE, "[BookshelfService] Error deleting reading goal", e);
                throw new StoreException(500, ERR_DB, "Không thể xóa mục tiêu đọc lúc này.");
            } finally {
                restoreAutoCommitQuietly(con, originalAutoCommit);
            }
        } catch (SQLException e) {
            LOGGER.log(Level.SEVERE, "[BookshelfService] Connection error in deleteCurrentYearGoal", e);
            throw new StoreException(500, ERR_DB, "Không thể xóa mục tiêu đọc lúc này.");
        }
    }

    // =========================================================================
    // Helper nghiệp vụ thuần (static để dễ tái sử dụng và kiểm thử)
    // =========================================================================

    public static String validateAndNormalizeShelfName(String rawName) throws StoreException {
        if (rawName == null) {
            throw new StoreException(400, ERR_VALIDATION, "Vui lòng nhập tên kệ sách.");
        }
        String cleaned = CONTROL_CHARS.matcher(rawName).replaceAll("").trim();
        if (cleaned.length() < MIN_SHELF_NAME_LENGTH) {
            throw new StoreException(400, ERR_VALIDATION, "Tên kệ sách không được để trống.");
        }
        if (cleaned.length() > MAX_SHELF_NAME_LENGTH) {
            throw new StoreException(400, ERR_VALIDATION,
                    "Tên kệ sách tối đa " + MAX_SHELF_NAME_LENGTH + " ký tự.");
        }
        return cleaned;
    }

    public static String validateAndNormalizeWoodTheme(String rawTheme, boolean allowNull) throws StoreException {
        if (rawTheme == null) {
            if (allowNull) {
                return null;
            }
            throw new StoreException(400, ERR_VALIDATION,
                    "Tông gỗ không hợp lệ. Chỉ chấp nhận: oak, walnut, maple, mahogany, espresso.");
        }
        String normalized = rawTheme.trim().toLowerCase(Locale.ROOT);
        if (normalized.isEmpty()) {
            if (allowNull) {
                return null;
            }
            throw new StoreException(400, ERR_VALIDATION,
                    "Tông gỗ không hợp lệ. Chỉ chấp nhận: oak, walnut, maple, mahogany, espresso.");
        }
        if (!ALLOWED_WOOD_THEMES.contains(normalized)) {
            throw new StoreException(400, ERR_VALIDATION,
                    "Tông gỗ không hợp lệ. Chỉ chấp nhận: oak, walnut, maple, mahogany, espresso.");
        }
        return normalized;
    }

    // =========================================================================
    // Internal JDBC helpers
    // =========================================================================

    private int syncPurchasedBooksInTransaction(Connection con, String username) throws SQLException {
        boolean originalAutoCommit = con.getAutoCommit();
        con.setAutoCommit(false);
        try {
            // Khóa dòng users của khách ngay đầu transaction để tuần tự hóa đồng bộ khi 2 tab mở cùng lúc
            if (!lockUserRow(con, username)) {
                con.rollback();
                return 0;
            }

            boolean isFirstSync = !hasAnyItem(con, username) && !hasAnyShelf(con, username);
            if (isFirstSync) {
                List<String> completedBarcodes = listCompletedBarcodesInConnection(con, username);
                if (completedBarcodes.isEmpty()) {
                    // Chưa có sách nào ở đơn COMPLETED -> KHÔNG tạo kệ rỗng
                    con.commit();
                    return 0;
                }

                long defaultShelfId;
                try (PreparedStatement psShelf = con.prepareStatement(SQL_INSERT_SHELF, Statement.RETURN_GENERATED_KEYS)) {
                    psShelf.setString(1, username);
                    psShelf.setString(2, DEFAULT_FIRST_SHELF_NAME);
                    psShelf.setInt(3, 0);
                    psShelf.setString(4, DEFAULT_FIRST_SHELF_THEME);
                    psShelf.executeUpdate();
                    try (ResultSet keys = psShelf.getGeneratedKeys()) {
                        if (!keys.next()) {
                            throw new SQLException("Failed to retrieve generated id for default bookshelf");
                        }
                        defaultShelfId = keys.getLong(1);
                    }
                }

                try (PreparedStatement psItems = con.prepareStatement(SQL_INSERT_FIRST_SYNC_ITEM)) {
                    for (int i = 0; i < completedBarcodes.size(); i++) {
                        psItems.setString(1, username);
                        psItems.setString(2, completedBarcodes.get(i));
                        psItems.setLong(3, defaultShelfId);
                        psItems.setInt(4, i);
                        psItems.addBatch();
                    }
                    psItems.executeBatch();
                }

                con.commit();
                return completedBarcodes.size();
            }

            // Các lần đồng bộ sau (đã có ít nhất 1 item hoặc 1 kệ): đưa sách mới vào kho (shelf_id NULL)
            int affected;
            try (PreparedStatement ps = con.prepareStatement(SQL_SYNC_PURCHASED_BOOKS)) {
                ps.setString(1, username);
                ps.setInt(2, SYNC_APPEND_POSITION);
                ps.setString(3, username);
                affected = ps.executeUpdate();
            }

            if (hasUnindexedWarehouseItems(con, username)) {
                List<ItemIdBarcode> warehouse = lockContainerItems(con, username, null);
                List<Long> ids = new ArrayList<>(warehouse.size());
                for (ItemIdBarcode row : warehouse) {
                    ids.add(row.id);
                }
                batchUpdateItemPositions(con, username, ids);
            }

            con.commit();
            return affected;
        } catch (SQLException e) {
            rollbackQuietly(con);
            throw e;
        } finally {
            restoreAutoCommitQuietly(con, originalAutoCommit);
        }
    }

    private boolean lockUserRow(Connection con, String username) throws SQLException {
        try (PreparedStatement ps = con.prepareStatement(SQL_LOCK_USER_ROW)) {
            ps.setString(1, username);
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next();
            }
        }
    }

    private boolean hasAnyItem(Connection con, String username) throws SQLException {
        try (PreparedStatement ps = con.prepareStatement(SQL_HAS_ANY_ITEM)) {
            ps.setString(1, username);
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next();
            }
        }
    }

    private boolean hasAnyShelf(Connection con, String username) throws SQLException {
        try (PreparedStatement ps = con.prepareStatement(SQL_HAS_ANY_SHELF)) {
            ps.setString(1, username);
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next();
            }
        }
    }

    private List<String> listCompletedBarcodesInConnection(Connection con, String username) throws SQLException {
        List<String> barcodes = new ArrayList<>();
        try (PreparedStatement ps = con.prepareStatement(SQL_SELECT_COMPLETED_BARCODES)) {
            ps.setString(1, username);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    barcodes.add(rs.getString(1));
                }
            }
        }
        return barcodes;
    }

    private boolean hasUnindexedWarehouseItems(Connection con, String username) throws SQLException {
        try (PreparedStatement ps = con.prepareStatement(SQL_HAS_UNINDEXED_WAREHOUSE)) {
            ps.setString(1, username);
            ps.setInt(2, SYNC_APPEND_POSITION);
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next();
            }
        }
    }

    private List<VirtualShelf> listShelvesInConnection(Connection con, String username) throws SQLException {
        List<VirtualShelf> shelves = new ArrayList<>();
        try (PreparedStatement ps = con.prepareStatement(SQL_LIST_SHELVES)) {
            ps.setString(1, username);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    shelves.add(mapShelf(rs));
                }
            }
        }
        return shelves;
    }

    private VirtualShelf findShelfOwnedInConnection(Connection con, long shelfId, String username) throws SQLException {
        try (PreparedStatement ps = con.prepareStatement(SQL_FIND_SHELF_OWNED)) {
            ps.setLong(1, shelfId);
            ps.setString(2, username);
            try (ResultSet rs = ps.executeQuery()) {
                if (rs.next()) {
                    return mapShelf(rs);
                }
                return null;
            }
        }
    }

    private List<Long> lockUserShelfIds(Connection con, String username) throws SQLException {
        List<Long> ids = new ArrayList<>();
        try (PreparedStatement ps = con.prepareStatement(SQL_LOCK_SHELVES_BY_USER)) {
            ps.setString(1, username);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    ids.add(rs.getLong(BookshelfDBConstants.COL_ID));
                }
            }
        }
        return ids;
    }

    private boolean lockShelfOwned(Connection con, long shelfId, String username) throws SQLException {
        try (PreparedStatement ps = con.prepareStatement(SQL_LOCK_SHELF_OWNED)) {
            ps.setLong(1, shelfId);
            ps.setString(2, username);
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next();
            }
        }
    }

    private List<BookshelfItem> listItemsInConnection(Connection con, String username) throws SQLException {
        List<BookshelfItem> items = new ArrayList<>();
        try (PreparedStatement ps = con.prepareStatement(SQL_LIST_ALL_ITEMS)) {
            ps.setString(1, username);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    items.add(mapItem(rs));
                }
            }
        }
        return items;
    }

    private List<BookshelfItem> listContainerItemsInConnection(Connection con, String username, Long shelfId)
            throws SQLException {
        List<BookshelfItem> items = new ArrayList<>();
        String sql = shelfId == null ? SQL_LIST_WAREHOUSE_ITEMS : SQL_LIST_SHELF_ITEMS;
        try (PreparedStatement ps = con.prepareStatement(sql)) {
            ps.setString(1, username);
            if (shelfId != null) {
                ps.setLong(2, shelfId);
            }
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    items.add(mapItem(rs));
                }
            }
        }
        return items;
    }

    private BookshelfItem findItemOwnedInConnection(Connection con, String username, String barcode)
            throws SQLException {
        try (PreparedStatement ps = con.prepareStatement(SQL_FIND_ITEM_OWNED)) {
            ps.setString(1, username);
            ps.setString(2, barcode);
            try (ResultSet rs = ps.executeQuery()) {
                if (rs.next()) {
                    return mapItem(rs);
                }
                return null;
            }
        }
    }

    private LockedItem lockItemOwned(Connection con, String username, String barcode) throws SQLException {
        try (PreparedStatement ps = con.prepareStatement(SQL_LOCK_ITEM_OWNED)) {
            ps.setString(1, username);
            ps.setString(2, barcode);
            try (ResultSet rs = ps.executeQuery()) {
                if (!rs.next()) {
                    return null;
                }
                long id = rs.getLong(BookshelfDBConstants.COL_ID);
                long shelfRaw = rs.getLong(BookshelfDBConstants.COL_ITEM_SHELF_ID);
                Long shelfId = rs.wasNull() ? null : shelfRaw;
                int position = rs.getInt(BookshelfDBConstants.COL_ITEM_POSITION);
                int progress = rs.getInt(BookshelfDBConstants.COL_ITEM_PROGRESS_PERCENT);
                LocalDateTime startedAt = rs.getObject(BookshelfDBConstants.COL_ITEM_STARTED_AT, LocalDateTime.class);
                LocalDateTime finishedAt = rs.getObject(BookshelfDBConstants.COL_ITEM_FINISHED_AT, LocalDateTime.class);
                return new LockedItem(id, shelfId, position, progress, startedAt, finishedAt);
            }
        }
    }

    private List<ItemIdBarcode> lockContainerItems(Connection con, String username, Long shelfId) throws SQLException {
        List<ItemIdBarcode> rows = new ArrayList<>();
        String sql = shelfId == null ? SQL_LOCK_WAREHOUSE_IDS : SQL_LOCK_SHELF_ITEM_IDS;
        try (PreparedStatement ps = con.prepareStatement(sql)) {
            ps.setString(1, username);
            if (shelfId != null) {
                ps.setLong(2, shelfId);
            }
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    rows.add(new ItemIdBarcode(
                            rs.getLong(BookshelfDBConstants.COL_ID),
                            rs.getString(BookshelfDBConstants.COL_ITEM_BOOK_BARCODE)));
                }
            }
        }
        return rows;
    }

    private Set<String> loadOwnedBarcodes(Connection con, String username) throws SQLException {
        Set<String> barcodes = new HashSet<>();
        try (PreparedStatement ps = con.prepareStatement(SQL_SELECT_OWNED_BARCODES)) {
            ps.setString(1, username);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    barcodes.add(rs.getString(1));
                }
            }
        }
        return barcodes;
    }

    private void batchUpdateItemPositions(Connection con, String username, List<Long> orderedIds) throws SQLException {
        if (orderedIds == null || orderedIds.isEmpty()) {
            return;
        }
        try (PreparedStatement ps = con.prepareStatement(SQL_UPDATE_ITEM_POSITION)) {
            for (int i = 0; i < orderedIds.size(); i++) {
                ps.setInt(1, i);
                ps.setLong(2, orderedIds.get(i));
                ps.setString(3, username);
                ps.addBatch();
            }
            ps.executeBatch();
        }
    }

    private GoalSnapshot loadGoalSnapshotInConnection(Connection con, String username, int year) throws SQLException {
        int completedCount = countFinishedInYear(con, username, year);
        ReadingGoal goal = null;
        try (PreparedStatement ps = con.prepareStatement(SQL_FIND_GOAL)) {
            ps.setString(1, username);
            ps.setInt(2, year);
            try (ResultSet rs = ps.executeQuery()) {
                if (rs.next()) {
                    goal = new ReadingGoal(
                            rs.getLong(BookshelfDBConstants.COL_ID),
                            rs.getString(BookshelfDBConstants.COL_USERNAME),
                            rs.getInt(BookshelfDBConstants.COL_GOAL_YEAR),
                            rs.getInt(BookshelfDBConstants.COL_GOAL_TARGET_BOOKS),
                            completedCount,
                            rs.getObject(BookshelfDBConstants.COL_CREATED_AT, LocalDateTime.class),
                            rs.getObject(BookshelfDBConstants.COL_UPDATED_AT, LocalDateTime.class)
                    );
                }
            }
        }
        return new GoalSnapshot(year, goal, completedCount);
    }

    private int countFinishedInYear(Connection con, String username, int year) throws SQLException {
        LocalDateTime start = LocalDateTime.of(year, 1, 1, 0, 0, 0);
        LocalDateTime endExclusive = LocalDateTime.of(year + 1, 1, 1, 0, 0, 0);
        try (PreparedStatement ps = con.prepareStatement(SQL_COUNT_FINISHED_IN_YEAR)) {
            ps.setString(1, username);
            ps.setObject(2, start);
            ps.setObject(3, endExclusive);
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next() ? rs.getInt(1) : 0;
            }
        }
    }

    private LocalDateTime currentVietnamDateTime() {
        return LocalDateTime.now(clock.withZone(VIETNAM_ZONE)).truncatedTo(ChronoUnit.SECONDS);
    }

    private int currentVietnamYear() {
        return currentVietnamDateTime().getYear();
    }

    private static VirtualShelf mapShelf(ResultSet rs) throws SQLException {
        return new VirtualShelf(
                rs.getLong(BookshelfDBConstants.COL_ID),
                rs.getString(BookshelfDBConstants.COL_USERNAME),
                rs.getString(BookshelfDBConstants.COL_SHELF_NAME),
                rs.getInt(BookshelfDBConstants.COL_SHELF_SORT_ORDER),
                rs.getString(BookshelfDBConstants.COL_SHELF_WOOD_THEME),
                rs.getObject(BookshelfDBConstants.COL_CREATED_AT, LocalDateTime.class),
                rs.getObject(BookshelfDBConstants.COL_UPDATED_AT, LocalDateTime.class)
        );
    }

    private static BookshelfItem mapItem(ResultSet rs) throws SQLException {
        BookshelfItem item = new BookshelfItem();
        item.setId(rs.getLong(BookshelfDBConstants.COL_ID));
        item.setUsername(rs.getString(BookshelfDBConstants.COL_USERNAME));
        item.setBookBarcode(rs.getString(BookshelfDBConstants.COL_ITEM_BOOK_BARCODE));
        long shelfRaw = rs.getLong(BookshelfDBConstants.COL_ITEM_SHELF_ID);
        item.setShelfId(rs.wasNull() ? null : shelfRaw);
        item.setPosition(rs.getInt(BookshelfDBConstants.COL_ITEM_POSITION));
        item.setProgressPercent(rs.getInt(BookshelfDBConstants.COL_ITEM_PROGRESS_PERCENT));
        item.setStartedAt(rs.getObject(BookshelfDBConstants.COL_ITEM_STARTED_AT, LocalDateTime.class));
        item.setFinishedAt(rs.getObject(BookshelfDBConstants.COL_ITEM_FINISHED_AT, LocalDateTime.class));
        item.setAddedAt(rs.getObject(BookshelfDBConstants.COL_ITEM_ADDED_AT, LocalDateTime.class));
        item.setUpdatedAt(rs.getObject(BookshelfDBConstants.COL_UPDATED_AT, LocalDateTime.class));
        item.setBookName(rs.getString("book_name"));
        item.setBookAuthor(rs.getString("book_author"));
        item.setBookImageUrl(rs.getString("book_image_url"));
        item.setBookStatus(rs.getString("book_status"));
        return item;
    }

    private static List<Long> extractIdsWithout(List<ItemIdBarcode> rows, long excludedId) {
        List<Long> ids = new ArrayList<>(rows.size());
        for (ItemIdBarcode row : rows) {
            if (row.id != excludedId) {
                ids.add(row.id);
            }
        }
        return ids;
    }

    private static int clampInsertIndex(Integer targetPosition, int listSize) {
        if (targetPosition == null || targetPosition >= listSize) {
            return listSize;
        }
        return Math.max(0, targetPosition);
    }

    private static int compareContainerOrder(Long a, Long b) {
        if (Objects.equals(a, b)) {
            return 0;
        }
        if (a == null) {
            return 1;
        }
        if (b == null) {
            return -1;
        }
        return Long.compare(a, b);
    }

    private static boolean isDuplicateKeyError(SQLException e) {
        if (e == null) {
            return false;
        }
        if (e.getErrorCode() == MYSQL_ERR_DUPLICATE_ENTRY) {
            return true;
        }
        String state = e.getSQLState();
        String msg = e.getMessage();
        return "23000".equals(state) && msg != null && msg.toLowerCase(Locale.ROOT).contains("duplicate");
    }

    private static String requireUsername(String username) throws StoreException {
        if (username == null || username.trim().isEmpty()) {
            throw new StoreException(400, ERR_VALIDATION, "Thiếu thông tin tài khoản.");
        }
        return username.trim();
    }

    private static String requireBarcode(String barcode) throws StoreException {
        if (barcode == null || barcode.trim().isEmpty()) {
            throw new StoreException(400, ERR_VALIDATION, "Thiếu mã sách (barcode).");
        }
        return barcode.trim();
    }

    private static void rollbackQuietly(Connection con) {
        if (con == null) {
            return;
        }
        try {
            con.rollback();
        } catch (SQLException e) {
            LOGGER.log(Level.WARNING, "[BookshelfService] Rollback failed", e);
        }
    }

    private static void restoreAutoCommitQuietly(Connection con, boolean originalAutoCommit) {
        if (con == null) {
            return;
        }
        try {
            con.setAutoCommit(originalAutoCommit);
        } catch (SQLException e) {
            LOGGER.log(Level.WARNING, "[BookshelfService] Restore autoCommit failed", e);
        }
    }

    private static final class ItemIdBarcode {
        final long id;
        final String barcode;

        ItemIdBarcode(long id, String barcode) {
            this.id = id;
            this.barcode = barcode;
        }
    }

    private static final class LockedItem {
        final long id;
        final Long shelfId;
        final int position;
        final int progressPercent;
        final LocalDateTime startedAt;
        final LocalDateTime finishedAt;

        LockedItem(long id, Long shelfId, int position, int progressPercent,
                   LocalDateTime startedAt, LocalDateTime finishedAt) {
            this.id = id;
            this.shelfId = shelfId;
            this.position = position;
            this.progressPercent = progressPercent;
            this.startedAt = startedAt;
            this.finishedAt = finishedAt;
        }
    }
}
