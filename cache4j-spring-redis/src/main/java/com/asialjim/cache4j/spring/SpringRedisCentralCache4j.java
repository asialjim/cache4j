package com.asialjim.cache4j.spring;

import com.asialjim.cache4j.central.redis.AbstractRedisCentralCache4j;
import com.asialjim.cache4j.central.redis.RedisClient4j;
import com.asialjim.cache4j.strategy.CacheStrategy;

public class SpringRedisCentralCache4j<V> extends AbstractRedisCentralCache4j<V> {
    private final CacheStrategy cacheStrategy;
    public SpringRedisCentralCache4j(
            RedisClient4j<V> client,
            CacheStrategy cacheStrategy
    ) {

        super(client);
        this.cacheStrategy = cacheStrategy;
    }

    @Override
    public CacheStrategy getCacheStrategy() {
        return this.cacheStrategy;
    }
}
