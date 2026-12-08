-- ============================================================
-- Rollback: RollbackOrderStockDeductedFlag.sql
-- Mục đích: Hoàn tác cột orders.stock_deducted đã thêm ở AddOrderStockDeductedFlag.sql
-- Database: onlinebookstore
-- Phiên bản giả định: MySQL 8.x
-- ============================================================

USE onlinebookstore;

DROP PROCEDURE IF EXISTS rollback_order_stock_deducted;
DELIMITER //

CREATE PROCEDURE rollback_order_stock_deducted()
BEGIN
    IF EXISTS (
        SELECT 1
        FROM information_schema.columns
        WHERE table_schema = DATABASE()
          AND table_name = 'orders'
          AND column_name = 'stock_deducted'
    ) THEN
        ALTER TABLE orders
            DROP COLUMN stock_deducted;
    END IF;
END //

DELIMITER ;
CALL rollback_order_stock_deducted();
DROP PROCEDURE IF EXISTS rollback_order_stock_deducted;
