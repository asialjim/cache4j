package com.asialjim.cache4j.strategy;

import lombok.extern.slf4j.Slf4j;

import java.util.function.Supplier;

/**
 * 缓存策略数据源
 */
public interface CacheStrategyDataSource {

    /**
     * 根据命名空间，查询缓存策略
     */
    CacheStrategy namespaceOf(String namespace);

    /**
     * 必要情况下，注册缓存侧录到中央缓存
     */
    void registerIfAbsent(CacheStrategyProperty property);

    //...   其他方法


    @Slf4j
    class Default implements CacheStrategyDataSource{
        public static final CacheStrategyDataSource INSTANCE = new Default();
        public static final Supplier<CacheStrategyDataSource> DATA_SOURCE_SUPPLIER = () -> INSTANCE;

        @Override
        public CacheStrategy namespaceOf(String namespace) {
            return CacheBlockTranslator.INSTANCE.translate(namespace).cacheStrategy();
        }

        @Override
        public void registerIfAbsent(CacheStrategyProperty property) {
            log.warn("[{}]-{}-{}","Cache4jSpring装配","缓存策略注册","未提供缓存策略仓库数据源");
        }

    }
}
