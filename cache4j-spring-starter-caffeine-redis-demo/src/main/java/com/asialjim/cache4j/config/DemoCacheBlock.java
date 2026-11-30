package com.asialjim.cache4j.config;

import com.asialjim.cache4j.strategy.CacheBlock;
import com.asialjim.cache4j.strategy.LocalStrategy;

/**
 * 缓存声明：三种本地策略各演示一个 namespace。
 *
 * <p>枚举是声明的唯一来源。{@code @Cacheable(cacheNames = "...")} 里的名字必须来自这里——
 * 拼错的话 {@code CacheStrategyDataSource.Default} 会用一个默认策略顶上，缓存照样「能跑」，
 * 只是策略不是你声明的那份，而且没有任何提示。</p>
 */
public enum DemoCacheBlock implements CacheBlock {

    /**
     * STATIC：本地全量缓存，读写都落本地。
     */
    STATIC_ENTRY("demo:static", "静态缓存演示", LocalStrategy.STATIC),

    /**
     * DYNAMIC：只有热点才进本地，本地副本由读路径回填。
     */
    DYNAMIC_ENTRY("demo:dynamic", "动态缓存演示", LocalStrategy.DYNAMIC),

    /**
     * NONE：本地不缓存，每次读都到中央。
     */
    NONE_ENTRY("demo:none", "无本地缓存演示", LocalStrategy.NONE);

    private final String namespace;
    private final String description;
    private final LocalStrategy localStrategy;

    DemoCacheBlock(String namespace, String description, LocalStrategy localStrategy) {
        this.namespace = namespace;
        this.description = description;
        this.localStrategy = localStrategy;
    }

    @Override
    public String getNamespace() {
        return namespace;
    }

    @Override
    public String getDescription() {
        return description;
    }

    @Override
    public LocalStrategy getLocalStrategy() {
        return localStrategy;
    }
}
