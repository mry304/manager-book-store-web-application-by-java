-- ============================================================
-- Migration: AddVirtualBookshelfTables.sql
-- Mục đích : Giai đoạn 1 - Tạo schema cho tính năng
--            "Quản lý kệ sách ảo và thử thách đọc" (UC10)
-- Database : onlinebookstore
-- Phiên bản giả định: MySQL 8.x (>= 8.0.16, tương thích driver mysql-connector-java 8.0.28)
-- Lưu ý    :
--   - MySQL 8.0.16+ hỗ trợ và thực thi đầy đủ CHECK constraint (kể cả CHECK đa cột).
--   - Bảng users và books (trong CreateDatastore.sql) không khai báo tường minh
--     CHARSET/COLLATE nên kế thừa cấu hình mặc định của CSDL tại thời điểm tạo.
--   - Để tránh lỗi lệch collation (ERROR 3780) khi tạo FK tham chiếu đồng thời
--     users(username) VÀ books(barcode), đồng thời vẫn đảm bảo ENGINE=InnoDB và
--     DEFAULT CHARSET=utf8mb4 cho tiếng Việt, Stored Procedure tạm bên dưới đọc
--     CHARACTER_SET_NAME & COLLATION_NAME thực tế của cả hai cột tham chiếu từ
--     information_schema.columns rồi tạo 3 bảng một cách idempotent.
--   - KHÔNG chỉnh sửa các bảng hiện có (books, orders, order_details, users).
-- ============================================================

USE onlinebookstore;

DROP PROCEDURE IF EXISTS create_virtual_bookshelf_tables;
DELIMITER //

