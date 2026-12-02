PRAGMA foreign_keys = ON;

CREATE TABLE IF NOT EXISTS merchants (
  id TEXT PRIMARY KEY,
  legal_name TEXT NOT NULL,
  display_name TEXT NOT NULL,
  status TEXT NOT NULL DEFAULT 'PENDING'
    CHECK (status IN ('PENDING', 'ACTIVE', 'SUSPENDED', 'CLOSED')),
  created_at TEXT NOT NULL,
  updated_at TEXT NOT NULL
);

CREATE TABLE IF NOT EXISTS merchant_terminals (
  id TEXT PRIMARY KEY,
  merchant_id TEXT NOT NULL REFERENCES merchants(id),
  bri_merchant_id TEXT NOT NULL,
  bri_terminal_id TEXT NOT NULL,
  status TEXT NOT NULL DEFAULT 'PENDING'
    CHECK (status IN ('PENDING', 'ACTIVE', 'SUSPENDED', 'CLOSED')),
  created_at TEXT NOT NULL,
  updated_at TEXT NOT NULL,
  UNIQUE (bri_merchant_id, bri_terminal_id)
);

CREATE TABLE IF NOT EXISTS pos_api_credentials (
  id TEXT PRIMARY KEY,
  terminal_record_id TEXT NOT NULL REFERENCES merchant_terminals(id),
  token_hash TEXT NOT NULL UNIQUE,
  status TEXT NOT NULL DEFAULT 'ACTIVE'
    CHECK (status IN ('ACTIVE', 'REVOKED')),
  created_at TEXT NOT NULL,
  revoked_at TEXT
);

CREATE TABLE IF NOT EXISTS qris_payments (
  id TEXT PRIMARY KEY,
  merchant_id TEXT NOT NULL REFERENCES merchants(id),
  terminal_record_id TEXT NOT NULL REFERENCES merchant_terminals(id),
  bri_merchant_id TEXT NOT NULL,
  bri_terminal_id TEXT NOT NULL,
  pos_transaction_ref TEXT NOT NULL,
  idempotency_key TEXT NOT NULL,
  partner_reference_no TEXT NOT NULL UNIQUE,
  bri_reference_no TEXT,
  external_id TEXT NOT NULL UNIQUE,
  amount_idr INTEGER NOT NULL CHECK (amount_idr > 0),
  currency TEXT NOT NULL CHECK (currency = 'IDR'),
  status TEXT NOT NULL
    CHECK (status IN ('CREATED', 'PENDING', 'PAID', 'REFUNDED', 'CANCELLED', 'FAILED')),
  qr_content TEXT,
  last_inquiry_at TEXT,
  last_bri_status_code TEXT,
  last_bri_status_desc TEXT,
  created_at TEXT NOT NULL,
  updated_at TEXT NOT NULL,
  paid_at TEXT,
  UNIQUE (terminal_record_id, idempotency_key)
);

CREATE INDEX IF NOT EXISTS idx_qris_payments_terminal_created
  ON qris_payments (terminal_record_id, created_at DESC);
CREATE INDEX IF NOT EXISTS idx_qris_payments_bri_reference
  ON qris_payments (bri_reference_no);

CREATE TABLE IF NOT EXISTS qris_payment_events (
  id TEXT PRIMARY KEY,
  payment_id TEXT NOT NULL REFERENCES qris_payments(id),
  event_type TEXT NOT NULL,
  detail_json TEXT NOT NULL DEFAULT '{}',
  created_at TEXT NOT NULL
);

CREATE INDEX IF NOT EXISTS idx_qris_payment_events_payment
  ON qris_payment_events (payment_id, created_at DESC);
