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

import com.asialjim.cache4j.Cache4jKey;
import com.asialjim.cache4j.Cache4jKeyVersion;
import com.asialjim.cache4j.Cache4jKeyVersionDetector;
import com.asialjim.cache4j.Lookup;
import com.asialjim.cache4j.central.UnUsableCentralHotKeyDetector4j;
import com.asialjim.cache4j.local.caffeine.CaffeineStaticLocalCache4j;
import com.asialjim.cache4j.strategy.CacheStrategy;
import com.asialjim.cache4j.strategy.CacheStrategyProperty;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 版本对账：中央某个 key 变了之后，本地副本必须在下一个对账周期内失效。
 *
 * <p>这是跨节点一致性的唯一保障——没有它，A 节点改了数据，B 节点会一直用旧副本。
 * 对账间隔默认 30 秒，这里配成 1 秒以便观察。</p>
 */
class ReconcileTest {

    /** 可人为改变返回值的版本探测器。 */
    static final class StubDetector implements Cache4jKeyVersionDetector {
        private final Map<String, Long> versions = new ConcurrentHashMap<>();

        void version(String key, long version) {
            versions.put(key, version);
        }

        void remove(@SuppressWarnings("SameParameterValue") String key) {
            versions.remove(key);
        }

        long current(String key) {
            return versions.getOrDefault(key, 0L);
        }

        @Override
        public Cache4jKeyVersion keyVersion(String key, CacheStrategy strategy) {
            return Cache4jKeyVersion.defaultValueOf(key, () -> versions.get(key));
        }

        @Override
        public Map<String, Long> partitionVersion(Set<String> keys, CacheStrategy strategy) {
            Map<String, Long> result = new HashMap<>();
            for (String key : keys) {
                Long version = versions.get(key);
                if (version != null) {
                    result.put(key, version);
                }
                // 中央没有的 key 不放进结果：上层据此清掉本地副本
            }
            return result;
        }
    }

    private static CacheStrategy strategy() {
        CacheStrategyProperty p = new CacheStrategyProperty();
        p.setNamespace("rec");
        p.setLocalStrategy("STATIC");
        p.setLocalMaxSize(128L);
        p.setLocalTtl(600L);
        p.setCentralNullTtl(300L);
        p.setLocalNullTtlDivisor(4);
        // 对账周期压到 1 秒，便于在测试里观察
        p.setVersionCheckInterval(1L);
        p.setVersionJitter(0L);
        p.setVersionRetryBackoff(1L);
        p.setReconcileBatchSize(64);
        p.setReconcilePartitions(4);
        // 热 key 参数：让 DYNAMIC 在几十次读内就能升热
        p.setHotThresholdQps(2L);
        p.setCoolQps(1L);
        p.setHotWindow(5L);
        p.setHotWindowSlices(5);
        p.setMaxHotKeys(16);
        p.setHotSyncInterval(5L);
        p.setHotCooldown(5L);
        p.setCoordination("LOCAL");
        p.setCandidateCapacity(16);
        p.setSketchWidthBits(14);
        p.setSketchDepth(4);
        return p.cacheStrategy();
    }

    @Test
    @DisplayName("中央版本变化后，本地副本在下一个对账周期失效")
    void staleCopyIsEvictedAfterReconcile() throws Exception {
        CacheStrategy strategy = strategy();
        StubDetector detector = new StubDetector();
        detector.version("k", 1L);

        CaffeineStaticLocalCache4j<String> cache = new CaffeineStaticLocalCache4j<>(strategy, detector);
        // 本地 key 的版本随探测器变化——这正是生产路径的行为：
        // Cache4jImpl 每次构造 key 都会调 keyVersion 拿最新版本。
        Cache4jKey cacheKey = new Cache4jKey("rec", "k", () -> detector.current("k"));

        cache.put(cacheKey, "v", strategy);
        assertTrue(cache.lookup(cacheKey, strategy).isHit(), "刚写入应命中");

        // 首次查询只设点，不做对账
        assertTrue(cache.lookup(cacheKey, strategy).isHit(), "首次只设点，副本仍有效");

        // 中央版本变了
        detector.version("k", 2L);

        // 等过一个对账周期。注意：对账由 keyVersion 触发（写入路径会调它），
        // 纯 lookup 只读版本表、不会主动发起对账。
        Thread.sleep(1_200L);
        cache.keyVersion("k", strategy);
        Lookup<String> afterReconcile = cache.lookup(cacheKey, strategy);

        assertTrue(afterReconcile.isMiss(),
                "中央版本已变，本地副本必须失效；仍命中说明对账没生效");
    }

