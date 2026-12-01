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
import com.asialjim.cache4j.spring.RedisTemplateRedisClient4j;
import com.asialjim.cache4j.spring.SpringRedisCentralCache4j;
import com.asialjim.cache4j.spring.SpringRedisHotKeyDetector4j;
import com.asialjim.cache4j.spring.SpringRedisKeyVersionDetector4j;
import com.asialjim.cache4j.strategy.CacheStrategy;
import com.asialjim.cache4j.strategy.CacheStrategyProperty;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.connection.lettuce.LettuceConnectionFactory;
import org.springframework.data.redis.core.RedisTemplate;

import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

/**
 * 真实 Redis 上的集成测试：验证五段 Lua 与 SCAN 循环的实际行为。
 *
 * <p>这里测的东西骨架测试测不到——脚本里的版本推导、窗口切分、原子性，
 * 只有真正交给 Redis 执行才能确认。</p>
 *
 * <p>Redis 不可达时整类跳过（见 {@link RedisTestSupport}），不影响普通构建。</p>
 */
class RealRedisIntegrationTest {

    private LettuceConnectionFactory factory;
    private RedisTemplateRedisClient4j<Object> client;

    private static final String NAMESPACE = "it:demo";

    private static CacheStrategy strategy() {
        CacheStrategyProperty p = new CacheStrategyProperty();
        p.setNamespace(NAMESPACE);
        p.setLocalStrategy("STATIC");
        p.setCentralTtl(600L);
        p.setCentralNullTtl(60L);
        p.setCentralTtlJitter(0D);
        p.setHotWindow(10L);
        p.setVersionCheckInterval(30L);
        p.setVersionJitter(0L);
        return p.cacheStrategy();
    }

    private static Cache4jKey key(String k) {
        return new Cache4jKey(NAMESPACE, k, () -> 1L);
    }

    @BeforeEach
    void setUp() {
        factory = RedisTestSupport.connectionFactory();
        RedisTemplate<String, Object> template = RedisTestSupport.template(factory);
        client = new RedisTemplateRedisClient4j<>(template);
        RedisTestSupport.cleanup(factory, "C4J-L2:" + NAMESPACE);
    }

    @AfterEach
    void tearDown() {
        if (factory != null) {
            RedisTestSupport.cleanup(factory, "C4J-L2:" + NAMESPACE);
            factory.destroy();
        }
    }

    @Test
    @DisplayName("写值 + 读值：一次往返同时拿到值与版本")
    void writeThenReadReturnsValueAndRevision() {
        SpringRedisCentralCache4j<Object> cache = new SpringRedisCentralCache4j<>(client, strategy());

        cache.put(key("a"), "hello", strategy());
        Lookup<Object> lookup = cache.lookup(key("a"), strategy());

        assertTrue(lookup.isHit(), "写入后应命中");
        assertEquals("hello", lookup.optional().orElse(null));
        assertTrue(lookup instanceof Lookup.Hit<Object> hit && hit.version() != null && hit.version() > 0L,
                "读回来的版本必须是中央的真实版本，不能是 0；实际=" + lookup);
    }

    @Test
    @DisplayName("持续写入产生递增版本（max(now, cur + 1)）")
    void successiveWritesProduceIncreasingRevision() {
        SpringRedisCentralCache4j<Object> cache = new SpringRedisCentralCache4j<>(client, strategy());

        cache.put(key("b"), "v1", strategy());
        Lookup.Hit<Object> firstHit = (Lookup.Hit<Object>) cache.lookup(key("b"), strategy());
        Long first = firstHit.version();

        cache.put(key("b"), "v2", strategy());
        Lookup.Hit<Object> secondHit = (Lookup.Hit<Object>) cache.lookup(key("b"), strategy());
        Long second = secondHit.version();

        assertTrue(second > first,
                "同一 key 连续写入必须产生不同且递增的版本，实测 " + first + " → " + second);
    }

    @Test
    @DisplayName("负副本往返：哨兵能被序列化器完整还原")
    void negativeCopyRoundTrip() {
        SpringRedisCentralCache4j<Object> cache = new SpringRedisCentralCache4j<>(client, strategy());

        cache.put(key("n"), null, strategy());
        Lookup<Object> lookup = cache.lookup(key("n"), strategy());

        assertTrue(lookup.isNegative(),
                "负副本必须能读回 Negative——这是防穿透的支点。"
                        + "若这里失败，说明哨兵没能完整往返：要么是空对象被 Jackson 拒，"
                        + "要么是 final 类没写类型信息、读回来成了 LinkedHashMap");
        assertTrue(lookup.optional().isEmpty(), "负副本不携带值");
    }

    @Test
    @DisplayName("删除：值与版本一起消失")
    void deleteRemovesValueAndRevision() {
        SpringRedisCentralCache4j<Object> cache = new SpringRedisCentralCache4j<>(client, strategy());
        SpringRedisKeyVersionDetector4j detector = new SpringRedisKeyVersionDetector4j(client);

        cache.put(key("c"), "v", strategy());
        assertTrue(cache.lookup(key("c"), strategy()).isHit());

        cache.evict(key("c"), strategy());

        assertTrue(cache.lookup(key("c"), strategy()).isMiss(), "数据应已删除");
        assertFalse(detector.partitionVersion(Set.of("c"), strategy()).containsKey("c"),
                "版本 field 也应一起删除，否则对账会以为这个 key 还活着");
    }

