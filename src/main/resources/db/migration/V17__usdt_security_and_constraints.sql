-- V17: USDT security hardening, durable scan checkpoints, multi-event tx IDs & DB-level uniqueness
-- Safe on existing databases: deduplicates any legacy colliding PENDING rows before adding UNIQUE constraint.

ALTER TABLE usdt_payment_config
    MODIFY COLUMN bep20_rpc_url VARCHAR(500) DEFAULT 'https://1rpc.io/bnb',
    ADD COLUMN bep20_last_scanned_block BIGINT NULL,
    ADD COLUMN trc20_last_scanned_ts BIGINT NULL,
    ADD COLUMN binance_last_scanned_ts BIGINT NULL;

-- Tự động nâng cấp RPC mặc định cũ (bsc-dataseed.binance.org đã chặn eth_getLogs -32005) sang 1rpc.io/bnb
UPDATE usdt_payment_config
SET bep20_rpc_url = 'https://1rpc.io/bnb'
WHERE bep20_rpc_url IS NULL OR bep20_rpc_url = 'https://bsc-dataseed.binance.org';

ALTER TABLE usdt_payment_request
    MODIFY COLUMN tx_hash VARCHAR(180) NULL,
    ADD COLUMN pending_unique_key VARCHAR(100) NULL,
    ADD COLUMN admin_note TEXT NULL;

-- Safe migration for existing data: if two legacy PENDING rows ever shared (network, expected_usdt_amount),
-- expire the older one(s) and keep only the newest row before enforcing the UNIQUE constraint.
UPDATE usdt_payment_request r
JOIN (
    SELECT network, expected_usdt_amount, MAX(id) AS keep_id
    FROM usdt_payment_request
    WHERE status = 'PENDING'
    GROUP BY network, expected_usdt_amount
    HAVING COUNT(*) > 1
) dup ON r.network = dup.network
     AND r.expected_usdt_amount = dup.expected_usdt_amount
     AND r.id < dup.keep_id
SET r.status = 'EXPIRED',
    r.admin_note = 'Auto-expired during V17 migration due to duplicate legacy pending amount'
WHERE r.status = 'PENDING';

UPDATE usdt_payment_request
SET pending_unique_key = CONCAT(UPPER(TRIM(network)), ':', CAST(expected_usdt_amount AS CHAR))
WHERE status = 'PENDING';

ALTER TABLE usdt_payment_request
    ADD CONSTRAINT uk_usdt_pending_network_amount UNIQUE (pending_unique_key);

-- =====================================================================================
-- MANUAL ROLLBACK GUIDE (run only if rolling back V17 after taking a DB backup):
-- ALTER TABLE usdt_payment_request DROP INDEX uk_usdt_pending_network_amount;
-- ALTER TABLE usdt_payment_request DROP COLUMN pending_unique_key, DROP COLUMN admin_note;
-- ALTER TABLE usdt_payment_config DROP COLUMN bep20_last_scanned_block,
--     DROP COLUMN trc20_last_scanned_ts, DROP COLUMN binance_last_scanned_ts;
-- DELETE FROM flyway_schema_history WHERE version = '17';
-- =====================================================================================
