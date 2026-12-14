# Plan catalogue and PREMIUM -> PRO migration (Milestone 3C-1)

## Terminology
| Customer name | Code | Meaning |
|---|---|---|
| Forma Free | `FREE` | default tier |
| Forma Pro | `PRO` | paid tier (the old internal identifier was `PREMIUM`) |
| Forma Max | `MAX` | reserved, **inactive**, not purchasable, no entitlements |

`USER` / `ADMIN` are **roles** (`users.role`), never plans. Nothing assigns a plan because of a role and nothing assigns a role because of a plan.

## Catalogue (`plan_catalogue`, entity `PlanDefinition`)
Columns: `code` (PK), `display_name`, `description`, `active`, `public_visible`, `purchasable`, `display_order`, `currency`, `monthly_price`, `annual_price`, `created_at`, `updated_at`.
DB CHECKs: code format; an **inactive plan can be neither public nor purchasable**; prices >= 0; 3-letter currency.

| Code | Name | active | public | purchasable | order | EGP monthly | EGP annual |
|---|---|---|---|---|---|---|---|
| FREE | Forma Free | yes | yes | no | 10 | 0.00 | 0.00 |
| PRO | Forma Pro | yes | yes | yes | 20 | 149.00 | 1490.00 |
| MAX | Forma Max | **no** | no | no | 30 | NULL | NULL |

Prices are provisional data in the table (annual = 10 x monthly, about two months free). Change them with SQL, e.g.
`UPDATE plan_catalogue SET monthly_price = 169, annual_price = 1690, updated_at = now() WHERE code = 'PRO';`
Rows are created by migration 013 **and**, if missing, by `PlanCatalogueSeeder` at startup (insert-if-missing only, never overwrites; seed values from `plans.seed.*` / `PLANS_SEED_*`).
Read access: `PlanCatalogueService` (`find`, `all`, `publicPlans`, `isPurchasable`). No plan-management API and no payment code exist.

Future entitlements: table `plan_entitlement` (`plan_code` FK, `entitlement_key`, `entitlement_value`, unique pair) is created empty. Nothing reads or writes it in 3C-1.

## Entitlement tier vs catalogue
`UserPlan` (the tier code branches on) is `FREE`, `PRO`. `MAX` is intentionally **not** an enum value: a stored `MAX` or any unknown code fails safe to FREE (`PlanCodes.toUserPlan`) until 3C-2 defines MAX entitlements.

## What the migration (`db/migrations/013_plan_catalogue_and_pro_rename.sql`) does
| Data | Action |
|---|---|
| `users.subscription_plan` | `PREMIUM` (any case) -> `PRO`. `subscription_expires_at` untouched, so every expiry and every active/expired state is preserved. |
| `subscription_request.requested_plan` | `PREMIUM` -> `PRO`; status, `created_at`, `updated_at`, `reviewed_*`, `granted_until` untouched; default -> `PRO`; `ck_subreq_plan` widened to `IN ('PRO','PREMIUM')`. |
| `subscription_audit` | **Not modified** (append-only history). Old rows keep `PREMIUM`; API output maps it to `PRO` (`AuditView`). New rows write `PRO`. |
| `ai_usage_event`, `ai_job`, `coach_usage`, `image_usage`, redemption codes (`pro_redemption_code`), support, FAQ, app releases | Not modified. Old usage rows keep `plan='PREMIUM'`; admin AI analytics with `plan=PRO` matches both spellings. |
| Self-check | One `DO` block fingerprints (id, expiry) of all Pro-class users before and after; any difference or leftover `PREMIUM` raises and rolls the whole script back. |

The repo has no "activation timestamp" column on `users`; activation history is `subscription_audit.created_at` (untouched).
The script is idempotent and runs in one transaction.

## Deploy order (important)
1. Take a database snapshot/backup.
2. Deploy the 3C-1 code. It reads **both** `PRO` and legacy `PREMIUM`, so nobody loses Pro before the script runs. (Until step 3, creating a *new* subscription request fails the old CHECK, because the code now writes `PRO`.)
3. Run `013` immediately afterwards.
Reverse order (013 first) would make the *old* code read `PRO` users as Free until it is redeployed. Rolling back the code after 013 is therefore not safe without reverting data (`UPDATE users SET subscription_plan='PREMIUM' WHERE subscription_plan='PRO'`, plus the same for `subscription_request`).

## Compatibility aliases
* Env vars: `*_PRO_*` is primary, the old `*_PREMIUM_*` name still works (`COACH_PRO_DAILY_MESSAGES` / `COACH_PREMIUM_DAILY_MESSAGES`, `COACH_PRO_HISTORY_TURNS`, `COACH_PRO_MAX_OUTPUT_TOKENS`, `COACH_PRO_MODEL`, `COACH_PRO_THINKING_LEVEL`, `AI_ROUTE_PRO_TEXT|VISION`, `AI_GROQ_PRO_MODEL`, `COACH_IMAGE_PRO_DAILY`, `AI_SCHEDULER_PRO_HEAD_START_SECONDS`). Property keys such as `coach.premium.*` keep their historical name (internal). Note the existing gotcha: an env var that is set but empty counts as set.
* API input: admin filter `plan=` accepts `FREE`, `PRO`, and `PREMIUM` (= PRO).
* API output changes (intentional, per the milestone): plan strings are now `"PRO"` instead of `"PREMIUM"` in `GET /api/coach/usage` and chat responses (`plan`), food-analysis usage, redeem response, subscription request `requestedPlan`, admin user/summary/brief `plan`, audit views and `GET /api/admin/me`. The Flutter app and Angular panel must accept `PRO` (3C-2 handoff). Admin dashboard JSON field names (`premiumActive`, ...) are unchanged to avoid breaking clients.
