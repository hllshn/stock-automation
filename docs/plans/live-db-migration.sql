-- Run ONCE on the live PostgreSQL, BEFORE starting the new app version.
-- 1) Back up first:
--    docker exec postgres-container pg_dump -U root stock_db > backup_$(date +%F).sql
-- 2) Then:
--    docker exec -i postgres-container psql -U root -d stock_db -v ON_ERROR_STOP=1 < docs/plans/live-db-migration.sql
-- Everything runs in one transaction: either all of it applies or none of it.

BEGIN;

-- Large sales (many items) produce a ledger description longer than 255 chars; the sale used to fail.
ALTER TABLE transactions ALTER COLUMN description TYPE TEXT;

-- The old type check only allows SALE/STOCK_IN/STOCK_OUT/DEBT_IN/DEBT_OUT/CUSTOMER_ADD.
-- Without dropping it, debt payments, collections and customer updates are rejected.
ALTER TABLE transactions DROP CONSTRAINT IF EXISTS transactions_type_check;

-- Transaction.debt was @OneToOne (unique debt_id). Now every payment row of a debt links to it,
-- so drop the unique constraint / unique index on debt_id, whatever its generated name is.
DO $$
DECLARE r record;
BEGIN
  FOR r IN
    SELECT con.conname
    FROM pg_constraint con
    JOIN pg_attribute a ON a.attrelid = con.conrelid AND a.attnum = ANY (con.conkey)
    WHERE con.conrelid = 'transactions'::regclass AND con.contype = 'u'
      AND a.attname = 'debt_id' AND array_length(con.conkey, 1) = 1
  LOOP
    EXECUTE format('ALTER TABLE transactions DROP CONSTRAINT %I', r.conname);
  END LOOP;
  FOR r IN
    SELECT i.relname
    FROM pg_index x
    JOIN pg_class i ON i.oid = x.indexrelid
    JOIN pg_attribute a ON a.attrelid = x.indrelid AND a.attnum = x.indkey[0]
    WHERE x.indrelid = 'transactions'::regclass AND x.indisunique AND NOT x.indisprimary
      AND x.indnatts = 1 AND a.attname = 'debt_id'
  LOOP
    EXECUTE format('DROP INDEX IF EXISTS %I', r.relname);
  END LOOP;
END $$;

-- Money columns: double precision -> exact 2-decimal numbers (removes old float drift like 89.78999).
ALTER TABLE debt        ALTER COLUMN amount        TYPE numeric(10,2) USING round(amount::numeric, 2);
ALTER TABLE installment ALTER COLUMN amount        TYPE numeric(10,2) USING round(amount::numeric, 2);
ALTER TABLE sale        ALTER COLUMN total         TYPE numeric(10,2) USING round(total::numeric, 2),
                        ALTER COLUMN discount_rate TYPE numeric(5,2)  USING round(discount_rate::numeric, 2),
                        ALTER COLUMN final_total   TYPE numeric(10,2) USING round(final_total::numeric, 2);

COMMIT;

-- Part 2 (applied on dev too):
BEGIN;
-- Old @OneToOne left a unique constraint: a debt can only ever have one document.
ALTER TABLE document DROP CONSTRAINT IF EXISTS uksrlm8k1wpkm19o8dkip9tysw7;
-- PaymentMethod.CHECK (Çek) exists in code but the old check constraint rejects it. The Java enum still validates.
ALTER TABLE debt DROP CONSTRAINT IF EXISTS debt_payment_method_check;
COMMIT;

-- Nothing else to run: on first start the app adds debt.original_amount itself and
-- recalculates every customer's balance from their open debts.
