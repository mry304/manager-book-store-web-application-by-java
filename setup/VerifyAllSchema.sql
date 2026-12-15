-- =============================================================================
-- Kiểm tra cấu trúc CSDL cho tính năng Ký gửi sách cũ, Book Coins
-- và Trợ lý AI tư vấn sách
-- Chỉ sử dụng các câu lệnh SELECT / SHOW (KHÔNG dùng information_schema,
-- KHÔNG làm thay đổi dữ liệu).
-- Cách chạy: mysql -u root -p onlinebookstore < setup/VerifyAllSchema.sql
-- =============================================================================

-- 1. Kiểm tra sự tồn tại của các bảng mới (Ký gửi, Book Coins, Trợ lý AI)
SHOW TABLES LIKE 'used_books';
SHOW TABLES LIKE 'used_book_images';
SHOW TABLES LIKE 'coin_transactions';
SHOW TABLES LIKE 'admin_notifications';
SHOW TABLES LIKE 'chat_conversations';
SHOW TABLES LIKE 'chat_messages';

-- 2. Kiểm tra cột và kiểu dữ liệu của các bảng mới
SHOW FULL COLUMNS FROM used_books;
SHOW FULL COLUMNS FROM used_book_images;
SHOW FULL COLUMNS FROM coin_transactions;
SHOW FULL COLUMNS FROM admin_notifications;
SHOW FULL COLUMNS FROM chat_conversations;
SHOW FULL COLUMNS FROM chat_messages;

-- 3. Kiểm tra các cột được thêm vào bảng có sẵn (users, orders)
SHOW FULL COLUMNS FROM users LIKE 'book_coins';
SHOW FULL COLUMNS FROM orders LIKE 'coins_used';
SHOW FULL COLUMNS FROM orders LIKE 'stock_deducted';

-- 4. Kiểm tra các ràng buộc UNIQUE và INDEX quan trọng
--    - used_books: PRIMARY(id), UNIQUE(book_barcode)
--    - coin_transactions: PRIMARY(id), UNIQUE KEY uq_coin_type_ref(type, ref_id)
--    - chat_conversations: PRIMARY(id), INDEX idx_chatconv_user_updated(username, updated_at)
--    - chat_messages: PRIMARY(id), INDEX idx_chatmsg_conv_created(conversation_id, created_at)
SHOW INDEX FROM used_books WHERE Non_unique = 0;
SHOW INDEX FROM coin_transactions WHERE Non_unique = 0;
SHOW INDEX FROM chat_conversations;
SHOW INDEX FROM chat_messages;

-- 5. Kiểm tra định nghĩa DDL đầy đủ (gồm FK, CHECK chk_users_book_coins, CHECK chk_chatmsg_role, UNIQUE, INDEX)
SHOW CREATE TABLE used_books;
SHOW CREATE TABLE used_book_images;
SHOW CREATE TABLE coin_transactions;
SHOW CREATE TABLE admin_notifications;
SHOW CREATE TABLE chat_conversations;
SHOW CREATE TABLE chat_messages;
SHOW CREATE TABLE users;
SHOW CREATE TABLE orders;

-- 6. Kiểm tra truy vấn đọc trực tiếp các bảng và cột mới (không ghi dữ liệu)
SELECT COUNT(*) AS used_books_rows FROM used_books;
SELECT COUNT(*) AS used_book_images_rows FROM used_book_images;
SELECT COUNT(*) AS coin_transactions_rows FROM coin_transactions;
SELECT COUNT(*) AS admin_notifications_rows FROM admin_notifications;
SELECT COUNT(*) AS chat_conversations_rows FROM chat_conversations;
SELECT COUNT(*) AS chat_messages_rows FROM chat_messages;
SELECT COUNT(book_coins) AS users_book_coins_checked FROM users;
SELECT COUNT(coins_used) AS orders_coins_used_checked,
       COUNT(stock_deducted) AS orders_stock_deducted_checked
FROM orders;