CREATE PROCEDURE create_virtual_bookshelf_tables()
BEGIN
    DECLARE v_not_found       TINYINT(1) DEFAULT 0;

    DECLARE v_user_charset    VARCHAR(64) DEFAULT NULL;
    DECLARE v_user_collation  VARCHAR(64) DEFAULT NULL;
    DECLARE v_book_charset    VARCHAR(64) DEFAULT NULL;
    DECLARE v_book_collation  VARCHAR(64) DEFAULT NULL;

    DECLARE v_table_collation VARCHAR(64) DEFAULT NULL;
    DECLARE v_table_options   VARCHAR(255);
    DECLARE v_username_col    VARCHAR(255);
    DECLARE v_barcode_col     VARCHAR(255);

    DECLARE CONTINUE HANDLER FOR NOT FOUND
        SET v_not_found = 1;

    -- 1. Đọc charset/collation thực tế của users.username
    SET v_not_found = 0;
    SELECT CHARACTER_SET_NAME, COLLATION_NAME
      INTO v_user_charset, v_user_collation
    FROM information_schema.columns
    WHERE table_schema = DATABASE()
      AND table_name   = 'users'
      AND column_name  = 'username'
    LIMIT 1;
    IF v_not_found = 1 THEN
        SET v_user_charset = NULL;
        SET v_user_collation = NULL;
    END IF;

    -- 2. Đọc charset/collation thực tế của books.barcode
    SET v_not_found = 0;
    SELECT CHARACTER_SET_NAME, COLLATION_NAME
      INTO v_book_charset, v_book_collation
    FROM information_schema.columns
    WHERE table_schema = DATABASE()
      AND table_name   = 'books'
      AND column_name  = 'barcode'
    LIMIT 1;
    IF v_not_found = 1 THEN
        SET v_book_charset = NULL;
        SET v_book_collation = NULL;
    END IF;

    -- 3. Chọn DEFAULT CHARSET=utf8mb4 và COLLATE phù hợp nhất cho các bảng mới
    IF v_user_charset = 'utf8mb4' AND v_user_collation IS NOT NULL THEN
        SET v_table_collation = v_user_collation;
        SET v_table_options   = CONCAT('ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=', v_user_collation);
    ELSEIF v_book_charset = 'utf8mb4' AND v_book_collation IS NOT NULL THEN
        SET v_table_collation = v_book_collation;
        SET v_table_options   = CONCAT('ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=', v_book_collation);
    ELSE
        SET v_table_collation = NULL;
        SET v_table_options   = 'ENGINE=InnoDB DEFAULT CHARSET=utf8mb4';
    END IF;

    -- 4. Khớp tuyệt đối charset/collation cột username với users.username (tránh ERROR 3780)
    IF v_user_charset IS NOT NULL AND v_user_collation IS NOT NULL
       AND (v_user_charset <> 'utf8mb4' OR v_table_collation IS NULL OR v_user_collation <> v_table_collation) THEN
        SET v_username_col = CONCAT(
            'username VARCHAR(100) CHARACTER SET ', v_user_charset,
            ' COLLATE ', v_user_collation, ' NOT NULL,'
        );
    ELSE
        SET v_username_col = 'username VARCHAR(100) NOT NULL,';
    END IF;

    -- 5. Khớp tuyệt đối charset/collation cột book_barcode với books.barcode (tránh ERROR 3780)
    IF v_book_charset IS NOT NULL AND v_book_collation IS NOT NULL
       AND (v_book_charset <> 'utf8mb4' OR v_table_collation IS NULL OR v_book_collation <> v_table_collation) THEN
        SET v_barcode_col = CONCAT(
            'book_barcode VARCHAR(100) CHARACTER SET ', v_book_charset,
            ' COLLATE ', v_book_collation, ' NOT NULL,'
        );
    ELSE
        SET v_barcode_col = 'book_barcode VARCHAR(100) NOT NULL,';
    END IF;

    -- ========================================================================
    -- Bảng 1: bookshelf_shelves — Các kệ sách tùy chỉnh của khách hàng
    -- ========================================================================
    SET @sql_bookshelf_shelves = CONCAT(
        'CREATE TABLE IF NOT EXISTS bookshelf_shelves (',
        '    id         BIGINT AUTO_INCREMENT PRIMARY KEY,',
        '    ', v_username_col,
        '    name       VARCHAR(60) NOT NULL,',
        '    sort_order INT NOT NULL DEFAULT 0,',
        '    wood_theme VARCHAR(30) DEFAULT NULL,',
        '    created_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,',
        '    updated_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,',
        '    CONSTRAINT fk_bsshelf_user FOREIGN KEY (username) REFERENCES users(username) ON DELETE CASCADE,',
        '    UNIQUE KEY uq_bsshelf_user_name (username, name),',
        '    INDEX idx_bsshelf_user_sort (username, sort_order, id)',
        ') ', v_table_options
    );

    PREPARE stmt_shelves FROM @sql_bookshelf_shelves;
    EXECUTE stmt_shelves;
    DEALLOCATE PREPARE stmt_shelves;

    -- ========================================================================
    -- Bảng 2: bookshelf_items — Kho sách cá nhân & tiến độ đọc của khách hàng
    --   - shelf_id IS NULL: sách đang ở "Kho sách đã mua", chưa xếp lên kệ.
    --   - Khi xóa kệ: ON DELETE SET NULL đưa sách về kho, giữ nguyên tiến độ đọc.
    --   - FK books(barcode) dùng ON DELETE RESTRICT (không xóa mất sách đã mua).
    --   - CHECK chk_bsitem_finished đảm bảo finished_at chỉ NOT NULL khi progress_percent = 100.
    -- ========================================================================
    SET @sql_bookshelf_items = CONCAT(
        'CREATE TABLE IF NOT EXISTS bookshelf_items (',
        '    id               BIGINT AUTO_INCREMENT PRIMARY KEY,',
        '    ', v_username_col,
        '    ', v_barcode_col,
        '    shelf_id         BIGINT DEFAULT NULL,',
        '    position         INT NOT NULL DEFAULT 0,',
        '    progress_percent TINYINT UNSIGNED NOT NULL DEFAULT 0,',
        '    started_at       DATETIME DEFAULT NULL,',
        '    finished_at      DATETIME DEFAULT NULL,',
        '    added_at         DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,',
        '    updated_at       DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,',
        '    CONSTRAINT chk_bsitem_progress CHECK (progress_percent <= 100),',
        '    CONSTRAINT chk_bsitem_finished CHECK (finished_at IS NULL OR progress_percent = 100),',
        '    CONSTRAINT fk_bsitem_user  FOREIGN KEY (username)     REFERENCES users(username)          ON DELETE CASCADE,',
        '    CONSTRAINT fk_bsitem_book  FOREIGN KEY (book_barcode) REFERENCES books(barcode)           ON DELETE RESTRICT,',
        '    CONSTRAINT fk_bsitem_shelf FOREIGN KEY (shelf_id)     REFERENCES bookshelf_shelves(id)    ON DELETE SET NULL,',
        '    UNIQUE KEY uq_bsitem_user_book (username, book_barcode),',
        '    INDEX idx_bsitem_user_shelf_pos (username, shelf_id, position),',
        '    INDEX idx_bsitem_user_finished  (username, finished_at),',
        '    INDEX idx_bsitem_book           (book_barcode),',
        '    INDEX idx_bsitem_shelf          (shelf_id)',
        ') ', v_table_options
    );

    PREPARE stmt_items FROM @sql_bookshelf_items;
    EXECUTE stmt_items;
    DEALLOCATE PREPARE stmt_items;

    -- ========================================================================
    -- Bảng 3: reading_goals — Mục tiêu số cuốn sách đọc trong năm của khách hàng
    -- ========================================================================
    SET @sql_reading_goals = CONCAT(
        'CREATE TABLE IF NOT EXISTS reading_goals (',
        '    id           BIGINT AUTO_INCREMENT PRIMARY KEY,',
        '    ', v_username_col,
        '    goal_year    SMALLINT NOT NULL,',
        '    target_books INT NOT NULL,',
        '    created_at   DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,',
        '    updated_at   DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,',
        '    CONSTRAINT chk_rgoal_target CHECK (target_books >= 1 AND target_books <= 200),',
        '    CONSTRAINT fk_rgoal_user FOREIGN KEY (username) REFERENCES users(username) ON DELETE CASCADE,',
        '    UNIQUE KEY uq_rgoal_user_year (username, goal_year)',
        ') ', v_table_options
    );

    PREPARE stmt_goals FROM @sql_reading_goals;
    EXECUTE stmt_goals;
    DEALLOCATE PREPARE stmt_goals;
END //

DELIMITER ;
CALL create_virtual_bookshelf_tables();
DROP PROCEDURE IF EXISTS create_virtual_bookshelf_tables;
