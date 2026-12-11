package com.ft.forma.ai;

/**
 * Strategy interface: one implementation (adapter) per vendor. All HTTP and JSON details of a
 * vendor live inside its implementation; the router and the business layer only see this.
 */
public interface AiProvider {

    AiProviderType type();

    /** True when a key is present. Unconfigured providers are skipped by the router. */
    boolean isConfigured();

    /**
     * Calls the vendor once (adapters may rotate over several keys internally).
     *
     * @throws AiProviderException with a {@link FailureKind}; never any other checked/unchecked
     *                             exception for expected vendor failures
     */
    AiResponse generate(AiRequest request, String model);
}
