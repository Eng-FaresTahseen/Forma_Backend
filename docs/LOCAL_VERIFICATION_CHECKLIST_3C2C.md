# Local verification checklist - 3C-2C (adds to 3C-2A and 3C-2B items)

Local throw-away database only; never Supabase/production. **Nothing below was run by Claude** (no Maven, JDK or PostgreSQL in the sandbox).

1. `mvn -q test`: new `service/AiQuotaReservationTest` (mocks; its threaded test only emulates the atomic UPDATE). Also confirm Spring
   starts: `AiQuotaReservationService` has two constructors (public one `@Autowired`), the reaper is scheduled, Hibernate accepts `AiQuotaReservation` and the new ledger columns.
2. `createdb forma_3c2c && psql -v ON_ERROR_STOP=1 forma_3c2c -f db/verification/3c2c_reservation_check.sql`; last line `3C2C CHECK PASSED`.
   Covers the real statements: token and cost capacity refusals, idempotent key insert, owner-only release once, expiry once, settled untouched, negative-pending CHECK, rollback, table CHECKs.
3. **Two-session race (not in the script).** In a database prepared by step 2 (ledger `a0000000-0000-0000-0000-000000000001`, 1000 used, limit 5000), open two `psql` sessions:
   - S1: `BEGIN; update ai_usage_ledger set pending_tokens = pending_tokens + 3000, pending_cost_usd = pending_cost_usd + 0.001 where id='a0000000-0000-0000-0000-000000000001' and total_tokens + pending_tokens + 3000 <= 5000 and provider_cost_usd + pending_cost_usd + 0.001 <= 0.02;`  (leave open: `UPDATE 1`)
   - S2: the identical statement (it **blocks**).
   - S1: `COMMIT;` -> S2 returns `UPDATE 0` (the capacity was available only once). Repeat with `ROLLBACK;` in S1: S2 then returns `UPDATE 1`.
4. Same-key race: two sessions run the keyed `insert ... on conflict (user_id, idempotency_key) do nothing`; the second blocks, then reports `INSERT 0 0` after the first commits.
5. Reaper: insert a reservation with `expires_at` 40 s ahead (and matching pending), wait for the next 60 s tick with the app running, confirm status `RELEASED` and `pending_*` back to the earlier values; stop the app before expiry and confirm nothing is released until restart.
