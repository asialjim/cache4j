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

package com.asialjim.cache4j.strategy;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 本地副本存活时长的计算。这是"缓存到底有没有生效"的根，算错了不会报错，只表现为命中率异常。
 */
class CacheStrategyTest {

    private static CacheStrategyProperty base() {
        CacheStrategyProperty p = new CacheStrategyProperty();
        p.setNamespace("test");
        p.setLocalStrategy("STATIC");
        p.setLocalTtl(120L);
        p.setCentralNullTtl(300L);
        p.setLocalNullTtlDivisor(4);
        p.setCentralTtlJitter(0.0);
        return p;
    }

    @Test
    @DisplayName("正副本存活时长 = localTtl（秒）× 1000")
    void positiveTtlIsSecondsConvertedToMillis() {
        CacheStrategy strategy = base().cacheStrategy();
        assertEquals(120_000L, strategy.localTtlMillis(),
                "localTtl 是秒，换成毫秒必须是 120000；若得到 120 说明单位错位");
    }

    @Test
    @DisplayName("负副本存活时长 = min(localTtl, centralNullTtl / divisor)")
    void negativeTtlIsCappedByPositiveTtl() {
        CacheStrategy strategy = base().cacheStrategy();
        // 300 / 4 = 75 秒 < 120 秒 → 取 75 秒
        assertEquals(75_000L, strategy.localNullTtlMillis());
    }

    @Test
    @DisplayName("中央空值 TTL 很长时，负副本仍不得超过正副本")
    void negativeTtlNeverOutlivesPositiveTtl() {
        CacheStrategyProperty p = base();
        p.setCentralNullTtl(3_600L);        // 1 小时
        p.setLocalNullTtlDivisor(1);        // 不衰减
        CacheStrategy strategy = p.cacheStrategy();

        // 3600 秒 > 120 秒，必须被 localTtl 压住
        assertEquals(120_000L, strategy.localNullTtlMillis(),
                "负副本比正副本活得更久会让'不存在'的结论远超数据保鲜期");
    }

    @Test
    @DisplayName("localTtl <= 0 表示不设过期")
    void nonPositiveLocalTtlMeansNoExpiry() {
        CacheStrategyProperty p = base();
        p.setLocalTtl(0L);
        assertEquals(Long.MAX_VALUE, p.cacheStrategy().localTtlMillis(),
                "未配置 TTL 时应由容量淘汰兜底，而不是立刻过期");
    }

    @Test
    @DisplayName("centralNullTtl <= 0 表示不留负副本")
    void nonPositiveCentralNullTtlMeansNoNegativeCopy() {
        CacheStrategyProperty p = base();
        p.setCentralNullTtl(0L);
        assertEquals(0L, p.cacheStrategy().localNullTtlMillis(),
                "中央不缓存空值时，本地也不该留负副本");
    }

    @Test
    @DisplayName("expireAt 对正副本/负副本分别使用各自的时长")
    void expireAtUsesMatchingDuration() {
        CacheStrategy strategy = base().cacheStrategy();
        long before = System.currentTimeMillis();

        long positive = strategy.expireAt("value");
        long negative = strategy.expireAt(null);

        assertTrue(positive >= before + 120_000L, "正副本过期时刻应约为 now + 120s");
        assertTrue(negative >= before + 75_000L, "负副本过期时刻应约为 now + 75s");
        assertTrue(negative < positive, "负副本必须比正副本更早过期");
    }

    @Test
    @DisplayName("不设过期时 expireAt 返回 MAX_VALUE")
    void expireAtReturnsMaxWhenNoExpiry() {
        CacheStrategyProperty p = base();
        p.setLocalTtl(-1L);
        assertEquals(Long.MAX_VALUE, p.cacheStrategy().expireAt("value"));
    }

    @Test
    @DisplayName("nullable 由 centralNullTtl > 0 派生")
    void nullableFollowsCentralNullTtl() {
        assertTrue(CacheStrategy.nullable(base().cacheStrategy()));

        CacheStrategyProperty p = base();
        p.setCentralNullTtl(0L);
        assertFalse(CacheStrategy.nullable(p.cacheStrategy()));
    }

    @Test
    @DisplayName("对账间隔带抖动，且只往长了偏")
    void reconcileIntervalJittersOnlyUpwards() {
        CacheStrategyProperty p = base();
        p.setVersionCheckInterval(30L);
        p.setVersionJitter(5L);
        CacheStrategy strategy = p.cacheStrategy();

        long min = Long.MAX_VALUE;
        long max = Long.MIN_VALUE;
        for (int i = 0; i < 500; i++) {
            long interval = strategy.reconcileTimeIntervalMillis();
            min = Math.min(min, interval);
            max = Math.max(max, interval);
        }
        assertTrue(min >= 30_000L, "实际间隔不得短于配置值，实测下界=" + min);
        assertTrue(max <= 35_000L, "实际间隔不得超过配置值 + 抖动，实测上界=" + max);
        assertNotEquals(min, max, "抖动应当实际生效，而不是恒定值");
    }

    @Test
    @DisplayName("退避时长有下限 1 秒")
    void retryBackoffHasFloor() {
        CacheStrategyProperty p = base();
        p.setVersionRetryBackoff(0L);
        assertEquals(1_000L, p.cacheStrategy().reconcileRetryBackoffMillis());
    }
}
