CREATE TABLE app_users (
 id UUID PRIMARY KEY, email VARCHAR(254) NOT NULL UNIQUE,
 display_name VARCHAR(80) NOT NULL, password_hash VARCHAR(100) NOT NULL,
 role VARCHAR(10) NOT NULL DEFAULT 'TRADER' CHECK(role IN ('TRADER','ADMIN')),
 created_at TIMESTAMPTZ NOT NULL DEFAULT now()
);
ALTER TABLE accounts ADD COLUMN user_id UUID UNIQUE REFERENCES app_users(id);
ALTER TABLE orders DROP CONSTRAINT orders_status_check;
ALTER TABLE orders ADD CONSTRAINT orders_status_check CHECK(status IN ('SUBMITTED','VALIDATED','EXECUTED','SETTLED','REJECTED','FAILED','CANCELLED','COMPENSATED'));
ALTER TABLE orders ADD COLUMN recovery_status VARCHAR(16);
ALTER TABLE orders ADD COLUMN failure_reason VARCHAR(500);
ALTER TABLE orders ADD COLUMN failed_at TIMESTAMPTZ;
ALTER TABLE positions ADD COLUMN cost_basis NUMERIC(24,4) NOT NULL DEFAULT 0 CHECK(cost_basis>=0);
ALTER TABLE trades ADD COLUMN realized_pnl NUMERIC(24,4) NOT NULL DEFAULT 0;
CREATE TABLE cash_ledger (
 id BIGSERIAL PRIMARY KEY, account_id UUID NOT NULL REFERENCES accounts(id), order_id UUID REFERENCES orders(id),
 kind VARCHAR(20) NOT NULL, cash_delta NUMERIC(24,4) NOT NULL, balance_after NUMERIC(24,4) NOT NULL,
 symbol VARCHAR(12), quantity_delta BIGINT NOT NULL DEFAULT 0, realized_pnl NUMERIC(24,4) NOT NULL DEFAULT 0,
 created_at TIMESTAMPTZ NOT NULL DEFAULT now(), UNIQUE(order_id,kind)
);
CREATE INDEX ledger_account_id ON cash_ledger(account_id,id DESC);
INSERT INTO cash_ledger(account_id,kind,cash_delta,balance_after) SELECT id,'OPENING',cash,cash FROM accounts;
CREATE TABLE recovery_audit (
 id BIGSERIAL PRIMARY KEY, order_id UUID NOT NULL REFERENCES orders(id), actor_id UUID REFERENCES app_users(id),
 action VARCHAR(24) NOT NULL, reason VARCHAR(500) NOT NULL, from_status VARCHAR(16) NOT NULL, to_status VARCHAR(16) NOT NULL,
 created_at TIMESTAMPTZ NOT NULL DEFAULT now()
);
CREATE TABLE auth_throttle (
 identity_hash VARCHAR(64) PRIMARY KEY, failures INT NOT NULL DEFAULT 0, window_start TIMESTAMPTZ NOT NULL DEFAULT now()
);
CREATE INDEX orders_recovery ON orders(updated_at) WHERE status IN ('SUBMITTED','VALIDATED','EXECUTED');
