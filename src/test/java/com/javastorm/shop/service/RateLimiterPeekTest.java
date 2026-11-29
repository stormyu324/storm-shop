package com.javastorm.shop.service;

import org.junit.jupiter.api.Test;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ZSetOperations;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyDouble;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** isLimited 只查询不计数：本机模式和 Redis（集群）模式都要能判断是否已到上限。 */
class RateLimiterPeekTest {

    static final Clock CLOCK = Clock.fixed(Instant.parse("2026-11-29T08:00:00Z"), ZoneOffset.UTC);

    @Test
    void localPeekDoesNotCount() {
        RateLimiter limiter = new RateLimiter(2, Integer.MAX_VALUE, CLOCK, "t", null);
        assertThat(limiter.isLimited("ip")).isFalse();
        limiter.tryAcquire("ip");
        assertThat(limiter.isLimited("ip")).isFalse();
        assertThat(limiter.isLimited("ip")).isFalse();
        limiter.tryAcquire("ip");
        assertThat(limiter.isLimited("ip")).isTrue();
        assertThat(limiter.isLimited("other")).isFalse();
    }

    @Test
    @SuppressWarnings("unchecked")
    void redisPeekReadsTheSharedCount() {
        StringRedisTemplate redis = mock(StringRedisTemplate.class);
        ZSetOperations<String, String> zset = mock(ZSetOperations.class);
        when(redis.opsForZSet()).thenReturn(zset);
        when(zset.zCard(eq("storm:rl:coupon-probe:client:1.2.3.4"))).thenReturn(20L);
        when(zset.zCard(eq("storm:rl:coupon-probe:client:5.6.7.8"))).thenReturn(3L);
        when(zset.removeRangeByScore(org.mockito.ArgumentMatchers.anyString(), anyDouble(), anyDouble())).thenReturn(0L);

        RateLimiter limiter = new RateLimiter(20, Integer.MAX_VALUE, CLOCK, "coupon-probe", redis);
        assertThat(limiter.isLimited("1.2.3.4")).isTrue();
        assertThat(limiter.isLimited("5.6.7.8")).isFalse();
    }
}
