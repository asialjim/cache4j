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
import com.asialjim.cache4j.central.redis.RedisClient4j;
import com.asialjim.cache4j.spring.SpringRedisCentralCache4j;
import com.asialjim.cache4j.spring.SpringRedisHotKeyDetector4j;
import com.asialjim.cache4j.spring.SpringRedisKeyVersionDetector4j;
import com.asialjim.cache4j.strategy.CacheStrategy;
import com.asialjim.cache4j.strategy.CacheStrategyProperty;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Redis 骨架的调用编排：验证 {@code AbstractRedis*4j} 如何把上层语义
 * 翻译成 {@link RedisClient4j} 的调用。
 *
 * <p>用一个内存假客户端，<b>只验证骨架的编排逻辑</b>——不涉及真实 Redis，
 * 也不验证 Lua 脚本本身。Lua 的正确性需要真实环境，见测试报告的说明。</p>
 */
class RedisSkeletonTest {

    /** 记录调用并按需返回结果的假客户端。 */
    static final class FakeClient implements RedisClient4j<String> {
        final Map<String, Lookup<String>> reads = new HashMap<>();
        final List<String> writtenKeys = new ArrayList<>();
        final List<String> absentWritten = new ArrayList<>();
        final Map<String, String> absentValues = new java.util.HashMap<>();
        final List<String> deletedKeys = new ArrayList<>();
        final List<String> clearedPrefixes = new ArrayList<>();
        final List<Long> hotWindows = new ArrayList<>();
        final List<Map<String, Long>> hotBatches = new ArrayList<>();
        final List<Set<String>> versionQueries = new ArrayList<>();
        Map<String, Long> versionResult = new LinkedHashMap<>();
        Map<String, Long> hotResult = new LinkedHashMap<>();
        long clockSeconds = 1_000L;

        @Override
        public Lookup<String> read(String dataKey, String revisionKey, String revisionField) {
            return reads.getOrDefault(dataKey, Lookup.miss());
        }

        @Override
        public long write(String dataKey, String value, long ttlSeconds, String revisionKey, String revisionField) {
            writtenKeys.add(dataKey);
            return 42L;
        }

        @Override
        public Lookup<String> writeIfAbsent(String dataKey, String value, long ttlSeconds,
                                            String revisionKey, String revisionField) {
            // 模拟存储侧的一次往返：已存在就把已有的值一起带回来
            Lookup<String> existing = reads.get(dataKey);
            if (existing != null && !existing.isMiss()) {
                return existing;
            }
            if (absentWritten.contains(dataKey)) {
                return Lookup.hit(44L, absentValues.get(dataKey));
            }
            absentWritten.add(dataKey);
            absentValues.put(dataKey, value);
            writtenKeys.add(dataKey);
            return Lookup.miss();
        }

        @Override
        public long writeNegative(String dataKey, long ttlSeconds, String revisionKey, String revisionField) {
            writtenKeys.add(dataKey + "(negative)");
            return 43L;
        }

        @Override
        public void delete(String dataKey, String revisionKey, String revisionField) {
            deletedKeys.add(dataKey);
        }

        @Override
        public Map<String, Long> readVersions(String revisionKey, Set<String> fields) {
            versionQueries.add(fields);
            return versionResult;
        }

        @Override
        public void clearByPrefix(String prefix) {
            clearedPrefixes.add(prefix);
        }

        @Override
        public Map<String, Long> accumulateHotKey(String hotKeyPrefix, long windowSeconds, Map<String, Long> deltas) {
            hotWindows.add(windowSeconds);
            hotBatches.add(deltas);
            return hotResult;
        }

        @Override
        public Map<String, Long> readHotKeyCounts(String hotKeyPrefix, long windowSeconds, Set<String> fields) {
            hotWindows.add(windowSeconds);
            return hotResult;
        }

        @Override
        public long timeSeconds() {
            return clockSeconds;
        }

        @Override
        public boolean ping() {
            return true;
        }

        @Override
        public void close() {
        }
    }

    private static CacheStrategy strategy() {
        CacheStrategyProperty p = new CacheStrategyProperty();
        p.setNamespace("sk");
        p.setLocalStrategy("STATIC");
        p.setHotWindow(30L);
        p.setVersionCheckInterval(30L);
        p.setVersionJitter(0L);
        return p.cacheStrategy();
    }

    private static final com.asialjim.cache4j.central.redis.RedisKeyLayout4j LAYOUT =
            com.asialjim.cache4j.central.redis.RedisKeyLayout4j.INSTANCE;

    private static Cache4jKey key(String k) {
        return new Cache4jKey("sk", k, () -> 1L);
    }

    @Test
    @DisplayName("读取：Miss 原样透出")
    void readPassesThroughMiss() {
        FakeClient client = new FakeClient();
        SpringRedisCentralCache4j<String> cache = new SpringRedisCentralCache4j<>(client, strategy());

        assertTrue(cache.lookup(key("a"), strategy()).isMiss());
    }