    @Test
    @DisplayName("批量读版本：存在的返回、不存在的缺失")
    void readVersionsOmitsMissing() {
        SpringRedisCentralCache4j<Object> cache = new SpringRedisCentralCache4j<>(client, strategy());
        SpringRedisKeyVersionDetector4j detector = new SpringRedisKeyVersionDetector4j(client);

        cache.put(key("d1"), "v", strategy());
        cache.put(key("d2"), "v", strategy());

        Map<String, Long> versions = detector.partitionVersion(Set.of("d1", "d2", "missing"), strategy());

        assertTrue(versions.containsKey("d1"));
        assertTrue(versions.containsKey("d2"));
        assertFalse(versions.containsKey("missing"),
                "中央不存在的 key 不能补 0，否则上层会认为它未被删除");
        assertNotEquals(null, versions.get("d1"));
    }

    @Test
    @DisplayName("清空 namespace：按前缀扫掉数据与版本")
    void clearByPrefixRemovesEverything() {
        SpringRedisCentralCache4j<Object> cache = new SpringRedisCentralCache4j<>(client, strategy());
        SpringRedisKeyVersionDetector4j detector = new SpringRedisKeyVersionDetector4j(client);

        cache.put(key("e1"), "v", strategy());
        cache.put(key("e2"), "v", strategy());
        assertTrue(cache.lookup(key("e1"), strategy()).isHit());

        cache.clear(strategy());

        assertTrue(cache.lookup(key("e1"), strategy()).isMiss(), "数据应被清空");
        assertTrue(cache.lookup(key("e2"), strategy()).isMiss());
        assertTrue(detector.partitionVersion(Set.of("e1", "e2"), strategy()).isEmpty(),
                "版本 field 也应一并清空");
    }

    @Test
    @DisplayName("热度累加与读回：跨窗口合并生效")
    void hotKeyAccumulateAndRead() {
        SpringRedisHotKeyDetector4j detector = new SpringRedisHotKeyDetector4j(client);

        Map<String, Long> counts = client.accumulateHotKey(
                com.asialjim.cache4j.central.redis.RedisKeyLayout4j.INSTANCE.hotKeyPrefix(NAMESPACE),
                10L,
                Map.of("k1", 100L, "k2", 50L));

        assertEquals(100L, counts.get("k1"), "累加后应读回本次增量");
        assertEquals(50L, counts.get("k2"));

        Map<String, Long> read = client.readHotKeyCounts(
                com.asialjim.cache4j.central.redis.RedisKeyLayout4j.INSTANCE.hotKeyPrefix(NAMESPACE),
                10L,
                Set.of("k1"));

        assertEquals(100L, read.get("k1"), "只读也应看到同一个值");
        assertNotNull(detector);
    }

    @Test
    @DisplayName("服务端时间可用")
    void serverTimeAvailable() {
        long seconds = client.timeSeconds();
        long nowSeconds = System.currentTimeMillis() / 1000L;
        assertTrue(Math.abs(seconds - nowSeconds) < 300L,
                "服务端时间应与本机接近（容差 5 分钟），实测 " + seconds + " vs " + nowSeconds);
    }

    @Test
    @DisplayName("探活")
    void pingWorks() {
        assertTrue(client.ping());
    }
    @Test
    @DisplayName("条件写：首次成功，第二次被 EXISTS 挡住且不动版本")
    void writeIfAbsentIsAtomicOnRealRedis() {
        SpringRedisCentralCache4j<Object> cache = new SpringRedisCentralCache4j<>(client, strategy());

        Lookup<Object> first = cache.putIfAbsent(key("cia"), "v1", strategy());
        assertTrue(first.isMiss(), "key 不存在时应该写入成功，返回 Miss");

        Lookup.Hit<Object> written = (Lookup.Hit<Object>) cache.lookup(key("cia"), strategy());
        Long versionAfterFirst = written.version();

        Lookup<Object> second = cache.putIfAbsent(key("cia"), "v2", strategy());
        assertTrue(!second.isMiss(), "已存在时必须把旧值交出来");
        assertEquals("v1", second.optional().orElse(null),
                "返回的必须是原先写进去的值，不能是这次想写的 v2");

        Lookup.Hit<Object> after = (Lookup.Hit<Object>) cache.lookup(key("cia"), strategy());
        assertEquals("v1", after.value(), "存储里的值必须还是 v1——第二次不该写进去");
        assertEquals(versionAfterFirst, after.version(),
                "没写数据就不该推进版本：平白推进会让其他节点的副本无谓失效一次");
    }

    @Test
    @DisplayName("条件写：负副本不参与，避免把『确认不存在』当成占位")
    void writeIfAbsentIgnoresNullValue() {
        SpringRedisCentralCache4j<Object> cache = new SpringRedisCentralCache4j<>(client, strategy());

        Lookup<Object> result = cache.putIfAbsent(key("cin"), null, strategy());

        assertTrue(result.isMiss(), "空值走条件写没有意义，直接当作没写");
    }

}
