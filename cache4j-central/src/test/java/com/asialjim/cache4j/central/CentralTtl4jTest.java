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

package com.asialjim.cache4j.central;

import com.asialjim.cache4j.strategy.CacheStrategy;
import com.asialjim.cache4j.strategy.CacheStrategyProperty;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 中央副本的存活时长。正副本与负副本用不同 TTL、
 * 空值代表「确认不存在」而它随时可能变成存在——这两条错了都是用户可见的问题。
 */
class CentralTtl4jTest {

    private static CacheStrategyProperty base() {
        CacheStrategyProperty p = new CacheStrategyProperty();
        p.setNamespace("t");
        p.setCentralTtl(7_200L);          // 2 小时
        p.setCentralNullTtl(300L);        // 5 分钟
        p.setCentralTtlJitter(0.0);
        return p;
    }

    @Test
    @DisplayName("正副本 TTL 取 centralTtl")
    void positiveTtlUsesCentralTtl() {
        assertEquals(7_200L, CentralTtl4j.ttlSeconds("value", base().cacheStrategy()));
    }

    @Test
    @DisplayName("负副本 TTL 取 centralNullTtl，显著短于正副本")
    void negativeTtlUsesCentralNullTtl() {
        CacheStrategy strategy = base().cacheStrategy();
        long negative = CentralTtl4j.ttlSeconds(null, strategy);

        assertEquals(300L, negative);
        assertTrue(negative * 4 < CentralTtl4j.ttlSeconds("value", strategy),
                "空值 TTL 必须远短于正副本：新注册的用户等不起一小时");
    }

    @Test
    @DisplayName("TTL <= 0 表示不设过期")
    void nonPositiveTtlMeansNoExpiry() {
        CacheStrategyProperty p = base();
        p.setCentralTtl(0L);
        assertEquals(CentralTtl4j.NO_EXPIRY, CentralTtl4j.ttlSeconds("value", p.cacheStrategy()));
    }

    @Test
    @DisplayName("抖动只往长了偏，且不超过配置上限")
    void jitterOnlyExtends() {
        CacheStrategyProperty p = base();
        p.setCentralTtlJitter(0.10);
        CacheStrategy strategy = p.cacheStrategy();

        long min = Long.MAX_VALUE;
        long max = Long.MIN_VALUE;
        for (int i = 0; i < 500; i++) {
            long ttl = CentralTtl4j.ttlSeconds("value", strategy);
            min = Math.min(min, ttl);
            max = Math.max(max, ttl);
        }
        assertTrue(min >= 7_200L, "抖动不得缩短 TTL，实测下界=" + min);
        assertTrue(max <= 7_920L, "抖动上限应为 +10%，实测上界=" + max);
        assertNotEquals(min, max, "抖动应实际生效");
    }

    @Test
    @DisplayName("抖动比例为 0 时 TTL 恒定")
    void zeroJitterIsStable() {
        CacheStrategy strategy = base().cacheStrategy();
        long first = CentralTtl4j.ttlSeconds("value", strategy);
        long second = CentralTtl4j.ttlSeconds("value", strategy);
        assertEquals(first, second);
    }

    @Test
    @DisplayName("negative 判定与 value == null 一致")
    void negativeFlagFollowsNull() {
        assertTrue(CentralTtl4j.negative(null));
        assertEquals(false, CentralTtl4j.negative("v"));
    }
}
