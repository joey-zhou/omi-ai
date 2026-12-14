package io.github.joeyzhou.omi.memory;

import java.time.Duration;
import java.util.List;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.stereotype.Component;

/**
 * Redis-backed distributed lease store using {@code SET NX PX} and owner-checked Lua release/renew scripts.
 */
@Component
public class RedisSyncLeaseStore implements SyncLeaseStore {

    private static final DefaultRedisScript<Long> RELEASE_SCRIPT = new DefaultRedisScript<>(
            "if redis.call('get', KEYS[1]) == ARGV[1] then return redis.call('del', KEYS[1]) else return 0 end",
            Long.class);

    private static final DefaultRedisScript<Long> RENEW_SCRIPT = new DefaultRedisScript<>(
            "if redis.call('get', KEYS[1]) == ARGV[1] then return redis.call('pexpire', KEYS[1], ARGV[2]) else return 0 end",
            Long.class);

    private final StringRedisTemplate redisTemplate;

    public RedisSyncLeaseStore(StringRedisTemplate redisTemplate) {
        this.redisTemplate = redisTemplate;
    }

    @Override
    public boolean tryAcquire(String leaseKey, String ownerToken, long leaseMs) {
        Boolean acquired = redisTemplate.opsForValue()
                .setIfAbsent(leaseKey, ownerToken, Duration.ofMillis(Math.max(1000L, leaseMs)));
        return Boolean.TRUE.equals(acquired);
    }

    @Override
    public boolean renew(String leaseKey, String ownerToken, long leaseMs) {
        Long result = redisTemplate.execute(
                RENEW_SCRIPT,
                List.of(leaseKey),
                ownerToken,
                String.valueOf(Math.max(1000L, leaseMs)));
        return result != null && result == 1L;
    }

    @Override
    public void release(String leaseKey, String ownerToken) {
        redisTemplate.execute(RELEASE_SCRIPT, List.of(leaseKey), ownerToken);
    }
}
