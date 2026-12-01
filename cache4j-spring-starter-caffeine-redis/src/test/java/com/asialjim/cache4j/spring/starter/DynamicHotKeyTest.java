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
import com.asialjim.cache4j.Lookup;
import com.asialjim.cache4j.central.UnUsableCentralHotKeyDetector4j;
import com.asialjim.cache4j.central.UnUsableCentralKeyVersionDetector4j;
import com.asialjim.cache4j.local.caffeine.CaffeineDynamicLocalCache4j;
import com.asialjim.cache4j.strategy.CacheStrategy;
import com.asialjim.cache4j.strategy.CacheStrategyProperty;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * DYNAMIC 策略的准入判定：只有热点才进本地，且<b>本地副本只由读路径回填</b>。
 *
 * <p>这是整套设计里最核心的业务价值所在——把热点流量挡在中央缓存之前。
 * 判定失准的表现是"命中率莫名偏低"，不会报错。</p>
 */
class DynamicHotKeyTest {

    /** 窗口 10 秒、阈值 5 QPS → 窗口内 50 次读升热。 */
    private static CacheStrategy strategy() {
        CacheStrategyProperty p = new CacheStrategyProperty();
        p.setNamespace("hot");
        p.setLocalStrategy("DYNAMIC");
        p.setLocalMaxSize(64L);
        p.setLocalTtl(60L);
        p.setCentralNullTtl(300L);
        p.setLocalNullTtlDivisor(4);
        p.setVersionCheckInterval(30L);
        p.setVersionJitter(0L);
        p.setVersionRetryBackoff(10L);
        p.setHotThresholdQps(5L);
        p.setCoolQps(1L);
        p.setHotWindow(10L);
        p.setHotWindowSlices(10);
        p.setMaxHotKeys(16);
        p.setHotSyncInterval(5L);
        p.setHotCooldown(10L);
        p.setCoordination("LOCAL");
        p.setCandidateCapacity(16);
        p.setSketchWidthBits(14);
        p.setSketchDepth(4);
        return p.cacheStrategy();
    }

    private static Cache4jKey key(String k) {
        return new Cache4jKey("hot", k, () -> 1L);
    }

    private static CaffeineDynamicLocalCache4j<String> cache() {
        return new CaffeineDynamicLocalCache4j<>(
                strategy(),
                new UnUsableCentralKeyVersionDetector4j(),
                new UnUsableCentralHotKeyDetector4j());
    }

    @Test
    @DisplayName("冷 key 不命中，也不回填")
    void coldKeyIsMissAndNotStored() {
        CacheStrategy strategy = strategy();
        CaffeineDynamicLocalCache4j<String> cache = cache();

        assertTrue(cache.lookup(key("cold"), strategy).isMiss(), "冷 key 不该有本地副本");

        assertEquals("v", cache.get(key("cold"), () -> "v", strategy).optional().orElse(null), "get 应回源");
        assertTrue(cache.lookup(key("cold"), strategy).isMiss(),
                "冷 key 即使 get 过也不该回填——回填是热点的特权");
    }

    @Test
    @DisplayName("读够次数后升热，升热那次读就回填")
    void hotKeyIsAdmittedAndBackfilled() {
        CacheStrategy strategy = strategy();
        CaffeineDynamicLocalCache4j<String> cache = cache();

        int reads = 0;
        while (!cache.hot("t", strategy) && reads < 500) {
            cache.access("t", strategy);
            reads++;
        }
        assertTrue(cache.hot("t", strategy), "读够次数后应升热，实际读了 " + reads + " 次");
        assertTrue(reads >= 50, "升热门槛约等于 阈值 × 窗口秒数 = 50，实测 " + reads);

        assertEquals("v", cache.get(key("t"), () -> "v", strategy).optional().orElse(null));
        Lookup<String> lookup = cache.lookup(key("t"), strategy);
        assertTrue(lookup.isHit(), "热 key 的读路径应回填本地");
        assertEquals("v", lookup.optional().orElse(null));
    }

    @Test
    @DisplayName("热 key 的写路径不落本地（写不记频次、也不产生副本）")
    void putDoesNotStoreLocally() {
        CacheStrategy strategy = strategy();
        CaffeineDynamicLocalCache4j<String> cache = cache();

        // 先让它热起来
        for (int i = 0; i < 60; i++) {
            cache.access("w", strategy);
        }
        assertTrue(cache.hot("w", strategy));

        cache.put(key("w"), "v", strategy);
        assertTrue(cache.lookup(key("w"), strategy).isMiss(),
                "DYNAMIC 下 put 是空实现：写不落本地，需要 read-your-write 请用 STATIC");
    }

    @Test
    @DisplayName("频繁写不会把 key 变成热 key")
    void writesDoNotPromote() {
        CacheStrategy strategy = strategy();
        CaffeineDynamicLocalCache4j<String> cache = cache();

        for (int i = 0; i < 100; i++) {
            cache.put(key("x"), "v" + i, strategy);
        }
        assertFalse(cache.hot("x", strategy),
                "只有读才有资格记录访问频次；写无论多少次都不该升热");
    }

    @Test
    @DisplayName("hot() 查询不刷新 LRU 顺序")
    void hotQueryDoesNotAffectEviction() {
        CacheStrategy strategy = strategy();
        CaffeineDynamicLocalCache4j<String> cache = cache();

        // 反复查询同一个 key 的热度，不应让它"变成"热的
        for (int i = 0; i < 200; i++) {
            cache.hot("probe", strategy);
        }
        assertFalse(cache.hot("probe", strategy),
                "观测不该改变状态：hot() 用 peek 而非 contains");
    }

    @Test
    @DisplayName("evict 移除副本")
    void evictRemovesCopy() {
        CacheStrategy strategy = strategy();
        CaffeineDynamicLocalCache4j<String> cache = cache();

        for (int i = 0; i < 60; i++) {
            cache.access("e", strategy);
        }
        cache.get(key("e"), () -> "v", strategy);
        assertTrue(cache.lookup(key("e"), strategy).isHit());

        cache.evict(key("e"), strategy);
        assertTrue(cache.lookup(key("e"), strategy).isMiss());
    }

    @Test
    @DisplayName("clear 清空全部副本")
    void clearRemovesAll() {
        CacheStrategy strategy = strategy();
        CaffeineDynamicLocalCache4j<String> cache = cache();

        for (String k : new String[]{"a", "b"}) {
            for (int i = 0; i < 60; i++) {
                cache.access(k, strategy);
            }
            cache.get(key(k), () -> "v", strategy);
        }
        assertTrue(cache.lookup(key("a"), strategy).isHit());

        cache.clear(strategy);
        assertTrue(cache.lookup(key("a"), strategy).isMiss());
        assertTrue(cache.lookup(key("b"), strategy).isMiss());
    }
}
