# Subscription term data model (3C-3A)

**Table `subscription_term`** (migration 018, entity `SubscriptionTerm`): one row per user subscription term.
Columns: id, user_id (FK users, cascade), plan_code (FK plan_catalogue), billing_interval `MONTHLY|ANNUAL|CUSTOM`, status `ACTIVE|EXPIRED|CANCELED`, source `ADMIN|REQUEST_APPROVAL|REDEMPTION|PURCHASE|LEGACY`, started_at, current_period_start, current_period_end (NULL only for a legacy CUSTOM term), activated_at, canceled_at, price_amount numeric(12,2) + price_currency (snapshot, both or neither), created_at, updated_at.
Constraints: one ACTIVE term per user (partial unique index), end > start, MONTHLY/ANNUAL require an end, canceled_at set iff CANCELED, price >= 0.

**Not a second subscription system.** `users.subscription_plan` / `subscription_expires_at` and `subscription_audit` are unchanged and still decide the effective plan. Terms add history and the price snapshot. **Update (3C-3B):** admin change, request approval and redemption now write terms through `SubscriptionLifecycleService` (see `SUBSCRIPTION_LIFECYCLE_3C3B.md`); terms are no longer immutable (only `extendTo`, `expire`, `cancel`).

**Period semantics** (`SubscriptionTermService.periodEnd`): MONTHLY = + N calendar months, ANNUAL = + N calendar years, computed from the ANCHOR start (no month-end drift: 31 Jan -> 28/29 Feb -> 31 Mar; 29 Feb + 1 y = 28 Feb), in the `coach.quota-timezone` zone (default UTC). CUSTOM has no calendar rule. A term's validity is independent of AI usage periods: AI allowances still reset monthly (3C-2), even for ANNUAL.

**Price snapshot**: `newTerm` copies the catalogue monthly/annual price and currency at creation; the entity has no setters and nothing recalculates it. Inactive plans (MAX) and unknown plans cannot get a term; ADMIN role is never consulted.

**Legacy backfill**: each user with stored PRO/PREMIUM and no term gets one `CUSTOM` term: end = existing expiry (unchanged, NULL stays NULL), status ACTIVE/EXPIRED by that expiry, source from the latest non-DEACTIVATE audit action (REQUEST_APPROVED -> REQUEST_APPROVAL, CODE_REDEEMED -> REDEMPTION, ACTIVATE/EXTEND -> ADMIN, none -> LEGACY), start = that audit time (else user creation), price NULL (original price and length are not recoverable). Re-running adds nothing.
