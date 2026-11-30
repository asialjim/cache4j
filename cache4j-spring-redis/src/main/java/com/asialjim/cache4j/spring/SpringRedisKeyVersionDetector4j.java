package com.asialjim.cache4j.spring;

import com.asialjim.cache4j.central.redis.AbstractRedisKeyVersionDetector4j;
import com.asialjim.cache4j.central.redis.RedisClient4j;

public class SpringRedisKeyVersionDetector4j extends AbstractRedisKeyVersionDetector4j {
    private final RedisClient4j<?> redisClient4j;

    public SpringRedisKeyVersionDetector4j(RedisClient4j<?> redisClient4j) {
        this.redisClient4j = redisClient4j;
    }

    @Override
    protected RedisClient4j<?> client() {
        return redisClient4j;
    }
}
