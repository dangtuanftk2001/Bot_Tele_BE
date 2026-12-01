-- V15: USDT payment support (BEP20, TRC20, Binance Pay) with unique decimal matching

CREATE TABLE IF NOT EXISTS usdt_payment_config (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    is_enabled BOOLEAN NOT NULL DEFAULT FALSE,
    exchange_rate_vnd DECIMAL(19, 2) NOT NULL DEFAULT 25500.00,
    payment_timeout_minutes INT NOT NULL DEFAULT 10,
    min_deposit_usdt DECIMAL(19, 4) NOT NULL DEFAULT 1.0000,

    bep20_enabled BOOLEAN NOT NULL DEFAULT FALSE,
    bep20_wallet_address VARCHAR(128),
    bep20_rpc_url VARCHAR(500) DEFAULT 'https://bsc-dataseed.binance.org',

    trc20_enabled BOOLEAN NOT NULL DEFAULT FALSE,
    trc20_wallet_address VARCHAR(128),
    trongrid_api_key VARCHAR(1100),

    binance_enabled BOOLEAN NOT NULL DEFAULT FALSE,
    binance_pay_id VARCHAR(128),
    binance_api_key VARCHAR(1100),
    binance_api_secret VARCHAR(1100),

    created_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP
);

CREATE TABLE IF NOT EXISTS usdt_payment_request (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    request_code VARCHAR(64) NOT NULL UNIQUE,
    purpose VARCHAR(20) NOT NULL,
    order_code VARCHAR(64),
    customer_telegram_id BIGINT NOT NULL,
    network VARCHAR(20) NOT NULL,
    wallet_address VARCHAR(128) NOT NULL,
    vnd_amount DECIMAL(19, 2) NOT NULL,
    exchange_rate_vnd DECIMAL(19, 2) NOT NULL,
    base_usdt_amount DECIMAL(19, 4) NOT NULL,
    expected_usdt_amount DECIMAL(19, 4) NOT NULL,
    received_usdt_amount DECIMAL(19, 6),
    status VARCHAR(20) NOT NULL DEFAULT 'PENDING',
    tx_hash VARCHAR(128) UNIQUE,
    telegram_message_id INT,
    expires_at DATETIME NOT NULL,
    paid_at DATETIME,
    created_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    INDEX idx_usdt_req_status_network (status, network),
    INDEX idx_usdt_req_order_code (order_code),
    INDEX idx_usdt_req_expires (status, expires_at),
    INDEX idx_usdt_req_customer (customer_telegram_id, status)
);
