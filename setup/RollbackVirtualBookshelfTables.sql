-- ============================================================
-- Rollback: RollbackVirtualBookshelfTables.sql
-- Mục đích : Hoàn tác toàn bộ 3 bảng được tạo bởi AddVirtualBookshelfTables.sql
--            một cách an toàn và chạy lại được (idempotent).
-- Database : onlinebookstore
-- Phiên bản giả định: MySQL 8.x (>= 8.0.16)
-- Lưu ý    :
--   - Chỉ xóa 3 bảng mới theo thứ tự ngược phụ thuộc khóa ngoại:
--     bookshelf_items -> bookshelf_shelves -> reading_goals.
--   - KHÔNG đụng tới các bảng hiện có (books, orders, order_details, users).
-- ============================================================

USE onlinebookstore;

DROP TABLE IF EXISTS bookshelf_items;
DROP TABLE IF EXISTS bookshelf_shelves;
DROP TABLE IF EXISTS reading_goals;
