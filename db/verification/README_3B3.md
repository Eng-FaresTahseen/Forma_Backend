# 3B-3 SQL verification (LOCAL throw-away PostgreSQL only, never Supabase/production)

1. `createdb forma_test && psql forma_test -f db/migrations/012_ai_spend_protection.sql`
2. `psql forma_test -f db/verification/3b3_spend_statements_check.sql`  (the store's exact statements as PREPAREd statements;
   expect: second reserve returns 0 rows, second close returns 0 rows, second raise_level updates 0, duplicate unreserved inserts 0).
3. Race: reset (`truncate ai_spend_period, ai_spend_reservation`), then start 40 sessions of `3b3_spend_race_session.sql` at once
   (ceiling 0.10, 0.01 each, no ON_ERROR_STOP): expect ALL reserved = 0.10 exactly, 10 reservation rows, the rest raise DENIED and roll back.