    @Test
    @DisplayName("中央删除 key 后，本地副本被清掉")
    void deletedKeyEvictsLocalCopy() throws Exception {
        CacheStrategy strategy = strategy();
        StubDetector detector = new StubDetector();
        detector.version("gone", 1L);

        CaffeineStaticLocalCache4j<String> cache = new CaffeineStaticLocalCache4j<>(strategy, detector);
        Cache4jKey cacheKey = new Cache4jKey("rec", "gone", () -> detector.current("gone"));

        cache.put(cacheKey, "v", strategy);
        cache.lookup(cacheKey, strategy);        // 首次设点

        // 中央把它删了：partitionVersion 里不再有这个 key
        detector.version("gone", 0L);
        detector.remove("gone");

        Thread.sleep(1_200L);
        cache.keyVersion("gone", strategy);
        assertTrue(cache.lookup(cacheKey, strategy).isMiss(),
                "中央缺字段即已删除，本地副本应被清掉");
    }

    @Test
    @DisplayName("版本未变时副本保持命中")
    void freshCopySurvivesReconcile() throws Exception {
        CacheStrategy strategy = strategy();
        StubDetector detector = new StubDetector();
        detector.version("stable", 1L);

        CaffeineStaticLocalCache4j<String> cache = new CaffeineStaticLocalCache4j<>(strategy, detector);
        Cache4jKey cacheKey = new Cache4jKey("rec", "stable", () -> detector.current("stable"));

        cache.put(cacheKey, "v", strategy);
        cache.lookup(cacheKey, strategy);

        Thread.sleep(1_200L);
        cache.keyVersion("stable", strategy);
        assertTrue(cache.lookup(cacheKey, strategy).isHit(),
                "版本没变就不该误杀副本，否则缓存等于每周期清空一次");
    }

    @Test
    @DisplayName("evict 后版本表与副本一起清")
    void evictClearsBoth() {
        CacheStrategy strategy = strategy();
        StubDetector detector = new StubDetector();
        detector.version("e", 1L);

        CaffeineStaticLocalCache4j<String> cache = new CaffeineStaticLocalCache4j<>(strategy, detector);
        Cache4jKey cacheKey = new Cache4jKey("rec", "e", () -> detector.current("e"));

        cache.put(cacheKey, "v", strategy);
        assertTrue(cache.lookup(cacheKey, strategy).isHit());

        cache.evict(cacheKey, strategy);
        assertTrue(cache.lookup(cacheKey, strategy).isMiss());
    }

    @Test
    @DisplayName("DYNAMIC 策略同样参与对账")
    void dynamicAlsoReconciles() throws Exception {
        CacheStrategy strategy = strategy();
        StubDetector detector = new StubDetector();
        detector.version("d", 1L);

        com.asialjim.cache4j.local.caffeine.CaffeineDynamicLocalCache4j<String> cache =
                new com.asialjim.cache4j.local.caffeine.CaffeineDynamicLocalCache4j<>(
                        strategy, detector, new UnUsableCentralHotKeyDetector4j());
        Cache4jKey cacheKey = new Cache4jKey("rec", "d", () -> detector.current("d"));

        // 先让它热起来
        for (int i = 0; i < 200; i++) {
            cache.access("d", strategy);
        }
        cache.get(cacheKey, () -> "v", strategy);
        assertTrue(cache.lookup(cacheKey, strategy).isHit());
        cache.lookup(cacheKey, strategy);        // 首次设点

        detector.version("d", 2L);
        Thread.sleep(1_200L);
        cache.keyVersion("d", strategy);

        assertFalse(cache.lookup(cacheKey, strategy).isHit(),
                "DYNAMIC 的副本同样要参与版本对账");
    }
}
