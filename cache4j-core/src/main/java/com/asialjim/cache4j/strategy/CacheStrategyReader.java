package com.asialjim.cache4j.strategy;

import com.asialjim.cache4j.Cache4j;
import com.asialjim.cache4j.key.StringKeyEncoder;
import com.asialjim.cache4j.level.Cache4jImpl;
import com.asialjim.cache4j.level.CentralCache4j;
import com.asialjim.cache4j.level.DynamicLocalCache4j;
import com.asialjim.cache4j.level.StaticLocalCache4j;

/**
 * 缓存策略读取器
 */
public class CacheStrategyReader {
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
    private final Cache4j<String, CacheStrategyProperty> cacheStrategyCache;

    public CacheStrategyReader(CacheStrategyDataSource dataSource,
                               StaticLocalCache4j.Provider staticLocalCacheProvider,
                               DynamicLocalCache4j.Provider dynamicLocalCacheProvider,
                               CentralCache4j.Provider centralCacheProvider) {
        this.dataSource = dataSource;

        this.cacheStrategyCache = new Cache4jImpl<>(
                CacheStrategyProperty.selfCacheStrategy,
                StringKeyEncoder.INSTANCE,
                staticLocalCacheProvider,
                dynamicLocalCacheProvider,
                centralCacheProvider
        );
    }

    public CacheStrategy namespaceOf(String namespace) {
        return propertyOf(namespace).cacheStrategy();
    }

    /**
     * 查一个命名空间的策略属性。
     *
     * @param namespace 命名空间
     * @return 策略属性
     */
    public CacheStrategyProperty propertyOf(String namespace) {
        return this.cacheStrategyCache.get(namespace, () -> this.dataSource.propertyOf(namespace));
    }


    /**
     * 必要情况下，注册缓存侧录到中央缓存
     */
    public void registerIfAbsent(CacheStrategyProperty property) {
        this.dataSource.registerIfAbsent(property);
    }


}