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

package com.asialjim.cache4j.spring;

import com.asialjim.cache4j.Lookup;
import com.asialjim.cache4j.StrategyCache4j;
import com.asialjim.cache4j.strategy.CacheStrategy;
import com.asialjim.cache4j.strategy.CacheStrategyProperty;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.cache.Cache;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Function;
import java.util.function.Supplier;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Spring {@code Cache} 与 {@code cache4j} 的语义映射。
 *
 * <p>Spring 只有两态（有值 / 没值），而本库是三态；映射错了会让防穿透失效，
 * 或者让 {@code @Cacheable} 的方法被反复调用。</p>
 */
class Cache4jCacheTest {

    /**
     * 最小可用的内存门面，只为验证桥接语义。
     */
    private static final class FakeCache implements StrategyCache4j<Object, Object> {
        private final CacheStrategy strategy;
        private final Map<Object, Object> values = new HashMap<>();
        private final Set<Object> negatives = new HashSet<>();
        private final AtomicInteger loadCount = new AtomicInteger();

        FakeCache(CacheStrategy strategy) {
            this.strategy = strategy;
        }

        @Override
        public CacheStrategy getCacheStrategy() {
            return strategy;
        }

        @Override
        public Lookup<Object> lookup(Object key, CacheStrategy snapshot) {
            if (negatives.contains(key)) {
                return Lookup.negative(1L);
            }
            return values.containsKey(key) ? Lookup.hit(1L, values.get(key)) : Lookup.miss();
        }

        @Override
        public Lookup<Object> get(Object key, Supplier<Object> loader, CacheStrategy snapshot) {
            Lookup<Object> lookup = lookup(key, snapshot);
            if (!lookup.isMiss()) {
                return lookup;
            }
            Object value = loader == null ? null : loader.get();
            loadCount.incrementAndGet();
            if (value == null) {
                negatives.add(key);
            } else {
                values.put(key, value);
            }
            return value == null ? Lookup.miss() : Lookup.hit(1L, value);
        }

        @Override
        public void put(Object key, Object value, CacheStrategy snapshot) {
            negatives.remove(key);
            values.put(key, value);
        }

        @Override
        public void putSync(Object key, Object value, CacheStrategy snapshot) {
            put(key, value, snapshot);
        }

        @Override
        public void evict(Object key, CacheStrategy snapshot) {
            values.remove(key);
            negatives.remove(key);
        }

        @Override
        public void clear(CacheStrategy snapshot) {
            values.clear();
            negatives.clear();
        }
    }

    private static CacheStrategy strategy() {
        CacheStrategyProperty p = new CacheStrategyProperty();
        p.setNamespace("demo");
        p.setLocalStrategy("STATIC");
        p.setLocalTtl(120L);
        p.setCentralTtl(600L);
        return p.cacheStrategy();
    }

    /**
     * 固定的策略查找函数：永远返回同一份策略。
     *
     * <p>{@link Cache4jCache} 每次操作都会问一次当前策略（好让运行期调整能生效），
     * 这些用例只验证 Spring 语义的映射，策略固定即可。</p>
     */
    private static Function<String, CacheStrategy> fixedReader() {
        return namespace -> strategy();
    }

    private static Cache newCache() {
        return new Cache4jCache("demo", new FakeCache(strategy()), fixedReader());
    }

    @Test
    @DisplayName("getName 返回 namespace")
    void nameIsNamespace() {
        assertEquals("demo", newCache().getName());
    }

    @Test
    @DisplayName("put 之后能按 key 取回包装值")
    void putThenGet() {
        Cache cache = newCache();
        assertNull(cache.get("k"), "未写入时应返回 null");

        cache.put("k", "v");
        Cache.ValueWrapper wrapper = cache.get("k");
        assertNotNull(wrapper);
        assertEquals("v", wrapper.get());
    }

    @Test
    @DisplayName("负命中返回 null，但底层确实是 Negative 而非 Miss")
    void negativeMapsToNull() {
        FakeCache delegate = new FakeCache(strategy());
        delegate.negatives.add("ghost");
        Cache cache = new Cache4jCache("demo", delegate, fixedReader());

        assertNull(cache.get("ghost"), "Spring 只有两态，Negative 也只能表现为 null");
        assertTrue(delegate.lookup("ghost", strategy()).isNegative(), "底层语义不能被抹平，否则无从排查防穿透是否生效");
    }

    @Test
    @DisplayName("evict 之后再取为 null")
    void evictRemovesEntry() {
        Cache cache = newCache();
        cache.put("k", "v");
        cache.evict("k");
        assertNull(cache.get("k"));
    }

    @Test
    @DisplayName("clear 清空全部")
    void clearRemovesAll() {
        Cache cache = newCache();
        cache.put("a", 1);
        cache.put("b", 2);
        cache.clear();
        assertNull(cache.get("a"));
        assertNull(cache.get("b"));
    }

    @Test
    @DisplayName("get(key, type) 类型相符时正常返回")
    void typedGetReturnsValue() {
        Cache cache = newCache();
        cache.put("k", "text");
        assertEquals("text", cache.get("k", String.class));
    }

    @Test
    @DisplayName("get(key, type) 类型不符时抛 IllegalStateException")
    void typedGetThrowsOnMismatch() {
        Cache cache = newCache();
        cache.put("k", "text");

        IllegalStateException e = assertThrows(IllegalStateException.class,
                () -> cache.get("k", Integer.class));
        assertTrue(e.getMessage().contains("不匹配"), "异常信息应指出类型不匹配");
    }

    @Test
    @DisplayName("get(key, Callable) 命中后不再调用 loader")
    void loaderRunsOnlyOnce() throws Exception {
        Cache cache = newCache();
        AtomicInteger calls = new AtomicInteger();

        Object first = cache.get("k", () -> {
            calls.incrementAndGet();
            return "computed";
        });
        Object second = cache.get("k", () -> {
            calls.incrementAndGet();
            return "again";
        });

        assertEquals("computed", first);
        assertEquals("computed", second);
        assertEquals(1, calls.get(), "命中缓存后 loader 不得再次执行");
    }

    @Test
    @DisplayName("get(key, Callable) 的受检异常转成 ValueRetrievalException")
    void checkedExceptionIsTranslated() {
        Cache cache = newCache();
        assertInstanceOf(Cache.ValueRetrievalException.class,
                assertThrows(Cache.ValueRetrievalException.class,
                        () -> cache.get("k", () -> {
                            throw new Exception("boom");
                        })));
    }

    @Test
    @DisplayName("putIfAbsent：首次写入返回 null，已存在返回现有值")
    void putIfAbsentSemantics() {
        Cache cache = newCache();
        assertNull(cache.putIfAbsent("k", "first"), "首次写入应返回 null");

        Cache.ValueWrapper existing = cache.putIfAbsent("k", "second");
        assertNotNull(existing);
        assertEquals("first", existing.get(), "已存在时应返回旧值且不覆盖");
    }

    @Test
    @DisplayName("unwrap 暴露底层门面，便于取统计")
    void unwrapReturnsDelegate() {
        Cache4jCache cache = new Cache4jCache("demo", new FakeCache(strategy()), fixedReader());
        assertInstanceOf(StrategyCache4j.class, cache.unwrap());
    }
}
