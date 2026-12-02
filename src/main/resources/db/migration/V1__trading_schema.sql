CREATE TABLE accounts (
 id UUID PRIMARY KEY, name VARCHAR(100) NOT NULL,
 cash NUMERIC(24,4) NOT NULL CHECK (cash >= 0),
 reserved_cash NUMERIC(24,4) NOT NULL DEFAULT 0 CHECK (reserved_cash >= 0 AND reserved_cash <= cash)
);
CREATE TABLE quotes (symbol VARCHAR(12) PRIMARY KEY, price NUMERIC(16,4) NOT NULL CHECK(price > 0));
CREATE TABLE positions (
 account_id UUID REFERENCES accounts(id), symbol VARCHAR(12) REFERENCES quotes(symbol),
 quantity BIGINT NOT NULL DEFAULT 0 CHECK(quantity >= 0),
 reserved_quantity BIGINT NOT NULL DEFAULT 0 CHECK(reserved_quantity >= 0 AND reserved_quantity <= quantity),
 PRIMARY KEY(account_id,symbol)
);
CREATE TABLE orders (
 id UUID PRIMARY KEY, account_id UUID NOT NULL REFERENCES accounts(id),
 idempotency_key VARCHAR(100) NOT NULL, symbol VARCHAR(12) NOT NULL,
 side VARCHAR(4) NOT NULL CHECK(side IN ('BUY','SELL')),
 quantity BIGINT NOT NULL CHECK(quantity BETWEEN 1 AND 1000000),
 status VARCHAR(16) NOT NULL CHECK(status IN ('SUBMITTED','VALIDATED','EXECUTED','SETTLED','REJECTED')),
 execution_price NUMERIC(16,4), rejection_reason VARCHAR(200),
 created_at TIMESTAMPTZ NOT NULL DEFAULT now(), updated_at TIMESTAMPTZ NOT NULL DEFAULT now(),
 UNIQUE(account_id,idempotency_key)
);
CREATE INDEX orders_account_created ON orders(account_id,created_at DESC);
CREATE TABLE trades (
 id UUID PRIMARY KEY, order_id UUID NOT NULL UNIQUE REFERENCES orders(id),
 price NUMERIC(16,4) NOT NULL, quantity BIGINT NOT NULL, created_at TIMESTAMPTZ NOT NULL DEFAULT now()
);
CREATE TABLE outbox (
 sequence BIGSERIAL PRIMARY KEY, event_id UUID NOT NULL UNIQUE, account_id UUID NOT NULL,
 topic VARCHAR(100) NOT NULL, payload TEXT NOT NULL,
 created_at TIMESTAMPTZ NOT NULL DEFAULT now(), published_at TIMESTAMPTZ
);
CREATE INDEX outbox_pending ON outbox(sequence) WHERE published_at IS NULL;
CREATE TABLE inbox (
 consumer_name VARCHAR(50) NOT NULL, event_id UUID NOT NULL, processed_at TIMESTAMPTZ NOT NULL DEFAULT now(),
 PRIMARY KEY(consumer_name,event_id)
);
CREATE TABLE dead_letters (
 id BIGSERIAL PRIMARY KEY, topic VARCHAR(120) NOT NULL, partition_id INT NOT NULL, offset_id BIGINT NOT NULL,
 message_key TEXT, payload TEXT NOT NULL, received_at TIMESTAMPTZ NOT NULL DEFAULT now(),
 UNIQUE(topic,partition_id,offset_id)
);
