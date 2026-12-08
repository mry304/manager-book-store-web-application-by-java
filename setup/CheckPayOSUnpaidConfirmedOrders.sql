-- ============================================================
-- Check: CheckPayOSUnpaidConfirmedOrders.sql
-- Mục đích : Chỉ đọc (READ-ONLY) - Phát hiện các đơn PayOS
--            (order_code IS NOT NULL) đã bị chuyển sang
--            CONFIRMED / SHIPPING / COMPLETED nhưng stock_deducted = 0
--            (tức chưa từng đi qua webhook thanh toán confirmPaymentAndDeductStock).
-- Ghi chú  : KHÔNG có câu UPDATE/DELETE; chỉ dùng để xem và đối chiếu.
--            Giai đoạn 1B đã backfill stock_deducted = 1 cho các đơn PayOS cũ
--            từ CONFIRMED trở đi, nên kết quả chủ yếu phản ánh đơn sai phát sinh
--            trong khoảng giữa 1B và 6B-2 (hoặc dữ liệu thử chưa dọn).
-- Database : onlinebookstore (MySQL 8.x)
-- ============================================================

USE onlinebookstore;

-- 1. Thống kê tổng hợp theo trạng thái và phân loại dữ liệu thử (tiền tố T_)
SELECT
    status,
    CASE
        WHEN username LIKE 'T!_%' ESCAPE '!'
          OR COALESCE(shipping_address, '') LIKE 'T!_%' ESCAPE '!'
        THEN 'TEST_DATA (T_)'
        ELSE 'PRODUCTION_OR_OTHER'
    END AS data_scope,
    COUNT(*) AS total_orders
FROM orders
WHERE order_code IS NOT NULL
  AND UPPER(COALESCE(status, '')) IN ('CONFIRMED', 'SHIPPING', 'COMPLETED')
  AND stock_deducted = 0
GROUP BY status, data_scope
ORDER BY status, data_scope;

-- 2. Danh sách chi tiết các đơn PayOS có stock_deducted = 0 nhưng đã qua CONFIRMED
SELECT
    order_id,
    order_code,
    username,
    status,
    stock_deducted,
    total_amount,
    payment_method,
    ghn_order_code,
    order_date,
    shipping_address
FROM orders
WHERE order_code IS NOT NULL
  AND UPPER(COALESCE(status, '')) IN ('CONFIRMED', 'SHIPPING', 'COMPLETED')
  AND stock_deducted = 0
ORDER BY order_date DESC, order_id DESC;
