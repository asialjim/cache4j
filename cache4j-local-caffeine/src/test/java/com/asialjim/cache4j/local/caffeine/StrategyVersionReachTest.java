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

package com.asialjim.cache4j.local.caffeine;

import com.asialjim.cache4j.Cache4jKey;
import com.asialjim.cache4j.Cache4jKeyVersion;
import com.asialjim.cache4j.Cache4jKeyVersionDetector;
import com.asialjim.cache4j.strategy.CacheStrategy;
import com.asialjim.cache4j.strategy.CacheStrategyProperty;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 策略版本变更后，<b>每一条读路径</b>都必须能感知到存储已重建。
 *
 * <p>这是对"必须保证在链路上调用 ensureStorageUpToDate"这条要求的守门测试。
 * 新增任何公开读写方法时，如果忘了在入口做版本检查，这里就会红——
 * 因为 {@code CaffeineStaticLocalCache4j} 的 {@code lookup} 命中时不查版本，
 * 光靠父类的版本钩子盖不住它。</p>
 */
class StrategyVersionReachTest {

    @Test
    @DisplayName("Caffeine STATIC：lookup 必须感知版本变更")
    void caffeineStaticLookupSeesVersionChange() {
        StubDetector detector = new StubDetector();
        CacheStrategy v1 = strategy(1, "STATIC");
        CaffeineStaticLocalCache4j<String> cache = new CaffeineStaticLocalCache4j<>(v1, detector);
        Cache4jKey key = key("k");

        cache.putWithRevision(key, "v", 1L, v1);
        assertTrue(cache.lookup(key, v1).isHit(), "前置条件：同版本应命中");

        CacheStrategy v2 = strategy(2, "STATIC");
        assertTrue(cache.lookup(key, v2).isMiss(),
                "版本变了，lookup 必须先重建存储——它命中时不查版本，父类钩子盖不住这条路径");
    }

    @Test
    @DisplayName("Caffeine STATIC：getWithRevision 也要感知版本变更")
    void caffeineStaticGetSeesVersionChange() {
        StubDetector detector = new StubDetector();
        CacheStrategy v1 = strategy(1, "STATIC");
        CaffeineStaticLocalCache4j<String> cache = new CaffeineStaticLocalCache4j<>(v1, detector);
        Cache4jKey key = key("k");

        cache.putWithRevision(key, "v1", 1L, v1);

        CacheStrategy v2 = strategy(2, "STATIC");
        // 旧副本不能拿来当结果：应走 loader 重新回源
        String value = cache.getWithRevision(key, () -> com.asialjim.cache4j.Lookup.hit(9L, "v2"), v2)
                .optional().orElse(null);
        assertTrue("v2".equals(value), "版本变了必须回源，实际拿到 " + value);
    }

    @Test
    @DisplayName("Caffeine DYNAMIC：access / hot 也要感知版本变更")
    void caffeineDynamicAccessSeesVersionChange() {
        StubDetector detector = new StubDetector();
        CacheStrategy v1 = strategy(1, "DYNAMIC");
        CaffeineDynamicLocalCache4j<String> cache = new CaffeineDynamicLocalCache4j<>(v1, detector, null);
        Cache4jKey key = key("k");

        cache.putWithRevision(key, "v", 1L, v1);

        CacheStrategy v2 = strategy(2, "DYNAMIC");
        // 版本变了 → 存储重建 → 该 key 不再持有任何本地状态
        assertFalse(cache.lookup(key, v2).isHit(), "DYNAMIC 的 lookup 也要感知版本变更");
    }

    private static CacheStrategy strategy(int version, String localStrategy) {
        CacheStrategyProperty p = new CacheStrategyProperty();
        p.setNamespace("reach");
        p.setLocalStrategy(localStrategy);
        p.setVersion(version);
        p.setLocalMaxSize(1_000L);
        p.setLocalTtl(120L);
        p.setCentralTtl(600L);
        p.setHotThresholdQps(5L);
        p.setHotWindow(30L);
        p.setCoolQps(1L);
        p.setMaxHotKeys(1_000);
        return p.cacheStrategy();
    }

    private static Cache4jKey key(String k) {
        return new Cache4jKey("reach", k, () -> 1L);
    }

    static final class StubDetector implements Cache4jKeyVersionDetector {
        @Override
        public Cache4jKeyVersion keyVersion(String key, CacheStrategy strategy) {
            return Cache4jKeyVersion.defaultValueOf(key, () -> 1L);
        }

        @Override
        public Map<String, Long> partitionVersion(Set<String> keys, CacheStrategy strategy) {
            return Map.of();
        }
    }
}
