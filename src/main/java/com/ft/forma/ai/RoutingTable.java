package com.ft.forma.ai;

import com.ft.forma.entity.identity.UserPlan;

import java.util.ArrayList;
import java.util.EnumMap;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;

/**
 * The ordered list of models to try for (plan, capability). Built once from configuration:
 *
 *   AI_ROUTE_FREE_TEXT="groq:llama-3.1-8b-instant,gemini:gemini-3.5-flash-lite"
 *
 * Each entry is "provider:model" (split at the FIRST colon, so OpenRouter names such as
 * "meta-llama/llama-3.3-70b-instruct:free" work). Entries with an unknown provider are
 * ignored (a typo must not stop the app).
 *
 * Vision chains keep only models the {@link CapabilityDetector} says can see images. If a
 * vision chain is not configured it is derived from the text chain.
 *
 * MAX has its own optional chains (AI_ROUTE_MAX_TEXT / AI_ROUTE_MAX_VISION). When they are blank MAX uses exactly the
 * PRO chains, so enabling MAX never introduces a model or provider that has not been configured for PRO.
 */
public final class RoutingTable {

    private static final System.Logger LOG = System.getLogger(RoutingTable.class.getName());

    private final Map<UserPlan, List<ModelSpec>> text = new EnumMap<>(UserPlan.class);
    private final Map<UserPlan, List<ModelSpec>> vision = new EnumMap<>(UserPlan.class);

    public RoutingTable(
            String freeText, String premiumText,
            String freeVision, String premiumVision,
            CapabilityDetector detector
    ) {
        this(freeText, premiumText, freeVision, premiumVision, "", "", detector);
    }

    public RoutingTable(
            String freeText, String premiumText,
            String freeVision, String premiumVision,
            String maxText, String maxVision,
            CapabilityDetector detector
    ) {
        text.put(UserPlan.FREE, parse(freeText, detector, false));
        text.put(UserPlan.PRO, parse(premiumText, detector, false));
        vision.put(UserPlan.FREE, visionChain(freeVision, text.get(UserPlan.FREE), detector));
        vision.put(UserPlan.PRO, visionChain(premiumVision, text.get(UserPlan.PRO), detector));
        boolean ownText = maxText != null && !maxText.isBlank();
        boolean ownVision = maxVision != null && !maxVision.isBlank();
        text.put(UserPlan.MAX, ownText ? parse(maxText, detector, false) : text.get(UserPlan.PRO));
        vision.put(UserPlan.MAX, ownVision ? parse(maxVision, detector, true)
                : ownText ? visionChain("", text.get(UserPlan.MAX), detector) : vision.get(UserPlan.PRO));
    }

    public List<ModelSpec> chain(UserPlan plan, AiCapability capability) {
        UserPlan p = plan == null ? UserPlan.FREE : plan;
        return capability == AiCapability.VISION ? vision.get(p) : text.get(p);
    }

    private static List<ModelSpec> visionChain(String raw, List<ModelSpec> textChain, CapabilityDetector d) {
        if (raw != null && !raw.isBlank()) return parse(raw, d, true);
        List<ModelSpec> derived = new ArrayList<>();
        for (ModelSpec s : textChain) {
            if (s.supports(AiCapability.VISION)) derived.add(s);
        }
        return List.copyOf(derived);
    }

    static List<ModelSpec> parse(String raw, CapabilityDetector detector, boolean visionOnly) {
        List<ModelSpec> out = new ArrayList<>();
        if (raw == null) return List.of();
        for (String part : raw.split("[,;\\n]+")) {
            String entry = part.trim();
            if (entry.isEmpty()) continue;
            int colon = entry.indexOf(':');
            if (colon <= 0 || colon == entry.length() - 1) {
                LOG.log(System.Logger.Level.WARNING, "Ignoring route entry without provider:model: {0}", entry);
                continue;
            }
            var provider = AiProviderType.parse(entry.substring(0, colon));
            String model = entry.substring(colon + 1).trim();
            if (provider.isEmpty()) {
                LOG.log(System.Logger.Level.WARNING, "Ignoring route entry with unknown provider: {0}", entry);
                continue;
            }
            boolean sees = detector.supportsVision(provider.get(), model);
            if (visionOnly && !sees) {
                LOG.log(System.Logger.Level.WARNING, "Ignoring non-vision model in a vision route: {0}", entry);
                continue;
            }
            EnumSet<AiCapability> caps = EnumSet.of(AiCapability.TEXT);
            if (sees) caps.add(AiCapability.VISION);
            ModelSpec spec = new ModelSpec(provider.get(), model, caps);
            if (out.stream().noneMatch(s -> s.id().equals(spec.id()))) out.add(spec);
        }
        return List.copyOf(out);
    }
}
