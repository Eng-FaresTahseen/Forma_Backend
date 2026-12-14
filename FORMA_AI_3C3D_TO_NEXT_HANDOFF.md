# 3C-3D -> next handoff
- User reads: `/api/subscription`, `/entitlements`, `/history`. Admin reads: `/api/admin/subscriptions[...]`. Writes: `PUT /api/admin/users/{id}/subscription` (ACTIVATE/EXTEND/DEACTIVATE), `POST .../activate-term`, `POST .../change-plan`; all via `SubscriptionLifecycleService`. No migration in 3C-3D (next is **021**).
- Missing: payments/PURCHASE source, user self-cancel, MAX plan, a user-facing plan catalogue endpoint with prices, term filter by date range, MockMvc/security-chain tests (none exist in this project).
- Open: nothing compiled or run. Run `docs/LOCAL_VERIFICATION_CHECKLIST_3C3D.md` first.
