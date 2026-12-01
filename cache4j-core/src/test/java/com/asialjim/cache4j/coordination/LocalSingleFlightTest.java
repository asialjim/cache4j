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

package com.asialjim.cache4j.coordination;

import com.asialjim.cache4j.Lookup;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * {@link LocalSingleFlight} 的行为验证。
 *
 * <p>重点是"同一个 key 只加载一次"这条承诺——它正是缓存击穿防护的全部价值所在。</p>
 */
class LocalSingleFlightTest {

    @Test
    @DisplayName("同一 key 的并发请求只回源一次")
    void concurrentSameKeyLoadsOnce() throws Exception {
        LocalSingleFlight<String, String> flight = new LocalSingleFlight<>();
        AtomicInteger loads = new AtomicInteger();
        int threads = 16;
        CountDownLatch start = new CountDownLatch(1);
        CountDownLatch done = new CountDownLatch(threads);
        List<Lookup<String>> results = new ArrayList<>();

        for (int i = 0; i < threads; i++) {
            new Thread(() -> {
                try {
                    start.await();
                    Lookup<String> got = flight.once("hot", () -> {
                        loads.incrementAndGet();
                        sleep(150L);
                        return Lookup.hit(1L, "v");
                    });
                    synchronized (results) {
                        results.add(got);
                    }
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                } finally {
                    done.countDown();
                }
            }).start();
        }

        start.countDown();
        assertTrue(done.await(5, java.util.concurrent.TimeUnit.SECONDS), "并发请求应在超时前全部完成");

        assertEquals(1, loads.get(), "同一 key 的 16 个并发请求只应该回源 1 次");
        assertEquals(threads, results.size());
        results.forEach(r -> assertEquals("v", r.optional().orElse(null), "所有等待者都应拿到同一个结果"));
        assertEquals(0, flight.inflightCount(), "全部完成后不该留下占位");
    }

    @Test
    @DisplayName("不同 key 互不阻塞")
    void differentKeysDoNotBlockEachOther() throws Exception {
        LocalSingleFlight<String, String> flight = new LocalSingleFlight<>();
        CountDownLatch firstStarted = new CountDownLatch(1);
        AtomicReference<Lookup<String>> second = new AtomicReference<>();

        Thread slow = new Thread(() -> flight.once("slow", () -> {
            firstStarted.countDown();
            sleep(800L);
            return Lookup.hit(1L, "slow-v");
        }));
        slow.start();
        assertTrue(firstStarted.await(2, java.util.concurrent.TimeUnit.SECONDS));

        // slow 还在加载中，此时另一个 key 必须能立刻完成
        long begin = System.nanoTime();
        second.set(flight.once("fast", () -> Lookup.hit(1L, "fast-v")));
        long costMillis = (System.nanoTime() - begin) / 1_000_000L;

        assertEquals("fast-v", second.get().optional().orElse(null));
        assertTrue(costMillis < 400L,
                "不同 key 不该被阻塞，实际耗时 " + costMillis + "ms（slow 还要 ~800ms）");
        slow.join(3_000L);
    }

    @Test
    @DisplayName("抢占者失败时异常广播给所有等待者，且不被缓存")
    void failureIsBroadcastAndNotCached() throws Exception {
        LocalSingleFlight<String, String> flight = new LocalSingleFlight<>();
        AtomicInteger attempts = new AtomicInteger();
        int threads = 8;
        CountDownLatch start = new CountDownLatch(1);
        CountDownLatch done = new CountDownLatch(threads);
        AtomicInteger failures = new AtomicInteger();

        for (int i = 0; i < threads; i++) {
            new Thread(() -> {
                try {
                    start.await();
                    flight.once("bad", () -> {
                        attempts.incrementAndGet();
                        sleep(120L);
                        throw new IllegalStateException("数据源故障");
                    });
                } catch (IllegalStateException e) {
                    failures.incrementAndGet();
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                } finally {
                    done.countDown();
                }
            }).start();
        }

        start.countDown();
        assertTrue(done.await(5, java.util.concurrent.TimeUnit.SECONDS));
        assertEquals(1, attempts.get(), "并发期间只应尝试一次，不该各自重试");
        assertEquals(threads, failures.get(), "所有等待者都应收到同一个异常");

        // 异常不留存：下一次调用会重新执行 loader，并拿到这次的结果
        Lookup<String> recovered = flight.once("bad", () -> {
            attempts.incrementAndGet();
            return Lookup.hit(1L, "recovered");
        });
        assertEquals("recovered", recovered.optional().orElse(null),
                "上次的异常不该被缓存下来，应重新执行 loader 并返回新结果");
        assertEquals(2, attempts.get(), "异常之后的下一次调用应重新执行 loader");
    }

    @Test
    @DisplayName("等待超时后降级为独立加载，不拖死请求")
    void waitTimeoutFallsBackToOwnLoad() throws Exception {
        LocalSingleFlight<String, String> flight = new LocalSingleFlight(150L);
        CountDownLatch firstStarted = new CountDownLatch(1);
        AtomicInteger loads = new AtomicInteger();

        Thread slow = new Thread(() -> flight.once("stuck", () -> {
            firstStarted.countDown();
            sleep(2_000L);
            return Lookup.hit(1L, "slow-v");
        }));
        slow.start();
        assertTrue(firstStarted.await(2, java.util.concurrent.TimeUnit.SECONDS));

        long begin = System.nanoTime();
        Lookup<String> got = flight.once("stuck", () -> {
            loads.incrementAndGet();
            return Lookup.hit(1L, "own-v");
        });
        long costMillis = (System.nanoTime() - begin) / 1_000_000L;

        assertEquals("own-v", got.optional().orElse(null), "超时后应自己加载并返回自己的结果");
        assertEquals(1, loads.get());
        assertTrue(costMillis < 1_000L,
                "超时后必须立刻降级，实际耗时 " + costMillis + "ms（抢占者还要 ~2000ms）");
        slow.join(3_000L);
    }

    @Test
    @DisplayName("空结果与结果为空是两回事")
    void emptyResultIsDistinct() {
        LocalSingleFlight<String, String> flight = new LocalSingleFlight<>();
        assertTrue(flight.once("absent", Lookup::miss).isMiss(),
                "回源没有结果时返回 Miss，而不是 null");
        assertEquals(0, flight.inflightCount());
    }

    @Test
    @DisplayName("loader 为 null 时不抛异常")
    void nullLoaderIsTolerated() {
        LocalSingleFlight<String, String> flight = new LocalSingleFlight<>();
        assertTrue(flight.once("k", null).isMiss());
        assertTrue(flight.once(null, Lookup::miss).isMiss(), "key 为 null 也应安全退化");
    }

    private static void sleep(long millis) {
        try {
            Thread.sleep(millis);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
