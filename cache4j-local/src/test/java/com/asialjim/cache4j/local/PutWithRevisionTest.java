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

package com.asialjim.cache4j.local;

import com.asialjim.cache4j.Cache4jHotKeyDetector;
import com.asialjim.cache4j.Cache4jKey;
import com.asialjim.cache4j.Cache4jKeyVersion;
import com.asialjim.cache4j.Cache4jKeyVersionDetector;
import com.asialjim.cache4j.HotKeyStatus;
import com.asialjim.cache4j.Lookup;
import com.asialjim.cache4j.strategy.CacheStrategy;
import com.asialjim.cache4j.strategy.CacheStrategyProperty;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * {@code putWithRevision} 的策略差异验证。
 *
 * <p>写入路径拿到中央返回的版本之后，本地到底写什么完全由策略决定：
 * STATIC 写版本表和副本，DYNAMIC 先判热点，NONE 什么都不写。</p>
 */
class PutWithRevisionTest {

    private static final long REVISION = 42L;

    @Test
    @DisplayName("STATIC：版本表与副本都写，写完立刻能读到")
    void staticWritesVersionTableAndCopy() {
        CacheStrategy strategy = strategy("STATIC", "s1");
        DefaultStaticLocalCache4j<String> cache = new DefaultStaticLocalCache4j<>(strategy, new StubVersionDetector());
        Cache4jKey key = key("s1", "k");

        cache.putWithRevision(key, "v", REVISION, strategy);

        assertEquals(REVISION, cache.version("k", strategy),
                "版本表里应是中央返回的那个版本，而不是自己查出来的");
        Lookup<String> looked = cache.lookup(key, strategy);
        assertTrue(looked.isHit(), "STATIC 写完应立刻命中本地（read-your-write）");
        assertEquals("v", looked.optional().orElse(null));
    }

    @Test
    @DisplayName("STATIC：负副本也照样写，用于防穿透")
    void staticWritesNegativeCopy() {
        CacheStrategy strategy = strategy("STATIC", "s2");
        DefaultStaticLocalCache4j<String> cache = new DefaultStaticLocalCache4j<>(strategy, new StubVersionDetector());

        cache.putWithRevision(key("s2", "absent"), null, REVISION, strategy);

        Lookup<String> looked = cache.lookup(key("s2", "absent"), strategy);
        assertTrue(!looked.isMiss(), "负副本必须给出明确结论，而不是 Miss");
        assertTrue(looked.optional().isEmpty(), "负副本不携带值");
    }

    @Test
    @DisplayName("DYNAMIC：冷 key 写本地被跳过——写路径不产生读频次，没有升热依据")
    void dynamicColdKeySkipsLocalWrite() {
        CacheStrategy strategy = strategy("DYNAMIC", "d1");
        DefaultDynamicLocalCache4j<String> cache = new DefaultDynamicLocalCache4j<>(
                strategy, new StubVersionDetector(), new StubHotKeyDetector());

        cache.putWithRevision(key("d1", "cold"), "v", REVISION, strategy);

        assertTrue(cache.lookup(key("d1", "cold"), strategy).isMiss(),
                "冷 key 不该占本地空间");
    }

    @Test
    @DisplayName("DYNAMIC：已热的 key 才写版本表与副本")
    void dynamicHotKeyWritesLocal() {
        CacheStrategy strategy = strategy("DYNAMIC", "d2");
        DefaultDynamicLocalCache4j<String> cache = new DefaultDynamicLocalCache4j<>(
                strategy, new StubVersionDetector(), new StubHotKeyDetector());

        // 先把它读热：准入判定依赖读频次，这里直接推过阈值
        for (int i = 0; i < 200; i++) {
            cache.access("hot", strategy);
        }
        assertTrue(cache.hot("hot", strategy), "前置条件：这个 key 应已升热");

        cache.putWithRevision(key("d2", "hot"), "v", REVISION, strategy);

        assertEquals(REVISION, cache.version("hot", strategy), "热 key 要写版本表");
    }

    // ------------------------------------------------------------------ 装配

    private static CacheStrategy strategy(String localStrategy, String namespace) {
        return CacheStrategyProperty.builder()
                .namespace(namespace)
                .localStrategy(localStrategy)
                .localMaxSize(1_000L)
                .localTtl(120L)
                .hotThresholdQps(5L)
                .hotWindow(30L)
                .coolQps(1L)
                .maxHotKeys(1_000)
                .build()
                .cacheStrategy();
    }

    private static Cache4jKey key(String namespace, String k) {
        return new Cache4jKey(namespace, k, () -> REVISION);
    }

    /**
     * 不提供中央的版本探测器：本测试只验证写入路径，不需要真去查中央。
     */
    static final class StubVersionDetector implements Cache4jKeyVersionDetector {
        @Override
        public Cache4jKeyVersion keyVersion(String key, CacheStrategy strategy) {
            return Cache4jKeyVersion.defaultValueOf(key, () -> REVISION);
        }

        @Override
        public Map<String, Long> partitionVersion(java.util.Set<String> keys, CacheStrategy strategy) {
            return Map.of();
        }
    }

    /**
     * 不提供中央热度：DYNAMIC 的本地判定用不着它。
     */
    static final class StubHotKeyDetector implements Cache4jHotKeyDetector {
        @Override
        public HotKeyStatus status(String key, CacheStrategy strategy) {
            return null;
        }

        @Override
        public Map<String, HotKeyStatus> report(Map<String, Long> batch, CacheStrategy strategy) {
            return Map.of();
        }
    }
}
