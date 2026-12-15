-- ============================================================
-- Verify: VerifyAiChatTables.sql
-- Mục đích : Kiểm tra cấu trúc 2 bảng chat_conversations, chat_messages
--            (cột, charset/collation, FK, CHECK, INDEX) và kiểm chứng
--            ON DELETE CASCADE trong START TRANSACTION ... ROLLBACK
--            mà không để lại dữ liệu rác.
-- Database : onlinebookstore
-- Phiên bản giả định: MySQL 8.x (>= 8.0.16)
-- Cách chạy: mysql -u root -p onlinebookstore < setup/VerifyAiChatTables.sql
-- ============================================================

USE onlinebookstore;

-- 1. Kiểm tra sự tồn tại của 2 bảng mới
SHOW TABLES LIKE 'chat_conversations';
SHOW TABLES LIKE 'chat_messages';

-- 2. Kiểm tra cột, kiểu dữ liệu, mặc định và collation của 2 bảng (và đối chiếu với users.username)
SHOW FULL COLUMNS FROM users LIKE 'username';
SHOW FULL COLUMNS FROM chat_conversations;
SHOW FULL COLUMNS FROM chat_messages;

-- 3. Kiểm tra các INDEX (PRIMARY, idx_chatconv_user_updated, idx_chatmsg_conv_created)
SHOW INDEX FROM chat_conversations;
SHOW INDEX FROM chat_messages;

-- 4. Kiểm tra các ràng buộc khóa ngoại (fk_chatconv_user, fk_chatmsg_conv) và quy tắc ON DELETE CASCADE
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
  AND kcu.table_name IN ('chat_conversations', 'chat_messages')
  AND kcu.referenced_table_name IS NOT NULL
ORDER BY kcu.table_name, kcu.constraint_name;

-- 5. Kiểm tra CHECK constraint chk_chatmsg_role trên bảng chat_messages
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
  AND tc.table_name   = 'chat_messages'
  AND tc.constraint_name = 'chk_chatmsg_role';

-- 6. Kiểm tra định nghĩa DDL đầy đủ của 2 bảng
SHOW CREATE TABLE chat_conversations;
SHOW CREATE TABLE chat_messages;

-- 7. Bài test ON DELETE CASCADE trong START TRANSACTION ... ROLLBACK (không để lại dữ liệu)
--    - Lấy 1 username có sẵn trong bảng users.
--    - Nếu bảng users chưa có bản ghi nào -> ghi chú SKIPPED và bỏ qua bài test.
--    - Nếu có -> chèn 1 hội thoại + 1 tin nhắn, xóa hội thoại, kiểm tra tin nhắn bị xóa theo (CASCADE), rồi ROLLBACK.
DROP PROCEDURE IF EXISTS verify_ai_chat_cascade;
DELIMITER //

CREATE PROCEDURE verify_ai_chat_cascade()
BEGIN
    DECLARE v_username   VARCHAR(100) DEFAULT NULL;
    DECLARE v_conv_id    BIGINT DEFAULT NULL;
    DECLARE v_msg_id     BIGINT DEFAULT NULL;
    DECLARE v_msg_before INT DEFAULT 0;
    DECLARE v_msg_after  INT DEFAULT 0;

    DECLARE CONTINUE HANDLER FOR NOT FOUND
        SET v_username = NULL;

    DECLARE EXIT HANDLER FOR SQLEXCEPTION
    BEGIN
        ROLLBACK;
        RESIGNAL;
    END;

    SELECT username
      INTO v_username
    FROM users
    ORDER BY username ASC
    LIMIT 1;

    IF v_username IS NULL THEN
        SELECT
            'SKIPPED' AS cascade_test_status,
            'Bảng users chưa có user nào — bỏ qua bài test INSERT/DELETE CASCADE.' AS note;
    ELSE
        START TRANSACTION;

        INSERT INTO chat_conversations (username, title)
        VALUES (v_username, '[VERIFY] Kiểm tra ON DELETE CASCADE');
        SET v_conv_id = LAST_INSERT_ID();

        INSERT INTO chat_messages (conversation_id, role, content, recommended_barcodes)
        VALUES (v_conv_id, 'USER', '[VERIFY] Tin nhắn kiểm tra CASCADE', NULL);
        SET v_msg_id = LAST_INSERT_ID();

        SELECT COUNT(*)
          INTO v_msg_before
        FROM chat_messages
        WHERE id = v_msg_id
          AND conversation_id = v_conv_id;

        DELETE FROM chat_conversations
        WHERE id = v_conv_id;

        SELECT COUNT(*)
          INTO v_msg_after
        FROM chat_messages
        WHERE id = v_msg_id
           OR conversation_id = v_conv_id;

        ROLLBACK;

        SELECT
            CASE
                WHEN v_msg_before = 1 AND v_msg_after = 0 THEN 'PASS'
                ELSE 'FAIL'
            END AS cascade_test_status,
            v_username   AS tested_username,
            v_conv_id    AS tested_conversation_id,
            v_msg_id     AS tested_message_id,
            v_msg_before AS messages_before_delete,
            v_msg_after  AS messages_after_delete,
            'Đã ROLLBACK toàn bộ dữ liệu kiểm tra (không để lại dữ liệu rác).' AS note;
    END IF;
END //

DELIMITER ;
CALL verify_ai_chat_cascade();
DROP PROCEDURE IF EXISTS verify_ai_chat_cascade;
