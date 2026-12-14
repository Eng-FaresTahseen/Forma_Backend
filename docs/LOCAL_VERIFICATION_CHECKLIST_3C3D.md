# Local verification 3C-3D (nothing was compiled or run when this was written)
1. `mvn -q test -Dtest=SubscriptionManagementTest,SubscriptionExpirationTest,SubscriptionLifecycleTest,SubscriptionServiceTest,RequestDtosHaveNoPrivilegeFieldsTest`
2. Start the app. No migration is needed for 3C-3D (020 from 3C-3C is enough).
3. Security: `GET /api/subscription` without a token -> 401. With a USER token -> 200 (own data). `GET /api/admin/subscriptions` with a USER token -> 403, with an ADMIN token -> 200.
4. Filters (needs a DB; the JPA predicates are not covered by the mocked tests): create terms in each status, then check `status=ACTIVE|EXPIRED|CANCELED`, `plan=pro` (and `plan=premium` = PRO), `userId=`, `q=<part of an email>`, combined filters, `size=101` -> 400.
5. `POST .../activate-term` (ANNUAL), then `GET /api/admin/subscriptions?userId=` shows the new ACTIVE term and the previous one CANCELED; `GET /api/subscription/history` as that user shows both; `.../audit` shows ACTIVATE with your admin id and the term id.
6. `POST .../change-plan` MONTHLY on an ANNUAL subscription -> new term, PLAN_CHANGED audit; repeat -> 409.
7. As another USER, `GET /api/subscription/history` must not show the first user's terms.
