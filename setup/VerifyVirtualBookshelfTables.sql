-- ============================================================
-- Verify: VerifyVirtualBookshelfTables.sql
-- Mục đích : Kiểm tra cấu trúc 3 bảng bookshelf_shelves, bookshelf_items,
--            reading_goals (cột, charset/collation, FK, CHECK, UNIQUE, INDEX)
--            và kiểm chứng các hành vi INSERT / UNIQUE / CHECK / FK
--            (RESTRICT, SET NULL, CASCADE) trong START TRANSACTION ... ROLLBACK
--            mà không để lại dữ liệu rác.
-- Database : onlinebookstore
-- Phiên bản giả định: MySQL 8.x (>= 8.0.16)
-- Cách chạy: mysql -u root -p onlinebookstore < setup/VerifyVirtualBookshelfTables.sql
-- ============================================================

USE onlinebookstore;

-- 1. Kiểm tra sự tồn tại của 3 bảng mới
SHOW TABLES LIKE 'bookshelf_shelves';
SHOW TABLES LIKE 'bookshelf_items';
SHOW TABLES LIKE 'reading_goals';

-- 2. Kiểm tra cột, kiểu dữ liệu, mặc định và collation (đối chiếu với users.username và books.barcode)
SHOW FULL COLUMNS FROM users LIKE 'username';
SHOW FULL COLUMNS FROM books LIKE 'barcode';
SHOW FULL COLUMNS FROM bookshelf_shelves;
SHOW FULL COLUMNS FROM bookshelf_items;
SHOW FULL COLUMNS FROM reading_goals;

-- 3. Kiểm tra các INDEX và UNIQUE KEY
SHOW INDEX FROM bookshelf_shelves;
SHOW INDEX FROM bookshelf_items;
SHOW INDEX FROM reading_goals;

-- 4. Kiểm tra các ràng buộc khóa ngoại và quy tắc ON DELETE (CASCADE / RESTRICT / SET NULL)
SELECT
    kcu.table_name,
    kcu.constraint_name,
    kcu.column_name,
    kcu.referenced_table_name,
    kcu.referenced_column_name,
    rc.delete_rule,
    rc.update_rule
FROM information_schema.key_column_usage kcu
JOIN information_schema.referential_constraints rc
  ON kcu.constraint_schema = rc.constraint_schema
 AND kcu.table_name        = rc.table_name
 AND kcu.constraint_name   = rc.constraint_name
WHERE kcu.table_schema = DATABASE()
  AND kcu.table_name IN ('bookshelf_shelves', 'bookshelf_items', 'reading_goals')
  AND kcu.referenced_table_name IS NOT NULL
ORDER BY kcu.table_name, kcu.constraint_name;

-- 5. Kiểm tra các CHECK constraint trên bookshelf_items và reading_goals
SELECT
    tc.table_name,
    tc.constraint_name,
    tc.constraint_type,
    cc.check_clause
FROM information_schema.table_constraints tc
JOIN information_schema.check_constraints cc
  ON tc.constraint_schema = cc.constraint_schema
 AND tc.constraint_name   = cc.constraint_name
WHERE tc.table_schema = DATABASE()
  AND tc.table_name IN ('bookshelf_shelves', 'bookshelf_items', 'reading_goals')
ORDER BY tc.table_name, tc.constraint_name;

-- 6. Kiểm tra định nghĩa DDL đầy đủ của 3 bảng
SHOW CREATE TABLE bookshelf_shelves;
SHOW CREATE TABLE bookshelf_items;
SHOW CREATE TABLE reading_goals;

-- 7. Bài test INSERT, UNIQUE, CHECK và FK (RESTRICT / SET NULL / CASCADE)
--    trong START TRANSACTION ... ROLLBACK (không để lại dữ liệu rác).
DROP PROCEDURE IF EXISTS verify_virtual_bookshelf_constraints;
DELIMITER //

