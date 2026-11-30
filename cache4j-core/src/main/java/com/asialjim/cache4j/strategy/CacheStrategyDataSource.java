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
    CacheStrategyProperty propertyOf(String namespace);

    /**
     * 查一个命名空间的策略。
     *
     * <p>默认由 {@link #propertyOf(String)} 推导。之所以把它降成 default，
     * 是因为真正该被缓存的、该落中央的是<b>属性</b>而不是 {@link CacheStrategy}——
     * 后者是字段全为 {@code Supplier} 的 record，跨进程还原不回来。</p>
     *
     * @param namespace 命名空间
     * @return 策略
     */
    default CacheStrategy namespaceOf(String namespace) {
        return propertyOf(namespace).cacheStrategy();
    }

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
        public CacheStrategyProperty propertyOf(String namespace) {
            return CacheBlockTranslator.INSTANCE.translate(namespace);
        }

        @Override
        public void registerIfAbsent(CacheStrategyProperty property) {
            log.warn("[{}]-{}-{}","Cache4jSpring装配","缓存策略注册","未提供缓存策略仓库数据源");
        }

    }
}