    @Test
    @DisplayName("读取：Hit 与 Negative 都按原状态透出")
    void readPassesThroughHitAndNegative() {
        FakeClient client = new FakeClient();
        SpringRedisCentralCache4j<String> cache = new SpringRedisCentralCache4j<>(client, strategy());

        // key 由布局类算出，不硬编码 hash tag
        client.reads.put(LAYOUT.dataKey(key("a")), Lookup.hit(7L, "v"));
        Lookup<String> hit = cache.lookup(key("a"), strategy());
        assertTrue(hit.isHit(), "Hit 应原样透出");
        assertEquals("v", hit.optional().orElse(null));

        client.reads.put(LAYOUT.dataKey(key("n")), Lookup.negative(8L));
        Lookup<String> negative = cache.lookup(key("n"), strategy());
        assertTrue(!negative.isMiss(), "负副本必须给出明确结论，而不是 Miss");
        assertTrue(negative.optional().isEmpty(), "负副本不携带值");
    }

    @Test
    @DisplayName("写入：正副本与负副本走不同的客户端方法")
    void writeDistinguishesNegative() {
        FakeClient client = new FakeClient();
        SpringRedisCentralCache4j<String> cache = new SpringRedisCentralCache4j<>(client, strategy());

        cache.put(key("a"), "v", strategy());
        cache.put(key("b"), null, strategy());

        assertEquals(2, client.writtenKeys.size());
        assertTrue(client.writtenKeys.get(0).endsWith(":a"));
        assertTrue(client.writtenKeys.get(1).endsWith(":b(negative)"),
                "负副本必须走 writeNegative，不能与正副本混为一谈");
    }

    @Test
    @DisplayName("删除：透传到客户端")
    void deletePassesThrough() {
        FakeClient client = new FakeClient();
        SpringRedisCentralCache4j<String> cache = new SpringRedisCentralCache4j<>(client, strategy());

        cache.evict(key("a"), strategy());
        assertEquals(1, client.deletedKeys.size());
        assertTrue(client.deletedKeys.get(0).endsWith(":a"));
    }

    @Test
    @DisplayName("清空：按前缀交给客户端")
    void clearPassesPrefix() {
        FakeClient client = new FakeClient();
        SpringRedisCentralCache4j<String> cache = new SpringRedisCentralCache4j<>(client, strategy());

        cache.clear(strategy());
        assertEquals(1, client.clearedPrefixes.size());
        assertTrue(client.clearedPrefixes.get(0).startsWith("C4J-L2:sk:#{"),
                "清空必须限定在本 namespace 的前缀内");
        assertTrue(client.clearedPrefixes.get(0).endsWith(":"), "前缀应以冒号结尾");
    }

    @Test
    @DisplayName("版本探测：整批 field 一次交给客户端")
    void versionDetectorBatchesOnce() {
        FakeClient client = new FakeClient();
        client.versionResult = Map.of("a", 1L, "b", 2L);
        SpringRedisKeyVersionDetector4j detector = new SpringRedisKeyVersionDetector4j(client);

        Map<String, Long> versions = detector.partitionVersion(Set.of("a", "b"), strategy());

        assertEquals(1, client.versionQueries.size(), "一批 key 只应触发一次批量读");
        assertEquals(Set.of("a", "b"), client.versionQueries.get(0));
        assertEquals(2, versions.size());
    }

    @Test
    @DisplayName("版本探测：中央缺失的 key 不进结果")
    void versionDetectorOmitsMissingKeys() {
        FakeClient client = new FakeClient();
        client.versionResult = Map.of("exists", 5L);
        SpringRedisKeyVersionDetector4j detector = new SpringRedisKeyVersionDetector4j(client);

        Map<String, Long> versions = detector.partitionVersion(Set.of("exists", "gone"), strategy());

        assertTrue(versions.containsKey("exists"));
        assertTrue(!versions.containsKey("gone"),
                "缺字段即已删除，不能凭空补 0——上层会据此清副本");
    }

    @Test
    @DisplayName("热度上报：窗口长度按策略传入")
    void hotDetectorPassesWindow() {
        FakeClient client = new FakeClient();
        SpringRedisHotKeyDetector4j detector = new SpringRedisHotKeyDetector4j(client);

        Map<String, com.asialjim.cache4j.HotKeyStatus> verdict = detector.report(Map.of("k", 10L), strategy());

        assertTrue(client.hotWindows.size() >= 1, "上报至少要下发一次");
        assertTrue(client.hotWindows.stream().allMatch(w -> w == 30L),
                "每次下发都应带 hotWindow=30，实际=" + client.hotWindows);
        assertEquals(Map.of("k", 10L), client.hotBatches.get(0));
        assertTrue(verdict != null, "report 必须返回非 null（没有结论就给空 Map）");
    }

    @Test
    @DisplayName("热度读取：同样传窗口长度")
    void hotDetectorReadsWithWindow() {
        FakeClient client = new FakeClient();
        SpringRedisHotKeyDetector4j detector = new SpringRedisHotKeyDetector4j(client);

        detector.report(Map.of("k", 0L), strategy());
        assertEquals(30L, client.hotWindows.get(0));
    }
}
