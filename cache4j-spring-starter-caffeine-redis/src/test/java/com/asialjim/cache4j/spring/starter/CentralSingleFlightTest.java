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
import com.asialjim.cache4j.spring.SpringRedisCentralCache4j;
import com.asialjim.cache4j.strategy.CacheStrategy;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 中央缓存的击穿防护验证。
 *
 * <p>要证明的就一件事：<b>热点 key 未命中时，并发的 N 个读只会触发 1 次回源</b>。
 * 这是 {@code AbstractCentralCache4j#get} 接入单飞之后必须成立的行为。</p>
 *
 * <p>用 {@link RedisSkeletonTest.FakeClient} 而不是真 Redis：这里验证的是编排逻辑，
 * 跟 Redis 本身无关，用假客户端才能精确统计"回源被调了几次"。</p>
 */
class CentralSingleFlightTest {

    @Test
    @DisplayName("并发读同一个未命中的 key：只回源一次")
    void concurrentGetLoadsOnce() throws Exception {
        RedisSkeletonTest.FakeClient client = new RedisSkeletonTest.FakeClient();
        SpringRedisCentralCache4j<String> cache = new SpringRedisCentralCache4j<>(client, strategy());

        AtomicInteger loads = new AtomicInteger();
        int threads = 16;
        CountDownLatch start = new CountDownLatch(1);
        CountDownLatch done = new CountDownLatch(threads);
        List<String> results = new ArrayList<>();

        for (int i = 0; i < threads; i++) {
            new Thread(() -> {
                try {
                    start.await();
                    String v = cache.get(key("hot"), () -> {
                        loads.incrementAndGet();
                        sleep(150L);
                        return "v";
                    }, strategy()).optional().orElse(null);
                    synchronized (results) {
                        results.add(v);
                    }
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                } finally {
                    done.countDown();
                }
            }).start();
        }

        start.countDown();
        assertTrue(done.await(10, TimeUnit.SECONDS), "并发读应在超时前全部完成");

        assertEquals(1, loads.get(),
                "16 个并发读只该回源 1 次，实际 " + loads.get() + " 次（没有单飞就会是 16 次）");
        assertEquals(threads, results.size());
        results.forEach(v -> assertEquals("v", v, "所有读都应拿到同一个结果"));
    }

    @Test
    @DisplayName("并发读不同的 key：各自回源，互不合并")
    void differentKeysLoadIndependently() throws Exception {
        RedisSkeletonTest.FakeClient client = new RedisSkeletonTest.FakeClient();
        SpringRedisCentralCache4j<String> cache = new SpringRedisCentralCache4j<>(client, strategy());

        AtomicInteger loads = new AtomicInteger();
        int keys = 8;
        CountDownLatch start = new CountDownLatch(1);
        CountDownLatch done = new CountDownLatch(keys);

        for (int i = 0; i < keys; i++) {
            final String k = "k" + i;
            new Thread(() -> {
                try {
                    start.await();
                    cache.get(key(k), () -> {
                        loads.incrementAndGet();
                        sleep(80L);
                        return "v-" + k;
                    }, strategy());
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                } finally {
                    done.countDown();
                }
            }).start();
        }

        start.countDown();
        assertTrue(done.await(10, TimeUnit.SECONDS));
        assertEquals(keys, loads.get(), "不同 key 不该被合并，每个都该各自回源一次");
    }

    @Test
    @DisplayName("已命中时不触发单飞，也不回源")
    void hitSkipsLoader() {
        RedisSkeletonTest.FakeClient client = new RedisSkeletonTest.FakeClient();
        SpringRedisCentralCache4j<String> cache = new SpringRedisCentralCache4j<>(client, strategy());
        client.reads.put(com.asialjim.cache4j.central.redis.RedisKeyLayout4j.INSTANCE.dataKey(key("a")),
                com.asialjim.cache4j.Lookup.hit(1L, "cached"));

        AtomicInteger loads = new AtomicInteger();
        String v = cache.get(key("a"), () -> {
            loads.incrementAndGet();
            return "from-source";
        }, strategy()).optional().orElse(null);

        assertEquals("cached", v);
        assertEquals(0, loads.get(), "命中时不该回源");
    }

    private static CacheStrategy strategy() {
        return com.asialjim.cache4j.strategy.CacheStrategyProperty
                .builder().namespace("sf").localStrategy("NONE").build().cacheStrategy();
    }

    private static Cache4jKey key(String k) {
        return new Cache4jKey("sf", k, () -> 1L);
    }

    private static void sleep(long millis) {
        try {
            Thread.sleep(millis);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
