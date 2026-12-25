package com.incidentops.incident;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.micrometer.core.instrument.MeterRegistry;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.*;
import java.time.Duration;
import java.util.*;

/**
 * PostgreSQL is authoritative. Redis failures affect latency/freshness, never availability of reads.
 * After a Redis failure, reads and writes of cached values skip Redis for a short pause. Without it every request waited for two
 * timeouts (one get, one set) while Redis was down. Invalidation is never skipped: a missed delete could serve old data.
 */
@Component
public class ReliabilityCache {
    private final StringRedisTemplate redis;
    private final ObjectMapper json;
    private final MeterRegistry metrics;
    private final boolean enabled;
    private final long pauseNanos;
    private volatile long pausedUntil=System.nanoTime();
    public ReliabilityCache(StringRedisTemplate redis,ObjectMapper json,MeterRegistry metrics,
                            @Value("${app.cache.enabled:true}") boolean enabled,
                            @Value("${app.cache.failure-pause-ms:5000}") long pauseMs) {
        this.redis=redis;this.json=json;this.metrics=metrics;this.enabled=enabled;this.pauseNanos=Duration.ofMillis(pauseMs).toNanos();
    }
    public static String detailKey(String team,String incident){return "incidentops:v1:team:"+team+":incident:"+incident;}
    private boolean paused(){return System.nanoTime()-pausedUntil<0;}
    public <T> T get(String key,Class<T> type) {
        if(!enabled)return null;
        if(paused()){metrics.counter("incidentops.cache.reads","result","skipped").increment();return null;}
        try {
            String value=redis.opsForValue().get(key);
            T result=value==null?null:json.readValue(value,type);
            String outcome=result==null?"miss":"hit";
            metrics.counter("incidentops.cache.reads","result",outcome).increment();
            org.slf4j.LoggerFactory.getLogger(getClass()).atDebug().addKeyValue("result",outcome).log("Cache read");
            return result;
        }catch(Exception e){failure(e);return null;}
    }
    public void putAfterCommit(String key,Object value) {
        if(!enabled||paused())return;
        afterCommit(()->{try {redis.opsForValue().set(key,json.writeValueAsString(value),Duration.ofSeconds(10));}
            catch(Exception e){failure(e);}});
    }
    public void invalidateAfterCommit(String team,String incident) {
        if(!enabled)return;
        afterCommit(()->{
            List<String> keys=new ArrayList<>();keys.add(detailKey(team,incident));
            keys.add("incidentops:v1:team:"+team+":summary");
            // The API permits precisely 1..90 days; bounded deletion avoids wildcard scans.
            for(int days=1;days<=90;days++)keys.add("incidentops:v1:team:"+team+":dashboard:"+days);
            try{redis.delete(keys);}catch(Exception e){failure(e);}
        });
    }
    private void failure(Exception e) {
        metrics.counter("incidentops.redis.errors").increment();
        // Only a Redis problem starts the pause; one unreadable cached value must not switch the cache off.
        if(e instanceof org.springframework.dao.DataAccessException)pausedUntil=System.nanoTime()+pauseNanos;
        org.slf4j.LoggerFactory.getLogger(getClass()).atWarn().addKeyValue("errorType",e.getClass().getSimpleName()).log("Redis fallback to PostgreSQL");
    }
    private static void afterCommit(Runnable action) {
        if(TransactionSynchronizationManager.isSynchronizationActive())
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization(){@Override public void afterCommit(){action.run();}});
        else action.run();
    }
}
