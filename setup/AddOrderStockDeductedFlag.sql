-- ============================================================
-- Migration: AddOrderStockDeductedFlag.sql
-- Mục đích : Giai đoạn 1B - Thêm cờ orders.stock_deducted và backfill dữ liệu cũ
-- Database : onlinebookstore
-- Phiên bản giả định: MySQL 8.x
-- Lưu ý phân biệt đơn PayOS vs COD/Thẻ từ mã nguồn:
--   - Luồng PayOS (CreateQRPaymentServlet -> createOrderWithCode):
--     luôn gán order_code IS NOT NULL và payment_method = 'Mã VietQR (PayOS)'.
--   - Luồng COD/Thẻ (ProcessPaymentServlet -> createOrder):
--     để order_code IS NULL và payment_method = 'COD (Thanh toán khi nhận hàng)'
--     hoặc 'Thẻ tín dụng/ghi nợ' (hoặc NULL nếu tạo qua overload 3 tham số).
-- ============================================================

USE onlinebookstore;

DROP PROCEDURE IF EXISTS migrate_order_stock_deducted;
DELIMITER //

CREATE PROCEDURE migrate_order_stock_deducted()
BEGIN
    DECLARE v_has_stock_deducted INT DEFAULT 0;
    DECLARE v_has_order_code INT DEFAULT 0;

    SELECT COUNT(*) INTO v_has_stock_deducted
    FROM information_schema.columns
    WHERE table_schema = DATABASE()
      AND table_name = 'orders'
      AND column_name = 'stock_deducted';

    IF v_has_stock_deducted = 0 THEN
        ALTER TABLE orders
            ADD COLUMN stock_deducted TINYINT(1) NOT NULL DEFAULT 0;

        SELECT COUNT(*) INTO v_has_order_code
        FROM information_schema.columns
        WHERE table_schema = DATABASE()
          AND table_name = 'orders'
          AND column_name = 'order_code';

        IF v_has_order_code > 0 THEN
            SET @backfill_sql = CONCAT(
                'UPDATE orders SET stock_deducted = CASE ',
                'WHEN (order_code IS NOT NULL ',
                '      OR UPPER(COALESCE(payment_method, '''')) LIKE ''%PAYOS%'' ',
                '      OR UPPER(COALESCE(payment_method, '''')) LIKE ''%VIETQR%'') ',
                'THEN CASE WHEN UPPER(COALESCE(status, '''')) IN (''CONFIRMED'', ''SHIPPING'', ''COMPLETED'') THEN 1 ELSE 0 END ',
                'ELSE CASE WHEN UPPER(COALESCE(status, '''')) <> ''CANCELLED'' THEN 1 ELSE 0 END ',
                'END'
            );
        ELSE
            SET @backfill_sql = CONCAT(
                'UPDATE orders SET stock_deducted = CASE ',
                'WHEN (UPPER(COALESCE(payment_method, '''')) LIKE ''%PAYOS%'' ',
                '      OR UPPER(COALESCE(payment_method, '''')) LIKE ''%VIETQR%'') ',
                'THEN CASE WHEN UPPER(COALESCE(status, '''')) IN (''CONFIRMED'', ''SHIPPING'', ''COMPLETED'') THEN 1 ELSE 0 END ',
                'ELSE CASE WHEN UPPER(COALESCE(status, '''')) <> ''CANCELLED'' THEN 1 ELSE 0 END ',
                'END'
            );
        END IF;

        PREPARE stmt_backfill FROM @backfill_sql;
        EXECUTE stmt_backfill;
        DEALLOCATE PREPARE stmt_backfill;
    END IF;
END //

DELIMITER ;
CALL migrate_order_stock_deducted();
DROP PROCEDURE IF EXISTS migrate_order_stock_deducted;

-- Kiểm tra kết quả backfill theo nhóm phương thức thanh toán, trạng thái và stock_deducted
SELECT
    CASE
        WHEN UPPER(COALESCE(payment_method, '')) LIKE '%PAYOS%'
          OR UPPER(COALESCE(payment_method, '')) LIKE '%VIETQR%'
        THEN 'PAYOS'
        ELSE 'COD_OR_CARD'
    END AS order_channel,
    status,
    stock_deducted,
    COUNT(*) AS total_orders
FROM orders
GROUP BY order_channel, status, stock_deducted
ORDER BY order_channel, status, stock_deducted;
