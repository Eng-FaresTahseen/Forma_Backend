# Plan AI entitlements (Milestone 3C-2A)

Configurable AI allowances and feature permissions per plan, stored next to the plan catalogue. **Data only: nothing
enforces, meters or reserves against these values yet.**

## Storage
Table `plan_ai_entitlement` (migration `db/migrations/014_plan_ai_entitlements.sql`, entity `PlanAiEntitlement`),
one row per plan code, FK to `plan_catalogue(code)`. The 3C-1 key/value table `plan_entitlement` is still empty and
unused (typed columns and CHECKs were needed for a `BigDecimal` budget and feature levels); it can be dropped later.

| Column | Meaning |
|---|---|
| `enabled` | Entitlement switch. Disabled = grants nothing. |
| `monthly_total_tokens` | Monthly total AI token allowance (>= 0). |
| `monthly_input_tokens`, `monthly_output_tokens` | Optional sub-allowances (NULL = none); each <= total. |
| `monthly_cost_budget_usd` | Monthly AI cost budget, `numeric(12,4)` / `BigDecimal` (>= 0). |
| `coach_access`, `workout_plan_access`, `nutrition_plan_access`, `food_image_access` | `DISABLED` / `LIMITED` / `ENABLED`. |
| `created_at`, `updated_at` | Timestamps (same convention as `plan_catalogue`). |

Access levels: `DISABLED` no access; `LIMITED` only inside the feature's **existing** quota; `ENABLED` permitted, but
existing quotas and the monthly allowances still apply. **`ENABLED` never means unlimited.**

## Provisional launch defaults (NOT verified)
| | FREE | PRO |
|---|---:|---:|
| Monthly total tokens | 60,000 | 400,000 |
| Monthly cost budget (USD) | 0.02 | 0.35 |
| AI Coach | ENABLED | ENABLED |
| Workout plans | LIMITED | ENABLED |
| Nutrition plans | LIMITED | ENABLED |
| Food image analysis | LIMITED | LIMITED |

These are starting values. They are **not** reviewed against real provider prices or usage data and do **not**
guarantee profitability; review before relying on them. Food-image access is `LIMITED` for both plans because the
existing daily quotas (`coach.image.free.daily`, `coach.image.premium.daily`) stay the real limit. MAX has **no row**.

## Reading
`PlanEntitlementService.find(code)` returns the stored row. `findEffective(code)` returns it only if the row is
`enabled` **and** the catalogue plan is `active`. PREMIUM resolves to PRO. MAX, unknown and blank codes give empty.
Later code must call this service, not compare `plan == FREE/PRO`.

## Seeding / editing
Migration 014 and `PlanEntitlementSeeder` (runs after `PlanCatalogueSeeder`; initial values from
`plans.seed.ai.*` / env `PLANS_SEED_AI_{FREE,PRO}_MONTHLY_{TOKENS,COST_USD}`) both insert **only missing** rows, so
later edits in the database survive restarts. To change a limit: `UPDATE plan_ai_entitlement SET ... WHERE plan_code='PRO';`.

## Limitations
- The cost budget is stored only. 3B accounts per-attempt cost, but nothing sums it per user per month, and some
  models are unpriced (Groq): no cost data was invented. A financial allowance cannot be enforced until 3C-2B+ adds a ledger.
- Token allowances are not metered anywhere yet. Existing daily message/image quotas are unchanged.
