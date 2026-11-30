/*
 * Copyright 2014-2026 <a href="mailto:asialjim@qq.com">Asial Jim</a>
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package com.asialjim.cache4j.spring.starter;

import com.asialjim.cache4j.Cache4jHotKeyDetector;
import com.asialjim.cache4j.Cache4jKey;
import com.asialjim.cache4j.Cache4jKeyVersionDetector;
import com.asialjim.cache4j.Lookup;
import com.asialjim.cache4j.central.UnUsableCentralHotKeyDetector4j;
import com.asialjim.cache4j.central.UnUsableCentralKeyVersionDetector4j;
import com.asialjim.cache4j.level.DynamicLocalCache4j;
import com.asialjim.cache4j.level.StaticLocalCache4j;
import com.asialjim.cache4j.local.caffeine.CaffeineDynamicLocalCache4j;
import com.asialjim.cache4j.local.caffeine.CaffeineStaticLocalCache4j;
import com.asialjim.cache4j.strategy.CacheStrategy;
import com.asialjim.cache4j.strategy.CacheStrategyProperty;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * starter 的核心职责：把本地缓存从「默认内存实现」换成 Caffeine。
 *
 * <p>这里不启动 Spring 容器，直接调用配置类的 {@code @Bean} 方法验证装配结果——
 * 容器能不能起来是 Spring 的事，这里要钉的是"装进去的确实是 Caffeine"。</p>
 *
 * <p>之所以不连真实 Redis：本机仓库里没有 spring-test，也没有 Jedis / Lettuce，
 * 真实连接层面的集成测试跑不起来。中央侧语义由 {@code cache4j-spring-redis} 的测试覆盖。</p>
 */
class CaffeineRedisStarterTest {

    private static CacheStrategy strategy(String localStrategy) {
        CacheStrategyProperty p = new CacheStrategyProperty();
        p.setNamespace("demo");
        p.setLocalStrategy(localStrategy);
        p.setLocalMaxSize(64L);
        p.setLocalTtl(60L);
        p.setCentralNullTtl(300L);
        p.setLocalNullTtlDivisor(4);
        // 对账节奏：CacheStrategy.reconcileTimeIntervalMillis 直接对 Supplier 取值，
        // 不设会 NPE（真实缺陷，见测试报告），所以这里必须补齐
        p.setVersionCheckInterval(30L);
        p.setVersionJitter(0L);
        p.setVersionRetryBackoff(10L);
        return p.cacheStrategy();
    }

    private static Cache4jKey key(String k) {
        return new Cache4jKey("demo", k, () -> 1L);
    }

    private final Cache4jCaffeineRedisStarterConfiguration configuration =
            new Cache4jCaffeineRedisStarterConfiguration();

    private final Cache4jKeyVersionDetector versionDetector = new UnUsableCentralKeyVersionDetector4j();
    private final Cache4jHotKeyDetector hotKeyDetector = new UnUsableCentralHotKeyDetector4j();

    @Test
    @DisplayName("容器里没有探测器时用占位实现，装配不失败")
    void missingDetectorsFallBackToPlaceholder() {
        StaticLocalCache4j.Provider provider = configuration.staticLocalCacheProvider(SingleBeanProvider.empty());
        assertNotNull(provider.provide(strategy("STATIC")),
                "没有中央探测器是合法部署形态，装配不能因此失败");
    }

    @Test
    @DisplayName("静态 Provider 产出 Caffeine 实现")
    void staticProviderUsesCaffeine() {
        StaticLocalCache4j.Provider provider = configuration.staticLocalCacheProvider(
                SingleBeanProvider.of(versionDetector));
        StaticLocalCache4j<String> cache = provider.provide(strategy("STATIC"));

        assertNotNull(cache);
        assertInstanceOf(CaffeineStaticLocalCache4j.class, cache,
                "starter 的意义就是把本地缓存换成 Caffeine；装进去的是内存实现等于没起作用");
    }

    @Test
    @DisplayName("动态 Provider 产出 Caffeine 实现")
    void dynamicProviderUsesCaffeine() {
        DynamicLocalCache4j.Provider provider = configuration.dynamicLocalCacheProvider(
                SingleBeanProvider.of(versionDetector), SingleBeanProvider.of(hotKeyDetector));
        DynamicLocalCache4j<String> cache = provider.provide(strategy("DYNAMIC"));

        assertNotNull(cache);
        assertInstanceOf(CaffeineDynamicLocalCache4j.class, cache);
    }

    @Test
    @DisplayName("Caffeine 静态缓存可完成读写与删除")
    void staticCacheWorks() {
        CacheStrategy strategy = strategy("STATIC");
        StaticLocalCache4j<String> cache = configuration
                .staticLocalCacheProvider(SingleBeanProvider.of(versionDetector))
                .provide(strategy);

        cache.put(key("a"), "va", strategy);
        Lookup<String> lookup = cache.lookup(key("a"), strategy);
        assertTrue(lookup.isHit(), "写入后应能读到");
        assertEquals("va", lookup.optional().orElse(null));

        cache.evict(key("a"), strategy);
        assertTrue(cache.lookup(key("a"), strategy).isMiss(), "evict 后应读不到");
    }

    @Test
    @DisplayName("Caffeine 动态缓存：冷 key 不命中")
    void dynamicCacheMissesForColdKey() {
        CacheStrategy strategy = strategy("DYNAMIC");
        DynamicLocalCache4j<String> cache = configuration
                .dynamicLocalCacheProvider(
                        SingleBeanProvider.of(versionDetector), SingleBeanProvider.of(hotKeyDetector))
                .provide(strategy);

        assertTrue(cache.lookup(key("cold"), strategy).isMiss(),
                "DYNAMIC 下冷 key 不该有本地副本");
    }

    @Test
    @DisplayName("Caffeine 静态缓存支持 clear")
    void staticCacheSupportsClear() {
        CacheStrategy strategy = strategy("STATIC");
        StaticLocalCache4j<String> cache = configuration
                .staticLocalCacheProvider(SingleBeanProvider.of(versionDetector))
                .provide(strategy);

        cache.put(key("a"), "va", strategy);
        cache.put(key("b"), "vb", strategy);
        cache.clear(strategy);

        assertTrue(cache.lookup(key("a"), strategy).isMiss());
        assertTrue(cache.lookup(key("b"), strategy).isMiss());
    }
}
