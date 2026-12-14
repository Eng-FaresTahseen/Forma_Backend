# Subscription lifecycle (3C-3B)

**One path.** `SubscriptionLifecycleService` (package `service`) is the only code that writes a subscription term, the effective plan on `users.subscription_plan / subscription_expires_at`, and the `subscription_audit` row for a grant. It has no controller and every public method is `@Transactional(MANDATORY)`: it joins the caller's transaction, so a failed audit or term write rolls back the user row, the term and (for redemption) the code state.

| Method | Used by | Behaviour |
|---|---|---|
| `activate(ActivationCommand)` | admin `ACTIVATE` | New term from `start` (default now, never future). An existing ACTIVE term is ended first (EXPIRED if its end passed, else CANCELED = replaced) and kept. |
| `grantOrExtend(ActivationCommand)` | request approval, redemption | Active Pro -> extend its term (never shorten); otherwise a new term. Plan validated either way. |
| `extend(ExtensionCommand)` | admin `EXTEND` | Moves the ACTIVE term's end later. Start, plan, interval, source, price snapshot unchanged; audit keeps previous and new end. `newEnd = null` = one more calendar period of the term's interval, anchored (31 Jan: 28 Feb -> 31 Mar). |
| `changePlan(ChangeCommand)` | internal only (no API yet) | PRO monthly <-> annual (or CUSTOM -> priced). Effective now; old term CANCELED and kept, new term with fresh full period and fresh price snapshot. **No proration or credit; remaining time of the old term is not carried over.** Same plan + interval = 409; FREE = use `deactivate`; MAX refused. |
| `deactivate(userId, actor, note)` | admin `DEACTIVATE` | Term ended (CANCELED, or EXPIRED if past its end), user back to FREE, audited. |

**Validation (server side only).** Plan must exist, be active in `plan_catalogue` and be Forma Pro (MAX is inactive and also not Pro; FREE is not a term). Interval MONTHLY/ANNUAL take the catalogue price and a calendar end; CUSTOM (day-based admin/approval/redemption grants, the existing contracts) needs an explicit end and has no price. Sources ADMIN / REQUEST_APPROVAL / REDEMPTION only: PURCHASE (no payments yet) and LEGACY (backfill) are refused. End must be after now and at most ~5 years ahead. The ADMIN role is never consulted.

**Dates.** `SubscriptionTermService.periodEnd` / `nextPeriodEnd`: calendar months/years from the anchor in `coach.quota-timezone`, no 30/365-day math, month-end and leap-day safe (29 Feb + 1 y = 28 Feb). CUSTOM grants keep the exact instant computed by the existing day-based rules.

**Audit.** Existing `subscription_audit` (actions REQUEST_APPROVED, ACTIVATE, EXTEND, DEACTIVATE, CODE_REDEEMED + new PLAN_CHANGED) now also stores nullable `term_id`, `billing_interval`, `price_amount`, `price_currency` (migration 019). Redemption notes carry the code id only, never the code.

**Concurrency.** User row lock first (`users.lockById`), then terms. A superseded term is `saveAndFlush`ed before the new ACTIVE row is inserted (Hibernate would run INSERT before UPDATE and trip `uk_subterm_one_active`). Redemption keeps its code row lock and single-use transition unchanged.

**Drift.** If the user row says Pro but no ACTIVE term exists (a grant between migration 018 and this release), extend/changePlan first create a LEGACY CUSTOM term mirroring the row. Re-running 018 also backfills. No scheduler: stale ACTIVE terms are closed when the next lifecycle operation touches the user.

**Not here:** payments, renewal, cancellation API, expiry scheduler, UI, MAX, AI quota changes.
