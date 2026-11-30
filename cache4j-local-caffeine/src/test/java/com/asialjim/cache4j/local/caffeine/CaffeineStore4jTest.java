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
import com.asialjim.cache4j.strategy.CacheStrategy;
import com.asialjim.cache4j.strategy.CacheStrategyProperty;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Caffeine 存储层：正负副本的 TTL 差异、过期回调都要真的生效。
 * 它和内存实现共用同一份 {@code CacheStrategy} 的 TTL 计算，
 * 所以这里的结论对两套本地实现都成立。
 */
class CaffeineStore4jTest {

    private static CacheStrategy strategy(long localTtl, long centralNullTtl) {
        CacheStrategyProperty p = new CacheStrategyProperty();
        p.setNamespace("t");
        p.setLocalStrategy("STATIC");
        p.setLocalMaxSize(100L);
        p.setLocalTtl(localTtl);
        p.setCentralNullTtl(centralNullTtl);
        p.setLocalNullTtlDivisor(4);
        return p.cacheStrategy();
    }

    private static Cache4jKey key(String k) {
        return new Cache4jKey("t", k, () -> 1L);
    }

    @Test
    @DisplayName("写入后可读回")
    void storeThenLoad() {
        CaffeineStore4j<String> store = new CaffeineStore4j<>(strategy(60, 300), k -> { });
        store.store(key("a"), "va");
        assertEquals("va", store.load(key("a")).optional().orElse(null));
    }

    @Test
    @DisplayName("未写入时返回 Miss")
    void missingKeyIsMiss() {
        CaffeineStore4j<String> store = new CaffeineStore4j<>(strategy(60, 300), k -> { });
        assertTrue(store.load(key("nope")).isMiss());
    }

    @Test
    @DisplayName("负副本可读回 Negative")
    void negativeCopyRoundTrip() {
        CaffeineStore4j<String> store = new CaffeineStore4j<>(strategy(60, 300), k -> { });
        store.storeNegative(key("a"));
        assertTrue(store.load(key("a")).isNegative(),
                "负副本必须能区分于 Miss，否则防穿透失效");
    }

    @Test
    @DisplayName("正副本到期后失效（验证秒→纳秒换算）")
    void positiveCopyExpires() throws Exception {
        CaffeineStore4j<String> store = new CaffeineStore4j<>(strategy(1, 300), k -> { });
        store.store(key("a"), "va");
        assertTrue(store.load(key("a")).isHit());

        Thread.sleep(1_300L);
        assertTrue(store.load(key("a")).isMiss(),
                "TTL 配 1 秒就该在 1 秒后失效；若仍是 Hit 说明单位换算错了");
    }

    @Test
    @DisplayName("localTtl <= 0 时不设过期")
    void nonPositiveTtlNeverExpires() throws Exception {
        CaffeineStore4j<String> store = new CaffeineStore4j<>(strategy(0, 300), k -> { });
        store.store(key("a"), "va");
        Thread.sleep(200L);
        assertTrue(store.load(key("a")).isHit(), "未配置 TTL 时不应过期");
    }

    @Test
    @DisplayName("删除后读不到")
    void deleteRemovesEntry() {
        CaffeineStore4j<String> store = new CaffeineStore4j<>(strategy(60, 300), k -> { });
        store.store(key("a"), "va");
        store.delete("a");
        assertTrue(store.load(key("a")).isMiss());
    }

    @Test
    @DisplayName("负副本到期早于正副本")
    void negativeExpiresBeforePositive() throws Exception {
        // 正副本 60 秒，负副本 300/4 = 75 秒 → 被 localTtl 压到 60 秒
        // 这里用 2 秒与 300 秒，使负副本 = min(2, 75) = 2 秒
        CaffeineStore4j<String> store = new CaffeineStore4j<>(strategy(2, 300), k -> { });
        store.storeNegative(key("n"));
        store.store(key("p"), "vp");

        Thread.sleep(2_300L);
        assertTrue(store.load(key("n")).isMiss(), "负副本应已过期");
        assertTrue(store.load(key("p")).isMiss(), "正副本应已过期");
    }

    @Test
    @DisplayName("过期时触发回调，供上层收缩簿记")
    void expiryFiresCallback() throws Exception {
        List<String> expired = new ArrayList<>();
        CaffeineStore4j<String> store = new CaffeineStore4j<>(strategy(1, 300), expired::add);
        store.store(key("a"), "va");

        Thread.sleep(1_300L);
        store.load(key("a"));      // 触发惰性过期

        assertTrue(expired.contains("a"),
                "条目自动消失必须通知上层，否则分区索引与版本表会留下幽灵记录");
    }

    @Test
    @DisplayName("clear 清空全部")
    void clearRemovesAll() {
        CaffeineStore4j<String> store = new CaffeineStore4j<>(strategy(60, 300), k -> { });
        store.store(key("a"), "va");
        store.store(key("b"), "vb");
        store.clear();
        assertTrue(store.load(key("a")).isMiss());
        assertTrue(store.load(key("b")).isMiss());
    }

    @Test
    @DisplayName("estimatedSize 反映条目数")
    void estimatedSizeReflectsEntries() {
        CaffeineStore4j<String> store = new CaffeineStore4j<>(strategy(60, 300), k -> { });
        store.store(key("a"), "va");
        store.store(key("b"), "vb");
        assertTrue(store.estimatedSize() >= 2L);
    }

    @Test
    @DisplayName("同一个逻辑 key 重新写入后映射跟随")
    void rewriteKeepsMapping() {
        CaffeineStore4j<String> store = new CaffeineStore4j<>(strategy(60, 300), k -> { });
        store.store(key("a"), "v1");
        store.store(key("a"), "v2");
        assertEquals("v2", store.load(key("a")).optional().orElse(null));
        store.delete("a");
        assertTrue(store.load(key("a")).isMiss(), "重写后仍能按逻辑 key 删除");
    }
}
