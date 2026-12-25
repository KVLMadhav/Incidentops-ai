package com.incidentops.ai;

/** Used when no provider is configured. Never contacts anything. */
public final class DisabledAiModelClient implements AiModelClient {
    @Override public String providerName() { return "none"; }
    @Override public String modelName() { return "none"; }
    @Override public boolean isFake() { return false; }
    @Override public Reply complete(String systemPrompt, String userPrompt) throws AiProviderException {
        throw new AiProviderException(AiProviderException.Kind.NOT_CONFIGURED, "No AI provider is configured");
    }
}
