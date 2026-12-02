package com.asialjim.cache4j.strategy;

import lombok.RequiredArgsConstructor;

import java.util.Objects;

@RequiredArgsConstructor
public class CacheStrategyAdministrator {

    /**
     * 数据源
     */
    private final CacheStrategyDataSource dataSource;

    /**
     * 策略自举缓存。
     *
     * <p>值类型是 {@link CacheStrategyProperty} 而不是 {@link CacheStrategy}：
     * 前者是普通 POJO，能安全落中央；后者是 record + {@code Supplier}，
     * 写进 Redis 只会得到一串 lambda 类名，重启后再也读不回来。</p>
     */
    private final CacheStrategyCache cacheStrategyCache;

    public CacheStrategyPageView pageOf(int page, int size, String namespace, String description) {
        return this.dataSource.pageOf(page, size, namespace, description);
    }

    public CacheStrategyView namespaceOf(String namespace) {
        CacheStrategyProperty cacheStrategy = this.dataSource.propertyOf(namespace);
        if (Objects.isNull(cacheStrategy))
            cacheStrategy = CacheBlockTranslator.INSTANCE.translate(namespace, "不存在的策略", LocalStrategy.NONE.name());
        return CacheStrategyView.viewOf(cacheStrategy);
    }

    public CacheStrategyView modify(CacheStrategyView cacheStrategyView) {
        CacheStrategyProperty property = CacheStrategyView.propertyOf(cacheStrategyView);
        property = this.dataSource.modify(property);
        this.cacheStrategyCache.evict(property.getNamespace());
        return CacheStrategyView.viewOf(property);
    }
}