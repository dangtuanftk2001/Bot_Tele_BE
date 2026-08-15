-- V9 is intentionally fail-closed. Before deployment, this query MUST return no rows:
-- SELECT checkout_request_id, COUNT(*)
-- FROM order_table
-- WHERE checkout_request_id IS NOT NULL
-- GROUP BY checkout_request_id
-- HAVING COUNT(*) > 1;
--
-- Do not automatically null or delete duplicate financial orders. They must be reconciled
-- against wallet transactions, reserved/sold accounts and delivery state first.

ALTER TABLE `order_table`
    ADD CONSTRAINT `uk_order_checkout_request` UNIQUE (`checkout_request_id`);

-- Fingerprints protect newly imported credentials immediately. Existing NULL fingerprints
-- are backfilled once by AccountFingerprintBackfillService after Flyway completes.
ALTER TABLE `account`
    ADD COLUMN IF NOT EXISTS `credential_fingerprint` VARCHAR(64) NULL;

ALTER TABLE `account`
    ADD CONSTRAINT `uk_account_product_fingerprint`
    UNIQUE (`product_id`, `credential_fingerprint`);

-- Idempotency for admin wallet adjustments. A dedicated nullable column avoids changing the
-- semantics of legacy reference_code values used by deposits and orders.
ALTER TABLE `wallet_transaction`
    ADD COLUMN IF NOT EXISTS `idempotency_key` VARCHAR(100) NULL;

ALTER TABLE `wallet_transaction`
    ADD CONSTRAINT `uk_wallet_transaction_idempotency`
    UNIQUE (`idempotency_key`);

-- Coordinates the one-time account fingerprint backfill across multiple application instances.
CREATE TABLE IF NOT EXISTS `maintenance_job` (
    `job_name` VARCHAR(100) PRIMARY KEY,
    `completed` BOOLEAN NOT NULL DEFAULT FALSE,
    `completed_at` DATETIME NULL,
    `last_error` TEXT NULL,
    `updated_at` DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

INSERT IGNORE INTO `maintenance_job` (`job_name`, `completed`)
VALUES ('ACCOUNT_FINGERPRINT_BACKFILL_V2', FALSE);

-- Disable only untouched V1 demo products. The example.com condition prevents deactivating a
-- product that an admin has already repurposed with real metadata.
UPDATE `product`
SET `is_active` = 0
WHERE `slug` IN (
    'netflix-premium-1-thang',
    'netflix-gia-dinh-1-thang',
    'spotify-premium-1-thang',
    'key-office-365',
    'black-myth-wukong'
)
AND `image_url` LIKE 'https://example.com/images/%';

-- Quarantine only the exact credentials seeded by V1. Real credentials subsequently imported
-- into the same product are left untouched.
UPDATE `account` a
JOIN `product` p ON p.`id` = a.`product_id`
SET a.`status` = 'QUARANTINED'
WHERE a.`status` = 'AVAILABLE'
  AND (
      (p.`slug` = 'netflix-premium-1-thang'
       AND JSON_UNQUOTE(JSON_EXTRACT(a.`account_data`, '$[0]')) IN (
           'netflix_user1@gmail.com', 'netflix_user2@gmail.com', 'netflix_user3@gmail.com'
       )
       AND JSON_UNQUOTE(JSON_EXTRACT(a.`account_data`, '$[1]')) = 'pass1234')
      OR
      (p.`slug` = 'key-office-365'
       AND JSON_UNQUOTE(JSON_EXTRACT(a.`account_data`, '$[0]')) IN (
           'OFFICE-365-KEY-ABC123XYZ', 'OFFICE-365-KEY-DEF456UVW'
       ))
      OR
      (p.`slug` = 'black-myth-wukong'
       AND JSON_UNQUOTE(JSON_EXTRACT(a.`account_data`, '$[0]')) = 'STEAM-KEY-WUKONG-111222')
  );
