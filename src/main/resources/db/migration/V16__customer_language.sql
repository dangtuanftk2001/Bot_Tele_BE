-- V16: Customer language preference (vi | en) for bilingual Telegram Bot

ALTER TABLE telegram_customer
    ADD COLUMN language VARCHAR(10) NOT NULL DEFAULT 'vi';
