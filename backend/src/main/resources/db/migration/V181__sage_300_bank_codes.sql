-- b392: Sage 300 receives receipts into a bank by its Bank code (not a GL account): the bursary enters the code for each way money
-- comes in, for the A/R receipt batches CIMS writes.
ALTER TABLE sage_accounts DROP CONSTRAINT sage_accounts_kind_check;
ALTER TABLE sage_accounts ADD CONSTRAINT sage_accounts_kind_check CHECK (kind IN ('FEE', 'BANK', 'ADJUSTMENT', 'BANKCODE'));
