-- =============================================================================
-- Migration: AddPayosAndGhnOrderColumns.sql
-- Mục đích : Tạo sẵn các cột PayOS (order_code) và GHN trên bảng orders cùng
--            bảng ghn_webhook_logs tương đương với hai hàm ensureOrderCodeColumn
--            và ensureGhnSchema trong OrderServiceImpl.java, giúp CSDL mới
--            không phải phụ thuộc vào lần chạy ứng dụng đầu tiên.
-- Database : onlinebookstore
-- =============================================================================

USE onlinebookstore;

DROP PROCEDURE IF EXISTS migrate_payos_and_ghn_order_columns;
DELIMITER //

CREATE PROCEDURE migrate_payos_and_ghn_order_columns()
BEGIN
    IF NOT EXISTS (
        SELECT 1 FROM information_schema.columns
        WHERE table_schema = DATABASE() AND table_name = 'orders' AND column_name = 'order_code'
    ) THEN
        ALTER TABLE orders ADD COLUMN order_code BIGINT UNIQUE NULL;
    END IF;

    IF NOT EXISTS (
        SELECT 1 FROM information_schema.columns
        WHERE table_schema = DATABASE() AND table_name = 'orders' AND column_name = 'receiver_name'
    ) THEN
        ALTER TABLE orders ADD COLUMN receiver_name VARCHAR(150) NULL;
    END IF;

    IF NOT EXISTS (
        SELECT 1 FROM information_schema.columns
        WHERE table_schema = DATABASE() AND table_name = 'orders' AND column_name = 'receiver_phone'
    ) THEN
        ALTER TABLE orders ADD COLUMN receiver_phone VARCHAR(20) NULL;
    END IF;

    IF NOT EXISTS (
        SELECT 1 FROM information_schema.columns
        WHERE table_schema = DATABASE() AND table_name = 'orders' AND column_name = 'to_province_id'
    ) THEN
        ALTER TABLE orders ADD COLUMN to_province_id INT NULL;
    END IF;

    IF NOT EXISTS (
        SELECT 1 FROM information_schema.columns
        WHERE table_schema = DATABASE() AND table_name = 'orders' AND column_name = 'to_district_id'
    ) THEN
        ALTER TABLE orders ADD COLUMN to_district_id INT NULL;
    END IF;

    IF NOT EXISTS (
        SELECT 1 FROM information_schema.columns
        WHERE table_schema = DATABASE() AND table_name = 'orders' AND column_name = 'to_ward_code'
    ) THEN
        ALTER TABLE orders ADD COLUMN to_ward_code VARCHAR(30) NULL;
    END IF;

    IF NOT EXISTS (
        SELECT 1 FROM information_schema.columns
        WHERE table_schema = DATABASE() AND table_name = 'orders' AND column_name = 'shipping_fee'
    ) THEN
        ALTER TABLE orders ADD COLUMN shipping_fee DECIMAL(12,2) DEFAULT 0;
    END IF;

    IF NOT EXISTS (
        SELECT 1 FROM information_schema.columns
        WHERE table_schema = DATABASE() AND table_name = 'orders' AND column_name = 'ghn_order_code'
    ) THEN
        ALTER TABLE orders ADD COLUMN ghn_order_code VARCHAR(50) UNIQUE NULL;
    END IF;

    IF NOT EXISTS (
        SELECT 1 FROM information_schema.columns
        WHERE table_schema = DATABASE() AND table_name = 'orders' AND column_name = 'ghn_status'
    ) THEN
        ALTER TABLE orders ADD COLUMN ghn_status VARCHAR(50) NULL;
    END IF;

    IF NOT EXISTS (
        SELECT 1 FROM information_schema.columns
        WHERE table_schema = DATABASE() AND table_name = 'orders' AND column_name = 'ghn_updated_at'
    ) THEN
        ALTER TABLE orders ADD COLUMN ghn_updated_at TIMESTAMP NULL;
    END IF;
END //

DELIMITER ;
CALL migrate_payos_and_ghn_order_columns();
DROP PROCEDURE IF EXISTS migrate_payos_and_ghn_order_columns;

CREATE TABLE IF NOT EXISTS ghn_webhook_logs (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    ghn_order_code VARCHAR(50) NOT NULL,
    ghn_status VARCHAR(50) NOT NULL,
    event_time VARCHAR(64) NULL,
    raw_payload TEXT NULL,
    created_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP
);
