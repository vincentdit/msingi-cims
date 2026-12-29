-- b485: Msingi's own books in the console (Billing › Cash book): a chart of accounts, balanced journal entries with their receipts,
-- a cash book per bank, cash or mobile money account, and the month's reconciliation with the bank statement. Platform tables: no
-- institution's data, so no tenant column. Entries are never changed or deleted: a mistake is reversed by an opposite entry.

CREATE TABLE msingi_ledger_accounts (
    id         BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    code       VARCHAR(10)  NOT NULL UNIQUE,
    name       VARCHAR(120) NOT NULL,
    kind       VARCHAR(10)  NOT NULL CHECK (kind IN ('ASSET', 'LIABILITY', 'EQUITY', 'INCOME', 'EXPENSE')),
    is_cash    BOOLEAN      NOT NULL DEFAULT false,        -- a bank, cash or mobile money account: it has a cash book
    active     BOOLEAN      NOT NULL DEFAULT true,
    note       VARCHAR(300),
    created_at TIMESTAMPTZ  NOT NULL DEFAULT now(),
    CHECK (NOT is_cash OR kind = 'ASSET')
);

INSERT INTO msingi_ledger_accounts (code, name, kind, is_cash, note) VALUES
    ('1000', 'NMB bank account', 'ASSET', true, 'NMB account 22610064320; Lipa Namba and TIPS payments land here'),
    ('1010', 'Cash on hand', 'ASSET', true, NULL),
    ('1020', 'Mobile money wallet', 'ASSET', true, NULL),
    ('2000', 'VAT payable', 'LIABILITY', false, 'Only once Msingi is registered for VAT'),
    ('2100', 'Loans and amounts owed', 'LIABILITY', false, NULL),
    ('3000', 'Owner''s capital', 'EQUITY', false, 'Money the owner puts into the business, and business costs the owner paid personally'),
    ('3100', 'Owner''s drawings', 'EQUITY', false, 'Money the owner takes out for personal use: not a salary or an expense'),
    ('4000', 'CIMS licence and set-up fees', 'INCOME', false, NULL),
    ('4100', 'SMS bundles sold', 'INCOME', false, NULL),
    ('4200', 'Other services', 'INCOME', false, NULL),
    ('4900', 'Other income', 'INCOME', false, NULL),
    ('5000', 'Bank and mobile money charges', 'EXPENSE', false, NULL),
    ('5100', 'Business licence and BRELA fees', 'EXPENSE', false, NULL),
    ('5200', 'Hosting, servers and domains', 'EXPENSE', false, NULL),
    ('5300', 'SMS bought for resale', 'EXPENSE', false, NULL),
    ('5400', 'Internet and telephone', 'EXPENSE', false, NULL),
    ('5500', 'Transport and travel', 'EXPENSE', false, NULL),
    ('5600', 'Office and stationery', 'EXPENSE', false, NULL),
    ('5900', 'Other expenses', 'EXPENSE', false, NULL);

CREATE TABLE msingi_journal_entries (
    id                 BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    entry_no           VARCHAR(20)  NOT NULL UNIQUE,                     -- JV-2026-0001
    entry_date         DATE         NOT NULL,
    description        VARCHAR(300) NOT NULL,
    reference          VARCHAR(80),                                     -- receipt, transfer or cheque number
    kind               VARCHAR(10)  NOT NULL CHECK (kind IN ('CAPITAL', 'EXPENSE', 'DRAWINGS', 'RECEIPT', 'TRANSFER', 'GENERAL', 'BILLING', 'REVERSAL')),
    billing_payment_id BIGINT       UNIQUE REFERENCES billing_payments (id),   -- an institution's payment, posted once
    reverses_id        BIGINT       REFERENCES msingi_journal_entries (id),
    reversed_by_id     BIGINT       REFERENCES msingi_journal_entries (id),
    reversed_reason    VARCHAR(300),
    attachment_name    VARCHAR(200),
    attachment_type    VARCHAR(60),
    attachment_data    BYTEA,
    posted_by_name     VARCHAR(150) NOT NULL,
    created_at         TIMESTAMPTZ  NOT NULL DEFAULT now()
);
CREATE INDEX ix_msingi_journal_entries_date ON msingi_journal_entries (entry_date, id);

CREATE TABLE msingi_journal_lines (
    id         BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    entry_id   BIGINT        NOT NULL REFERENCES msingi_journal_entries (id),
    account_id BIGINT        NOT NULL REFERENCES msingi_ledger_accounts (id),
    debit      NUMERIC(14,2) NOT NULL DEFAULT 0 CHECK (debit >= 0),
    credit     NUMERIC(14,2) NOT NULL DEFAULT 0 CHECK (credit >= 0),
    memo       VARCHAR(200),
    CHECK ((debit > 0) <> (credit > 0))
);
CREATE INDEX ix_msingi_journal_lines_entry ON msingi_journal_lines (entry_id);
CREATE INDEX ix_msingi_journal_lines_account ON msingi_journal_lines (account_id);

-- The month's reconciliation of a cash account with its statement; once done, that month is closed to new entries on the account.
CREATE TABLE msingi_reconciliations (
    id                BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    account_id        BIGINT        NOT NULL REFERENCES msingi_ledger_accounts (id),
    month             DATE          NOT NULL CHECK (extract(day FROM month) = 1),
    statement_balance NUMERIC(14,2) NOT NULL,
    book_balance      NUMERIC(14,2) NOT NULL,
    difference        NUMERIC(14,2) NOT NULL,
    note              VARCHAR(500),
    done_by_name      VARCHAR(150)  NOT NULL,
    created_at        TIMESTAMPTZ   NOT NULL DEFAULT now(),
    UNIQUE (account_id, month)
);
