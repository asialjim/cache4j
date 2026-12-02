package com.asialjim.cache4j.strategy;

import com.asialjim.cache4j.Cache4j;
import com.asialjim.cache4j.Lookup;
import com.asialjim.cache4j.key.StringKeyEncoder;
import com.asialjim.cache4j.level.Cache4jImpl;
import com.asialjim.cache4j.level.CentralCache4j;
import com.asialjim.cache4j.level.DynamicLocalCache4j;
import com.asialjim.cache4j.level.StaticLocalCache4j;

import java.util.function.Supplier;

public final class CacheStrategyCache implements Cache4j<String, CacheStrategyProperty> {
    private static final CacheStrategy cacheStrategy = CacheStrategyProperty.selfCacheStrategy;
    private final Cache4j<String, CacheStrategyProperty> delegate;

    public CacheStrategyCache(StaticLocalCache4j.Provider staticLocalCacheProvider,
                              DynamicLocalCache4j.Provider dynamicLocalCacheProvider,
                              CentralCache4j.Provider centralCacheProvider) {
        this.delegate = new Cache4jImpl<>(
                cacheStrategy,
                StringKeyEncoder.INSTANCE,
                staticLocalCacheProvider,
                dynamicLocalCacheProvider,
                centralCacheProvider
        );
    }

    @Override
    public String name() {
        return cacheStrategy.namespace();
    }

    @Override
    public Lookup<CacheStrategyProperty> get(String key, Supplier<CacheStrategyProperty> valueLoader) {
        return this.delegate.get(key, valueLoader);
    }

    @Override
    public Lookup<CacheStrategyProperty> lookup(String key) {
        return this.delegate.lookup(key);
    }

    @Override
    public void put(String key, CacheStrategyProperty value) {
        this.delegate.put(key, value);
    }

    @Override
    public void putSync(String key, CacheStrategyProperty value) {
        this.delegate.putSync(key, value);
    }

    @Override
    public void evict(String key) {
        this.delegate.evict(key);
    }

    @Override
    public void clear() {
        this.delegate.clear();
    }
}
