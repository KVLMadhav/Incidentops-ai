package com.incidentops;

import com.incidentops.ai.AiModelClient;
import com.incidentops.ai.FakeAiModelClient;

/** Test double: behaves like the deterministic fake unless a test installs a script (bad output, timeout, rate limit). */
public class ScriptedAiModelClient implements AiModelClient {
    public interface Script { String run(String system, String user) throws AiProviderException; }
    public static volatile Script script;
    public static volatile int calls;
    private final FakeAiModelClient fake = new FakeAiModelClient();
    @Override public String providerName() { return "fake"; }
    @Override public String modelName() { return "scripted-test-double"; }
    @Override public boolean isFake() { return true; }
    @Override public Reply complete(String system, String user) throws AiProviderException {
        calls++;
        Script s = script;
        return s == null ? fake.complete(system, user) : new Reply(s.run(system, user), 1200, 300);
    }
}
