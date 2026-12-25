package com.incidentops.ai;

/** Single seam to a language model. Implementations return the raw model text and its token usage; validation happens elsewhere. */
public interface AiModelClient {
    /** Token counts are null when the provider does not report them. */
    record Reply(String text, Integer inputTokens, Integer outputTokens) { }

    String providerName();
    String modelName();
    /** True only for the deterministic test provider, so the UI and reports can label its output as non-live. */
    boolean isFake();
    Reply complete(String systemPrompt, String userPrompt) throws AiProviderException;

    class AiProviderException extends Exception {
        public enum Kind { DISABLED, NOT_CONFIGURED, TIMEOUT, RATE_LIMITED, UNAVAILABLE }
        private final Kind kind;
        public AiProviderException(Kind kind, String message) { super(message); this.kind = kind; }
        public Kind kind() { return kind; }
    }
}