CREATE PROCEDURE verify_virtual_bookshelf_constraints()
BEGIN
    DECLARE v_test_user          VARCHAR(100) DEFAULT '__verify_bs_user__';
    DECLARE v_test_book          VARCHAR(100) DEFAULT '__VERIFY_BS_BOOK__';
    DECLARE v_shelf_id           BIGINT DEFAULT NULL;
    DECLARE v_item_id            BIGINT DEFAULT NULL;
    DECLARE v_goal_id            BIGINT DEFAULT NULL;
    DECLARE v_errno              INT DEFAULT 0;

    DECLARE v_err_uq_shelf       INT DEFAULT 0;
    DECLARE v_err_uq_item        INT DEFAULT 0;
    DECLARE v_err_uq_goal        INT DEFAULT 0;
    DECLARE v_err_chk_prog_101   INT DEFAULT 0;
    DECLARE v_err_chk_fin_50     INT DEFAULT 0;
    DECLARE v_err_valid_fin_100  INT DEFAULT 0;
    DECLARE v_err_chk_goal_0     INT DEFAULT 0;
    DECLARE v_err_chk_goal_201   INT DEFAULT 0;
    DECLARE v_err_fk_book_restr  INT DEFAULT 0;

    DECLARE v_item_after_shelf_del   INT DEFAULT 0;
    DECLARE v_shelf_id_after_del     BIGINT DEFAULT -1;
    DECLARE v_shelves_after_user_del INT DEFAULT -1;
    DECLARE v_items_after_user_del   INT DEFAULT -1;
    DECLARE v_goals_after_user_del   INT DEFAULT -1;

    DECLARE EXIT HANDLER FOR SQLEXCEPTION
    BEGIN
        ROLLBACK;
        RESIGNAL;
    END;

    START TRANSACTION;

    -- Tạo user và book tạm trong cùng transaction (sẽ bị ROLLBACK ở cuối)
    INSERT INTO users (username, password, firstname, lastname, address, phone, mailid, usertype)
    VALUES (v_test_user, 'verify_only', 'Verify', 'Bookshelf', 'Test Address', '0000000000', 'verify_bs@example.local', 2);

    INSERT INTO books (barcode, name, author, price, quantity)
    VALUES (v_test_book, '[VERIFY] Sách kiểm tra kệ ảo', 'Tác giả kiểm tra', 100000, 1);

    -- 7a. INSERT hợp lệ vào cả 3 bảng
    INSERT INTO bookshelf_shelves (username, name, sort_order, wood_theme)
    VALUES (v_test_user, 'Kệ kiểm tra 1', 1, 'oak');
    SET v_shelf_id = LAST_INSERT_ID();

    INSERT INTO bookshelf_items (username, book_barcode, shelf_id, position, progress_percent, started_at, finished_at)
    VALUES (v_test_user, v_test_book, v_shelf_id, 0, 50, NOW(), NULL);
    SET v_item_id = LAST_INSERT_ID();

    INSERT INTO reading_goals (username, goal_year, target_books)
    VALUES (v_test_user, 2026, 24);
    SET v_goal_id = LAST_INSERT_ID();

    -- 7b. Kiểm tra UNIQUE(username, name) trên bookshelf_shelves -> kỳ vọng ERROR 1062
    BEGIN
        DECLARE CONTINUE HANDLER FOR SQLEXCEPTION
        BEGIN
            GET DIAGNOSTICS CONDITION 1 v_errno = MYSQL_ERRNO;
        END;
        SET v_errno = 0;
        INSERT INTO bookshelf_shelves (username, name, sort_order)
        VALUES (v_test_user, 'Kệ kiểm tra 1', 2);
        SET v_err_uq_shelf = v_errno;
    END;

    -- 7c. Kiểm tra UNIQUE(username, book_barcode) trên bookshelf_items -> kỳ vọng ERROR 1062
    BEGIN
        DECLARE CONTINUE HANDLER FOR SQLEXCEPTION
        BEGIN
            GET DIAGNOSTICS CONDITION 1 v_errno = MYSQL_ERRNO;
        END;
        SET v_errno = 0;
        INSERT INTO bookshelf_items (username, book_barcode, shelf_id, position, progress_percent)
        VALUES (v_test_user, v_test_book, NULL, 0, 0);
        SET v_err_uq_item = v_errno;
    END;

    -- 7d. Kiểm tra UNIQUE(username, goal_year) trên reading_goals -> kỳ vọng ERROR 1062
    BEGIN
        DECLARE CONTINUE HANDLER FOR SQLEXCEPTION
        BEGIN
            GET DIAGNOSTICS CONDITION 1 v_errno = MYSQL_ERRNO;
        END;
        SET v_errno = 0;
        INSERT INTO reading_goals (username, goal_year, target_books)
        VALUES (v_test_user, 2026, 12);
        SET v_err_uq_goal = v_errno;
    END;

    -- 7e. Kiểm tra CHECK progress_percent <= 100 -> kỳ vọng ERROR 3819
    BEGIN
        DECLARE CONTINUE HANDLER FOR SQLEXCEPTION
        BEGIN
            GET DIAGNOSTICS CONDITION 1 v_errno = MYSQL_ERRNO;
        END;
        SET v_errno = 0;
        UPDATE bookshelf_items
        SET progress_percent = 101
        WHERE id = v_item_id;
        SET v_err_chk_prog_101 = v_errno;
    END;

    -- 7f. Kiểm tra CHECK finished_at chỉ NOT NULL khi progress_percent = 100 -> kỳ vọng ERROR 3819
    BEGIN
        DECLARE CONTINUE HANDLER FOR SQLEXCEPTION
        BEGIN
            GET DIAGNOSTICS CONDITION 1 v_errno = MYSQL_ERRNO;
        END;
        SET v_errno = 0;
        UPDATE bookshelf_items
        SET progress_percent = 50, finished_at = NOW()
        WHERE id = v_item_id;
        SET v_err_chk_fin_50 = v_errno;
    END;

    -- 7g. Kiểm tra cập nhật hợp lệ: progress_percent = 100 kèm finished_at = NOW() -> kỳ vọng thành công (0)
    BEGIN
        DECLARE CONTINUE HANDLER FOR SQLEXCEPTION
        BEGIN
            GET DIAGNOSTICS CONDITION 1 v_errno = MYSQL_ERRNO;
        END;
        SET v_errno = 0;
        UPDATE bookshelf_items
        SET progress_percent = 100, finished_at = NOW()
        WHERE id = v_item_id;
        SET v_err_valid_fin_100 = v_errno;
    END;

    -- 7h. Kiểm tra CHECK target_books >= 1 và <= 200 -> kỳ vọng ERROR 3819
    BEGIN
        DECLARE CONTINUE HANDLER FOR SQLEXCEPTION
        BEGIN
            GET DIAGNOSTICS CONDITION 1 v_errno = MYSQL_ERRNO;
        END;
        SET v_errno = 0;
        UPDATE reading_goals SET target_books = 0 WHERE id = v_goal_id;
        SET v_err_chk_goal_0 = v_errno;
    END;

    BEGIN
        DECLARE CONTINUE HANDLER FOR SQLEXCEPTION
        BEGIN
            GET DIAGNOSTICS CONDITION 1 v_errno = MYSQL_ERRNO;
        END;
        SET v_errno = 0;
        UPDATE reading_goals SET target_books = 201 WHERE id = v_goal_id;
        SET v_err_chk_goal_201 = v_errno;
    END;

    -- 7i. Kiểm tra FK books(barcode) ON DELETE RESTRICT -> kỳ vọng ERROR 1451
    BEGIN
        DECLARE CONTINUE HANDLER FOR SQLEXCEPTION
        BEGIN
            GET DIAGNOSTICS CONDITION 1 v_errno = MYSQL_ERRNO;
        END;
        SET v_errno = 0;
        DELETE FROM books WHERE barcode = v_test_book;
        SET v_err_fk_book_restr = v_errno;
    END;

    -- 7j. Kiểm tra FK bookshelf_shelves(id) ON DELETE SET NULL -> sách giữ lại với shelf_id = NULL
    DELETE FROM bookshelf_shelves WHERE id = v_shelf_id;

    SELECT COUNT(*), MAX(shelf_id)
      INTO v_item_after_shelf_del, v_shelf_id_after_del
    FROM bookshelf_items
    WHERE id = v_item_id;

    -- 7k. Kiểm tra FK users(username) ON DELETE CASCADE cho cả 3 bảng
    INSERT INTO bookshelf_shelves (username, name, sort_order)
    VALUES (v_test_user, 'Kệ kiểm tra cascade', 2);

    DELETE FROM users WHERE username = v_test_user;

    SELECT COUNT(*) INTO v_shelves_after_user_del FROM bookshelf_shelves WHERE username = v_test_user;
    SELECT COUNT(*) INTO v_items_after_user_del   FROM bookshelf_items   WHERE username = v_test_user;
    SELECT COUNT(*) INTO v_goals_after_user_del   FROM reading_goals     WHERE username = v_test_user;

    ROLLBACK;

    -- Báo cáo kết quả tổng hợp
    SELECT 'insert_valid_rows' AS test_name,
           IF(v_shelf_id > 0 AND v_item_id > 0 AND v_goal_id > 0, 'PASS', 'FAIL') AS status,
           CONCAT('shelf=', v_shelf_id, ', item=', v_item_id, ', goal=', v_goal_id) AS detail
    UNION ALL
    SELECT 'uq_bsshelf_user_name (expect 1062)',
           IF(v_err_uq_shelf = 1062, 'PASS', 'FAIL'),
           CONCAT('mysql_errno=', v_err_uq_shelf)
    UNION ALL
    SELECT 'uq_bsitem_user_book (expect 1062)',
           IF(v_err_uq_item = 1062, 'PASS', 'FAIL'),
           CONCAT('mysql_errno=', v_err_uq_item)
    UNION ALL
    SELECT 'uq_rgoal_user_year (expect 1062)',
           IF(v_err_uq_goal = 1062, 'PASS', 'FAIL'),
           CONCAT('mysql_errno=', v_err_uq_goal)
    UNION ALL
    SELECT 'chk_bsitem_progress > 100 (expect 3819)',
           IF(v_err_chk_prog_101 = 3819, 'PASS', 'FAIL'),
           CONCAT('mysql_errno=', v_err_chk_prog_101)
    UNION ALL
    SELECT 'chk_bsitem_finished at 50% (expect 3819)',
           IF(v_err_chk_fin_50 = 3819, 'PASS', 'FAIL'),
           CONCAT('mysql_errno=', v_err_chk_fin_50)
    UNION ALL
    SELECT 'valid_finished_at_100% (expect 0)',
           IF(v_err_valid_fin_100 = 0, 'PASS', 'FAIL'),
           CONCAT('mysql_errno=', v_err_valid_fin_100)
    UNION ALL
    SELECT 'chk_rgoal_target = 0 (expect 3819)',
           IF(v_err_chk_goal_0 = 3819, 'PASS', 'FAIL'),
           CONCAT('mysql_errno=', v_err_chk_goal_0)
    UNION ALL
    SELECT 'chk_rgoal_target = 201 (expect 3819)',
           IF(v_err_chk_goal_201 = 3819, 'PASS', 'FAIL'),
           CONCAT('mysql_errno=', v_err_chk_goal_201)
    UNION ALL
    SELECT 'fk_bsitem_book ON DELETE RESTRICT (expect 1451)',
           IF(v_err_fk_book_restr = 1451, 'PASS', 'FAIL'),
           CONCAT('mysql_errno=', v_err_fk_book_restr)
    UNION ALL
    SELECT 'fk_bsitem_shelf ON DELETE SET NULL',
           IF(v_item_after_shelf_del = 1 AND v_shelf_id_after_del IS NULL, 'PASS', 'FAIL'),
           CONCAT('item_count=', v_item_after_shelf_del, ', shelf_id=', COALESCE(CAST(v_shelf_id_after_del AS CHAR), 'NULL'))
    UNION ALL
    SELECT 'fk_user ON DELETE CASCADE (3 tables)',
           IF(v_shelves_after_user_del = 0 AND v_items_after_user_del = 0 AND v_goals_after_user_del = 0, 'PASS', 'FAIL'),
           CONCAT('shelves=', v_shelves_after_user_del, ', items=', v_items_after_user_del, ', goals=', v_goals_after_user_del);
END //

DELIMITER ;
CALL verify_virtual_bookshelf_constraints();
DROP PROCEDURE IF EXISTS verify_virtual_bookshelf_constraints;
