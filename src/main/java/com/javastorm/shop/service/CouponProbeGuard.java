package com.javastorm.shop.service;

import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.time.Clock;
import java.util.function.Supplier;

/**
 * 防止用脚本批量试探优惠码：同一 IP 10 分钟内试错（无效、过期、不适用）{@link #MAX_FAILURES} 次后，
 * 暂停这个 IP 的优惠码试算，期间连正确的优惠码也不再返回结果，否则脚本仍能从“成功”里筛出有效优惠码。
 * 正常顾客输错几次不受影响。开启 Redis 时各节点共用计数。
 */
@Component
public class CouponProbeGuard {

    static final int MAX_FAILURES = 20;

    private final RateLimiter failures;

    @Autowired
    public CouponProbeGuard(@Value("${shop.redis.enabled:false}") boolean redisEnabled,
                            ObjectProvider<StringRedisTemplate> redisProvider) {
        this(Clock.systemUTC(), redisEnabled ? redisProvider.getIfAvailable() : null);
    }

    CouponProbeGuard(Clock clock, StringRedisTemplate redis) {
        this.failures = new RateLimiter(MAX_FAILURES, Integer.MAX_VALUE, clock, "coupon-probe", redis);
    }

    /** 试算优惠码；没填优惠码时直接试算，不计数。 */
    public BigDecimal preview(String code, String client, Supplier<BigDecimal> preview) {
        if (code == null || code.isBlank()) {
            return preview.get();
        }
        String key = client == null ? "unknown" : client;
        if (failures.isLimited(key)) {
            throw new BusinessException("error.coupon.tooManyAttempts", "优惠码尝试次数过多，请 10 分钟后再试");
        }
        try {
            return preview.get();
        } catch (BusinessException e) {
            failures.tryAcquire(key);
            throw e;
        }
    }
}
