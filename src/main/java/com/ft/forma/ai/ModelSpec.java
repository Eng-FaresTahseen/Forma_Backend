package com.ft.forma.ai;

import java.util.Set;

/** One routable model: a provider, the vendor's model name and what it can do. */
public record ModelSpec(AiProviderType provider, String model, Set<AiCapability> capabilities) {

    public ModelSpec {
        capabilities = Set.copyOf(capabilities);
    }

    public String id() {
        return provider.id() + ":" + model;
    }

    public boolean supports(AiCapability c) {
        return capabilities.contains(c);
    }
}
