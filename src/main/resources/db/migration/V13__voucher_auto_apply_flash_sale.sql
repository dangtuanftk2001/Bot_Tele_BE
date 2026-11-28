-- TiDB Serverless safe single-DDL migration: add Flash Sale auto_apply flag on voucher
ALTER TABLE voucher ADD COLUMN auto_apply BOOLEAN NOT NULL DEFAULT FALSE;
