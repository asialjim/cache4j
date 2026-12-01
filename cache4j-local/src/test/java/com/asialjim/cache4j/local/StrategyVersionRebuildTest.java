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

import com.asialjim.cache4j.Cache4jKey;
import com.asialjim.cache4j.Cache4jKeyVersion;
import com.asialjim.cache4j.Cache4jKeyVersionDetector;
import com.asialjim.cache4j.strategy.CacheStrategy;
import com.asialjim.cache4j.strategy.CacheStrategyProperty;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 策略版本变化时，本地存储必须重建。
 *
 * <p>容量与 TTL 在容器创建时就定死了，改配置只能靠换容器。判据是
 * {@code CacheStrategy.version()}——运维每改一次策略就得把它加一。</p>
 */
class StrategyVersionRebuildTest {

    @Test
    @DisplayName("version 变了：本地副本全部作废，读取回到未命中")
    void versionChangeDropsAllLocalCopies() {
        StubDetector detector = new StubDetector();
        DefaultStaticLocalCache4j<String> cache =
                new DefaultStaticLocalCache4j<>(strategy(1, 1_000L), detector);

        Cache4jKey key = key("k");
        cache.putWithRevision(key, "v", 1L, strategy(1, 1_000L));
        assertTrue(cache.lookup(key, strategy(1, 1_000L)).isHit(), "前置条件：写完应该能读到");

        // 运维把版本从 1 改成 2（容量也变了）
        CacheStrategy after = strategy(2, 2_000L);
        assertTrue(cache.lookup(key, after).isMiss(),
                "version 变了必须重建存储，旧副本不该再命中");
    }

    @Test
    @DisplayName("version 没变：即使其它字段不同也复用存储，副本保留")
    void sameVersionKeepsStorage() {
        StubDetector detector = new StubDetector();
        CacheStrategy v1 = strategy(1, 1_000L);
        DefaultStaticLocalCache4j<String> cache = new DefaultStaticLocalCache4j<>(v1, detector);

        Cache4jKey key = key("k");
        cache.putWithRevision(key, "v", 1L, v1);

        // 同版本号，但容量写成不同的值——按约定这不构成"策略变更"
        CacheStrategy sameVersion = strategy(1, 9_999L);
        assertTrue(cache.lookup(key, sameVersion).isHit(),
                "version 没变就不该重建，否则每次读都会清空缓存");
    }

    private static CacheStrategy strategy(int version, long maxSize) {
        CacheStrategyProperty p = new CacheStrategyProperty();
        p.setNamespace("rebuild");
        p.setLocalStrategy("STATIC");
        p.setVersion(version);
        p.setLocalMaxSize(maxSize);
        p.setLocalTtl(120L);
        p.setCentralTtl(600L);
        return p.cacheStrategy();
    }

    private static Cache4jKey key(String k) {
        return new Cache4jKey("rebuild", k, () -> 1L);
    }

    /**
     * 不提供中央版本：本用例只验证本地存储的重建。
     */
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
