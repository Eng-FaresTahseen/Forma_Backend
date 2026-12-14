# Milestone 3C-3A report: subscription term data model

## Implemented (written; NOT compiled, NOT run)
- **Model**: new `subscription_term` table + `SubscriptionTerm` entity + `SubscriptionTermRepository`. The existing model had only user-row plan/expiry and `subscription_audit` (no per-term record), so a term table was the smallest addition; the user row stays authoritative for the effective plan (no competing system). Details: `docs/SUBSCRIPTION_TERMS_3C3A.md`.
- **Semantics**: MONTHLY = calendar months, ANNUAL = calendar years, anchored (no drift), leap-day safe, `coach.quota-timezone`; CUSTOM for legacy/custom durations. Independent of monthly AI resets (untouched).
- **Price snapshot**: `SubscriptionTermService.newTerm` copies catalogue price/currency (BigDecimal); immutable entity, no recalculation. Legacy terms: price NULL (not guessed).
- **Legacy**: migration 018 backfills one CUSTOM term per stored PRO/PREMIUM user keeping the exact expiry; source derived from the latest audit action; `users`, audit, requests, redemption codes untouched; idempotent; one ACTIVE term per user enforced.
- **Plan/role**: ADMIN never grants a plan; MAX inactive cannot get a term; PREMIUM->PRO untouched.
- **Not done (by scope)**: no workflow writes terms yet (3C-3B), no payments, renewal, cancellation API, scheduler or UI.

## Migration
**018_subscription_terms.sql** (next free **019**): table, FKs (users cascade, plan_catalogue), CHECKs, 2 indexes, partial unique `uk_subterm_one_active`, backfill.

## Verification (honest)
| Item | Status |
|---|---|
| Code, migration, docs | Written; statically re-read |
| `SubscriptionTermTest` (monthly, annual, month boundary, leap year, price snapshot, legacy custom, expiry preservation incl. migration-text check, ADMIN independence, MAX inactive) | Written, **NOT RUN** (no Spring/Mockito jars, no Maven repo; none downloaded). `javac` parse scan: no syntax errors |
| Migration 018 on PostgreSQL, Hibernate mapping | **Unverified** |

## Limitations
Terms drift from the user row after migration until 3C-3B wires writes; backfilled terms have unknown original length and price; end-of-term status is not updated by any scheduler (ACTIVE/EXPIRED set only at backfill).

## Files
Created: `db/migrations/018_subscription_terms.sql`, `entity/subscription/SubscriptionTerm.java`, `repository/subscription/SubscriptionTermRepository.java`, `service/SubscriptionTermService.java`, `service/SubscriptionTermTest.java` (test), `docs/SUBSCRIPTION_TERMS_3C3A.md`, `docs/LOCAL_VERIFICATION_CHECKLIST_3C3A.md`, this report, `FORMA_AI_3C3A_TO_3C3B_HANDOFF.md`.
Modified: `FORMA_PROJECT_STATE.md`.
