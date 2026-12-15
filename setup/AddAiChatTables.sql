-- ============================================================
-- Migration: AddAiChatTables.sql
-- Mục đích : Giai đoạn 1 - Tạo schema cho tính năng
--            "Trợ lý AI tư vấn sách" (hội thoại & tin nhắn)
-- Database : onlinebookstore
-- Phiên bản giả định: MySQL 8.x (>= 8.0.16, tương thích driver mysql-connector-java 8.0.28)
-- Lưu ý    :
--   - MySQL 8.0.16+ hỗ trợ và thực thi đầy đủ CHECK constraint.
--   - Bảng users (trong CreateDatastore.sql) và book_reviews (fk_review_user trong
--     AddBookDetailsAndReviews.sql) không khai báo tường minh CHARSET/COLLATE nên
--     kế thừa collation mặc định của CSDL tại thời điểm khởi tạo (có thể là
--     utf8mb4_0900_ai_ci, utf8mb4_general_ci, utf8mb4_unicode_ci hoặc charset cũ hơn).
--   - Để tránh lỗi lệch collation (ERROR 3780) khi tạo FK fk_chatconv_user tham chiếu
--     users(username) mà vẫn đảm bảo ENGINE=InnoDB và DEFAULT CHARSET=utf8mb4 cho
--     tiếng Việt, Stored Procedure tạm bên dưới đọc CHARACTER_SET_NAME & COLLATION_NAME
--     thực tế của cột users.username từ information_schema.columns rồi tạo 2 bảng
--     một cách idempotent (CREATE TABLE IF NOT EXISTS).
-- ============================================================

USE onlinebookstore;

DROP PROCEDURE IF EXISTS create_ai_chat_tables;
DELIMITER //

CREATE PROCEDURE create_ai_chat_tables()
BEGIN
    DECLARE v_user_charset   VARCHAR(64) DEFAULT NULL;
    DECLARE v_user_collation VARCHAR(64) DEFAULT NULL;
    DECLARE v_username_col   VARCHAR(255);
    DECLARE v_table_options  VARCHAR(255);

    DECLARE CONTINUE HANDLER FOR NOT FOUND
        SET v_user_charset = NULL, v_user_collation = NULL;

    -- Đọc charset/collation thực tế của cột users.username để khớp tuyệt đối cho FK
    SELECT CHARACTER_SET_NAME, COLLATION_NAME
      INTO v_user_charset, v_user_collation
    FROM information_schema.columns
    WHERE table_schema = DATABASE()
      AND table_name   = 'users'
      AND column_name  = 'username'
    LIMIT 1;

    IF v_user_charset = 'utf8mb4' AND v_user_collation IS NOT NULL THEN
        -- Trường hợp chuẩn: users.username đã là utf8mb4 -> dùng cùng collation cho cả 2 bảng
        SET v_username_col  = 'username   VARCHAR(100) NOT NULL,';
        SET v_table_options = CONCAT('ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=', v_user_collation);
    ELSEIF v_user_charset IS NOT NULL AND v_user_collation IS NOT NULL THEN
        -- Trường hợp users.username dùng charset khác utf8mb4 (vd: utf8mb3/latin1):
        -- khớp charset/collation riêng ở cột username cho FK, còn bảng vẫn là utf8mb4 cho tiếng Việt
        SET v_username_col  = CONCAT('username   VARCHAR(100) CHARACTER SET ', v_user_charset, ' COLLATE ', v_user_collation, ' NOT NULL,');
        SET v_table_options = 'ENGINE=InnoDB DEFAULT CHARSET=utf8mb4';
    ELSE
        -- Fallback an toàn nếu không đọc được metadata
        SET v_username_col  = 'username   VARCHAR(100) NOT NULL,';
        SET v_table_options = 'ENGINE=InnoDB DEFAULT CHARSET=utf8mb4';
    END IF;

    -- 1. Bảng chat_conversations (phiên hội thoại tư vấn sách của khách hàng)
    SET @sql_chat_conversations = CONCAT(
        'CREATE TABLE IF NOT EXISTS chat_conversations (',
        '    id         BIGINT AUTO_INCREMENT PRIMARY KEY,',
        '    ', v_username_col,
        '    title      VARCHAR(200) NOT NULL DEFAULT ''Cuộc trò chuyện mới'',',
        '    created_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,',
        '    updated_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,',
        '    CONSTRAINT fk_chatconv_user FOREIGN KEY (username) REFERENCES users(username) ON DELETE CASCADE,',
        '    INDEX idx_chatconv_user_updated (username, updated_at)',
        ') ', v_table_options
    );

    PREPARE stmt_conv FROM @sql_chat_conversations;
    EXECUTE stmt_conv;
    DEALLOCATE PREPARE stmt_conv;

    -- 2. Bảng chat_messages (từng tin nhắn USER / ASSISTANT trong hội thoại)
    --    recommended_barcodes: danh sách barcode sách AI gợi ý, ngăn cách bằng dấu phẩy
    SET @sql_chat_messages = CONCAT(
        'CREATE TABLE IF NOT EXISTS chat_messages (',
        '    id                   BIGINT AUTO_INCREMENT PRIMARY KEY,',
        '    conversation_id      BIGINT NOT NULL,',
        '    role                 VARCHAR(20) NOT NULL,',
        '    content              TEXT NOT NULL,',
        '    recommended_barcodes VARCHAR(1000) DEFAULT NULL,',
        '    created_at           DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,',
        '    CONSTRAINT chk_chatmsg_role CHECK (role IN (''USER'', ''ASSISTANT'')),',
        '    CONSTRAINT fk_chatmsg_conv  FOREIGN KEY (conversation_id) REFERENCES chat_conversations(id) ON DELETE CASCADE,',
        '    INDEX idx_chatmsg_conv_created (conversation_id, created_at)',
        ') ', v_table_options
    );

    PREPARE stmt_msg FROM @sql_chat_messages;
    EXECUTE stmt_msg;
    DEALLOCATE PREPARE stmt_msg;
END //

DELIMITER ;
CALL create_ai_chat_tables();
DROP PROCEDURE IF EXISTS create_ai_chat_tables;
