-- =============================================================================
-- Kiểm tra cấu trúc CSDL cho tính năng Ký gửi sách cũ, Book Coins,
-- Trợ lý AI tư vấn sách và Kệ sách ảo & Thử thách đọc (UC10)
-- Chỉ sử dụng các câu lệnh SELECT / SHOW (KHÔNG dùng information_schema,
-- KHÔNG làm thay đổi dữ liệu).
-- Cách chạy: mysql -u root -p onlinebookstore < setup/VerifyAllSchema.sql
-- =============================================================================

-- 1. Kiểm tra sự tồn tại của các bảng mới (Ký gửi, Book Coins, Trợ lý AI, Kệ sách ảo)
SHOW TABLES LIKE 'used_books';
SHOW TABLES LIKE 'used_book_images';
SHOW TABLES LIKE 'coin_transactions';
SHOW TABLES LIKE 'admin_notifications';
SHOW TABLES LIKE 'chat_conversations';
SHOW TABLES LIKE 'chat_messages';
SHOW TABLES LIKE 'bookshelf_shelves';
SHOW TABLES LIKE 'bookshelf_items';
SHOW TABLES LIKE 'reading_goals';

-- 2. Kiểm tra cột và kiểu dữ liệu của các bảng mới
SHOW FULL COLUMNS FROM used_books;
SHOW FULL COLUMNS FROM used_book_images;
SHOW FULL COLUMNS FROM coin_transactions;
SHOW FULL COLUMNS FROM admin_notifications;
SHOW FULL COLUMNS FROM chat_conversations;
SHOW FULL COLUMNS FROM chat_messages;
SHOW FULL COLUMNS FROM bookshelf_shelves;
SHOW FULL COLUMNS FROM bookshelf_items;
SHOW FULL COLUMNS FROM reading_goals;

-- 3. Kiểm tra các cột được thêm vào bảng có sẵn (users, orders)
SHOW FULL COLUMNS FROM users LIKE 'book_coins';
SHOW FULL COLUMNS FROM orders LIKE 'coins_used';
SHOW FULL COLUMNS FROM orders LIKE 'stock_deducted';

-- 4. Kiểm tra các ràng buộc UNIQUE và INDEX quan trọng
--    - used_books: PRIMARY(id), UNIQUE(book_barcode)
--    - coin_transactions: PRIMARY(id), UNIQUE KEY uq_coin_type_ref(type, ref_id)
--    - chat_conversations: PRIMARY(id), INDEX idx_chatconv_user_updated(username, updated_at)
--    - chat_messages: PRIMARY(id), INDEX idx_chatmsg_conv_created(conversation_id, created_at)
--    - bookshelf_shelves: PRIMARY(id), UNIQUE uq_bsshelf_user_name(username, name), INDEX idx_bsshelf_user_sort(username, sort_order, id)
--    - bookshelf_items: PRIMARY(id), UNIQUE uq_bsitem_user_book(username, book_barcode), INDEX idx_bsitem_user_shelf_pos, idx_bsitem_user_finished
--    - reading_goals: PRIMARY(id), UNIQUE uq_rgoal_user_year(username, goal_year)
SHOW INDEX FROM used_books WHERE Non_unique = 0;
SHOW INDEX FROM coin_transactions WHERE Non_unique = 0;
SHOW INDEX FROM chat_conversations;
SHOW INDEX FROM chat_messages;
SHOW INDEX FROM bookshelf_shelves;
SHOW INDEX FROM bookshelf_items;
SHOW INDEX FROM reading_goals;

-- 5. Kiểm tra định nghĩa DDL đầy đủ (gồm FK, CHECK, UNIQUE, INDEX)
SHOW CREATE TABLE used_books;
SHOW CREATE TABLE used_book_images;
SHOW CREATE TABLE coin_transactions;
SHOW CREATE TABLE admin_notifications;
SHOW CREATE TABLE chat_conversations;
SHOW CREATE TABLE chat_messages;
SHOW CREATE TABLE bookshelf_shelves;
SHOW CREATE TABLE bookshelf_items;
SHOW CREATE TABLE reading_goals;
SHOW CREATE TABLE users;
SHOW CREATE TABLE orders;

-- 6. Kiểm tra truy vấn đọc trực tiếp các bảng và cột mới (không ghi dữ liệu)
SELECT COUNT(*) AS used_books_rows FROM used_books;
SELECT COUNT(*) AS used_book_images_rows FROM used_book_images;
SELECT COUNT(*) AS coin_transactions_rows FROM coin_transactions;
SELECT COUNT(*) AS admin_notifications_rows FROM admin_notifications;
SELECT COUNT(*) AS chat_conversations_rows FROM chat_conversations;
SELECT COUNT(*) AS chat_messages_rows FROM chat_messages;
SELECT COUNT(*) AS bookshelf_shelves_rows FROM bookshelf_shelves;
SELECT COUNT(*) AS bookshelf_items_rows FROM bookshelf_items;
SELECT COUNT(*) AS reading_goals_rows FROM reading_goals;
SELECT COUNT(book_coins) AS users_book_coins_checked FROM users;
SELECT COUNT(coins_used) AS orders_coins_used_checked,
       COUNT(stock_deducted) AS orders_stock_deducted_checked
FROM orders;
