package com.asialjim.cache4j.spring;

import com.asialjim.cache4j.central.redis.AbstractRedisHotKeyDetector4j;
import com.asialjim.cache4j.central.redis.RedisClient4j;

public class SpringRedisHotKeyDetector4j extends AbstractRedisHotKeyDetector4j {
    private final RedisClient4j<?> redisClient4j;

    public SpringRedisHotKeyDetector4j(RedisClient4j<?> redisClient4j) {
        this.redisClient4j = redisClient4j;
    }


    @Override
    protected RedisClient4j<?> client() {
        return this.redisClient4j;
    }
}