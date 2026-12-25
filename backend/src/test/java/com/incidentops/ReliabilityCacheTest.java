package com.incidentops;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.incidentops.incident.ReliabilityCache;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.*;
import org.springframework.data.redis.RedisConnectionFailureException;
import org.springframework.data.redis.core.*;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/** The pause after a Redis failure. InfrastructureIT stops a real Redis server; this test counts the calls. */
class ReliabilityCacheTest {
    private final StringRedisTemplate redis = mock(StringRedisTemplate.class);
    @SuppressWarnings("unchecked") private final ValueOperations<String, String> values = mock(ValueOperations.class);
    private final SimpleMeterRegistry metrics = new SimpleMeterRegistry();
    @BeforeEach void connect() { when(redis.opsForValue()).thenReturn(values); }
    private ReliabilityCache cache(long pauseMs) { return new ReliabilityCache(redis, new ObjectMapper(), metrics, true, pauseMs); }

    @Test void afterOneFailureReadsAndWritesSkipRedisButInvalidationStillTries() {
        when(values.get(anyString())).thenThrow(new RedisConnectionFailureException("down"));
        var cache = cache(60_000);
        for (int i = 0; i < 5; i++) assertThat(cache.get("k", String.class)).isNull();
        cache.putAfterCommit("k", "v");
        cache.invalidateAfterCommit("team", "incident");
        verify(values, times(1)).get("k");
        verify(values, never()).set(anyString(), anyString(), any(java.time.Duration.class));
        verify(redis, times(1)).delete(anyCollection());
        assertThat(metrics.counter("incidentops.cache.reads", "result", "skipped").count()).isEqualTo(4);
    }
    @Test void theCacheIsUsedAgainAfterThePause() throws Exception {
        when(values.get(anyString())).thenThrow(new RedisConnectionFailureException("down")).thenReturn("\"back\"");
        var cache = cache(30);
        assertThat(cache.get("k", String.class)).isNull();
        Thread.sleep(60);
        assertThat(cache.get("k", String.class)).isEqualTo("back");
    }
    @Test void anUnreadableValueDoesNotSwitchTheCacheOff() {
        when(values.get(anyString())).thenReturn("{broken").thenReturn("\"fine\"");
        var cache = cache(60_000);
        assertThat(cache.get("k", String.class)).isNull();
        assertThat(cache.get("k", String.class)).isEqualTo("fine");
    }
}
