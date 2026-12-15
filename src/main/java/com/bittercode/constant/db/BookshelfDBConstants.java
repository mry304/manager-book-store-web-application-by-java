package com.bittercode.constant.db;

/**
 * Tên bảng và tên cột cho tính năng Quản lý kệ sách ảo và thử thách đọc (UC10).
 */
public interface BookshelfDBConstants {

    String TABLE_SHELVES = "bookshelf_shelves";
    String TABLE_ITEMS = "bookshelf_items";
    String TABLE_GOALS = "reading_goals";

    // Cột dùng chung
    String COL_ID = "id";
    String COL_USERNAME = "username";
    String COL_CREATED_AT = "created_at";
    String COL_UPDATED_AT = "updated_at";

    // Cột bảng bookshelf_shelves
    String COL_SHELF_NAME = "name";
    String COL_SHELF_SORT_ORDER = "sort_order";
    String COL_SHELF_WOOD_THEME = "wood_theme";

    // Cột bảng bookshelf_items
    String COL_ITEM_BOOK_BARCODE = "book_barcode";
    String COL_ITEM_SHELF_ID = "shelf_id";
    String COL_ITEM_POSITION = "position";
    String COL_ITEM_PROGRESS_PERCENT = "progress_percent";
    String COL_ITEM_STARTED_AT = "started_at";
    String COL_ITEM_FINISHED_AT = "finished_at";
    String COL_ITEM_ADDED_AT = "added_at";

    // Cột bảng reading_goals
    String COL_GOAL_YEAR = "goal_year";
    String COL_GOAL_TARGET_BOOKS = "target_books";
}
