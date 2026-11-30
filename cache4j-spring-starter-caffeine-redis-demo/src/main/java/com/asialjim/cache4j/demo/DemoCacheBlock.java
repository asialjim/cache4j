package com.asialjim.cache4j.demo;

import com.asialjim.cache4j.strategy.CacheBlock;
import com.asialjim.cache4j.strategy.LocalStrategy;

/**
 * 缓存声明：一个枚举常量就是一个 namespace。
 *
 * <p>枚举的好处是"这个应用声明了哪些缓存"能一眼看全，而且编译期可查、
 * IDE 可跳转。{@code @Cacheable(cacheNames = "...")} 里的名字应当来自这里。</p>
 */
public enum DemoCacheBlock implements CacheBlock {

    /**
     * 用户详情：DYNAMIC 策略——只有热点用户才进本地缓存。
     *
     * <p>选 DYNAMIC 是因为用户数据访问分布极不均匀：少数活跃用户占绝大多数流量。</p>
     */
    USER_DETAIL("demo:user", "用户详情", LocalStrategy.DYNAMIC),

    /**
     * 订单列表：STATIC 策略——全量缓存。
     *
     * <p>订单列表的 key 数量有限且都会被访问，没必要做热点判定。</p>
     */
    ORDER_LIST("demo:order", "订单列表", LocalStrategy.STATIC);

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
