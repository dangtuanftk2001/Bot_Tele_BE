-- V18: Durable USDT Payment Inbox (Inbox-Before-Checkpoint), 18-decimal precision & Refresh Token Rotation sessions

CREATE TABLE IF NOT EXISTS usdt_incoming_tx_inbox (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    event_id VARCHAR(180) NOT NULL UNIQUE,
    raw_tx_hash VARCHAR(128) NOT NULL,
    network VARCHAR(20) NOT NULL,
    amount_usdt DECIMAL(36, 18) NOT NULL,
    tx_timestamp DATETIME NOT NULL,
    block_number BIGINT NULL,
    payer_note VARCHAR(255) NULL,
    status VARCHAR(32) NOT NULL DEFAULT 'NEW',
    matched_request_id BIGINT NULL,
    matched_order_code VARCHAR(64) NULL,
    retry_count INT NOT NULL DEFAULT 0,
    next_attempt_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
    locked_until DATETIME NULL,
    lock_token VARCHAR(100) NULL,
    last_error TEXT NULL,
    created_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    INDEX idx_usdt_inbox_claim (status, next_attempt_at, locked_until),
    INDEX idx_usdt_inbox_net_ts (network, tx_timestamp)
);

ALTER TABLE usdt_payment_request
    MODIFY COLUMN received_usdt_amount DECIMAL(36, 18) NULL;

ALTER TABLE usdt_payment_config
    MODIFY COLUMN bep20_rpc_url VARCHAR(500) DEFAULT 'https://bsc-rpc.publicnode.com';

UPDATE usdt_payment_config
SET bep20_rpc_url = 'https://bsc-rpc.publicnode.com'
WHERE bep20_rpc_url IS NULL OR bep20_rpc_url = 'https://bsc-dataseed.binance.org';

CREATE TABLE IF NOT EXISTS user_refresh_sessions (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    user_id BIGINT NOT NULL,
    family_id VARCHAR(64) NOT NULL,
    token_hash VARCHAR(128) NOT NULL UNIQUE,
    expires_at DATETIME NOT NULL,
    revoked_at DATETIME NULL,
    replaced_by_hash VARCHAR(128) NULL,
    created_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
    INDEX idx_refresh_user_id (user_id),
    INDEX idx_refresh_family_id (family_id),
    INDEX idx_refresh_expires (expires_at)
);

-- =====================================================================================
-- MANUAL ROLLBACK GUIDE:
-- DROP TABLE IF EXISTS user_refresh_sessions;
-- DROP TABLE IF EXISTS usdt_incoming_tx_inbox;
-- DELETE FROM flyway_schema_history WHERE version = '18';
-- =====================================================================================
