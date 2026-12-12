# Milestone 2B - Part 1 report (vision foundation)

Status: **Part 1 of 2 implemented. Milestone 2B is NOT complete.** Part 2 is described in `MILESTONE_2B_PART2_HANDOFF.md`.

## Done (inspected source + tests)
| Item | Where |
|---|---|
| Image value type (jpeg/png/webp, bytes copied, never printed) | `ai/ImageInput` |
| `AiRequest` carries images; old 5-arg ctor kept; invariants (images <=> VISION, <=5, need a user message) | `ai/AiRequest` |
| Vision-only routing: non-vision models dropped from VISION chains; none configured => `NOT_CONFIGURED` | `ai/AiRouter.configuredChain` |
| Gemini `inlineData` serialisation | `ai/provider/GeminiProvider.buildBody` |
| OpenAI-style `image_url` data-URL serialisation (Groq, OpenRouter) | `ai/provider/OpenAiCompatibleProvider.buildBody` |
| Upload validation from real bytes (magic numbers), size cap, MIME + extension agreement | `logic/ImageValidator`, `logic/ImageRejectedException` |
| Config: `coach.image.max-bytes` (3,000,000), `coach.image.free.daily` (0), `coach.image.premium.daily` (5) - quota keys not yet read by code | `application.properties`, `.env.example` |
| `ImageValidator` bean | `ai/config/AiConfig` |
| Docs | `docs/AI_PROVIDERS.md` (Vision section) |

## NOT done (all of Part 2)
Endpoint `POST /api/coach/food-analysis`, `FoodAnalysisData` + parser/renderer branch, image quota (entity/repo/service/migration),
`FOOD_IMAGE_ANALYSIS` usage feature, endpoint/quota/FOOD_ANALYSIS tests, `docs/COACH_API.md` + `docs/DEPLOYMENT.md` updates,
`FORMA_PROJECT_STATE.md` 2B final status, final `MILESTONE_2B_REPORT.md`, `MILESTONE_2B_TO_2C_HANDOFF.md`, final ZIP.
Also: the 2A guard in `CoachConversationService.chat` (`type == FOOD_ANALYSIS` -> 400) is still in place and must stay until the endpoint exists.

## Verification - what actually ran
Maven/Spring/Hibernate jars are not available in this sandbox (Maven Central is not reachable), so **`mvn test`, `mvn package`, `docker build` = NOT RUN.**
A partial check was run instead, and it is weaker than `mvn test`:
- JDK 21 `javac` compiled the `ai/` package, `logic/Image*`, the adapters (against Ubuntu's Jackson 2.14 + slf4j; Spring annotations stubbed),
  `GeminiKeyPool` and all of `src/test/.../ai/**` plus the new tests.
- Tests were executed with a **hand-written minimal JUnit stand-in** (not JUnit 5, not Spring).

| Result | Tests |
|---|---|
| Ran, passed (stand-in runner) | `ImageValidatorTest` (8), `VisionRequestTest` (6), `VisionAdaptersTest` (4), existing `ProviderAdaptersTest` (14), `AiRouterTest` + `RoutingAndCapabilityTest` + `ConversationAndHealthTest` (35) -> 67 total, 0 failed |
| Not run | Everything else, including 2A tests, `CoachServiceTest`, Spring context test, all Spring-dependent code (`AiConfig` bean edit is uncompiled) |

Jackson 2.14 here vs. the project's newer Jackson 2 - serialisation of these simple trees is not expected to differ, but that is unproven.
Run `mvn -B test` locally before building Part 2 (2A was also never run).

## Verification sources (web, Dec 12 2026)
- Vercel Functions request body limit is 4.5 MB (vercel.com docs/KB); a 20 MiB beta needs `VERCEL_SUPPORT_LARGE_REQUEST_BODY=1` - not adopted. Containers run as Vercel Functions per Vercel's Docker guide.
- Groq vision docs: OpenAI-style `image_url` with `data:` base64 URL; max 5 images per request. Groq's vision model named in docs is a Qwen model, not matched by `CapabilityDetector`.
- NOT verified: Gemini inlineData against Google docs; any provider's per-image size/type limits; any model ID's availability or free quota.
