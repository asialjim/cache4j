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
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.cache.Cache;
import org.springframework.cache.support.SimpleValueWrapper;

import java.util.Objects;
import java.util.concurrent.Callable;
import java.util.function.Function;
import java.util.function.Supplier;

/**
 * Spring {@link Cache} 到 {@link StrategyCache4j} 的桥接。
 *
 * <h2>语义映射</h2>
 * <table border="1">
 *   <caption>Spring ↔ cache4j</caption>
 *   <tr><th>Spring</th><th>cache4j</th></tr>
 *   <tr><td>{@code get(key)}</td>
 *       <td>{@code lookup} → {@code Hit} 返回包装；{@code Negative} / {@code Miss} 都返回 {@code null}</td></tr>
 *   <tr><td>{@code get(key, type)}</td>
 *       <td>命中后检查类型，不匹配抛 {@link IllegalStateException}（与 Spring 语义一致）</td></tr>
 *   <tr><td>{@code get(key, Callable)}</td>
 *       <td>{@code get(key, Supplier)}——单飞与回源交给下层，本类只做异常翻译</td></tr>
 *   <tr><td>{@code put} / {@code evict} / {@code clear}</td><td>同名方法</td></tr>
 *   <tr><td>{@code putIfAbsent}</td>
 *       <td>{@code lookup} + {@code put}，与 Spring 默认实现同语义（<strong>非原子</strong>）</td></tr>
 * </table>
 *
 * <h2>负命中为什么返回 {@code null}</h2>
 * <p>Spring 的 {@link Cache} 只有两态：有值 / 没值。{@code Negative}（确认不存在）
 * 对 {@code @Cacheable} 来说就是"没有可用值"，必须回源——这正是负副本要防的穿透场景：
 * 回源一次、把"不存在"记下来，短时间内不再打数据源。<strong>回源仍会发生，
 * 只是被负副本挡住了对中央/数据源的重复访问。</strong></p>
 *
 * <h2>{@code putIfAbsent} 为什么不是原子的</h2>
 * <p>Spring 自己的默认实现就是 {@code get} + {@code put}，也没有并发保证
 * （见 {@link Cache#putIfAbsent}）。要严格原子需要 Redis 的 {@code SET NX} 那类原语，
 * 而中央缓存抽象里没有暴露它。这里保持与 Spring 一致，不做超出契约的承诺。</p>
 *
 * @author Asial Jim
 */
@SuppressWarnings({"unchecked", "NullableProblems"})
public final class Cache4jCache implements Cache {

    private static final Logger log = LoggerFactory.getLogger(Cache4jCache.class);

    private final String name;
    private final StrategyCache4j<Object, Object> delegate;

    /**
     * 按 namespace 查当前策略。
     *
     * <p>每次操作都现查一次，而不是构造时把策略绑死——这样运行期调整配置
     * （改库里的策略行）才有机会生效。</p>
     *
     * <p>这里用函数而不是 {@code CacheStrategyReader} 这个具体类：
     * 本类只需要"按名字给策略"这一个能力，依赖具体类既没必要，
     * 也让单元测试必须搭出整条 provider 链才能跑。</p>
     */
    private final Function<String, CacheStrategy> strategyLookup;

    /**
     * 把一个已绑定策略的 cache4j 门面包装成 Spring 的 {@link Cache}。
     *
     * <p>只是包装，不复制状态：底层共享同一个缓存实例，所以这里多包几层
     * 也不会多出几份本地缓存。</p>
     *
     * @param delegate       已绑定策略的缓存门面
     * @param strategyLookup 按 namespace 查当前策略；生产上通常传
     *                       {@code cacheStrategyReader::namespaceOf}
     */
    public Cache4jCache(String name, StrategyCache4j<Object, Object> delegate,
                        Function<String, CacheStrategy> strategyLookup
    ) {
        this.name = name;
        this.delegate = delegate;
        this.strategyLookup = Objects.requireNonNull(strategyLookup, "strategyLookup");
    }

    /**
     * 取本缓存当前生效的策略。
     *
     * @return 策略快照的源头；每次调用都重新问一次
     */
    private CacheStrategy currentStrategy() {
        return strategyLookup.apply(getName());
    }

    @Override
    public String getName() {
        return this.name;
    }

    @Override
    public Object getNativeCache() {
        return delegate;
    }

    @Override
    public ValueWrapper get(Object key) {
        CacheStrategy cacheStrategy = currentStrategy();
        Lookup<Object> lookup = delegate.lookup(key, cacheStrategy);
        if (!lookup.isHit()) {
            // Negative 与 Miss 对 Spring 都是"没有可用值"
            return null;
        }
        Object value = lookup.optional().orElse(null);
        return value == null ? null : new SimpleValueWrapper(value);
    }

    @Override
    public <T> T get(Object key, Class<T> type) {
        CacheStrategy cacheStrategy = currentStrategy();
        Lookup<Object> lookup = delegate.lookup(key, cacheStrategy);
        if (!lookup.isHit()) {
            return null;
        }
        Object value = lookup.optional().orElse(null);
        if (value == null) {
            return null;
        }
        if (type != null && !type.isInstance(value)) {
            throw new IllegalStateException(
                    "缓存 [" + getName() + "] 中 key " + key + " 的值类型为 "
                            + value.getClass().getName() + "，与期望的 " + type.getName() + " 不匹配");
        }
        return (T) value;
    }

    @Override
    public <T> T get(Object key, Callable<T> valueLoader) {
        CacheStrategy cacheStrategy = currentStrategy();
        // delegate.get 返回的是 Lookup（三态 + 版本），Spring 这边只要值
        Lookup<Object> loaded = delegate.get(key, new CallableSupplier<>(key, valueLoader), cacheStrategy);
        //noinspection unchecked
        return (T) loaded.optional().orElse(null);
    }

    @Override
    public void put(Object key, Object value) {
        CacheStrategy cacheStrategy = currentStrategy();
        delegate.put(key, value, cacheStrategy);
    }

    @Override
    public ValueWrapper putIfAbsent(Object key, Object value) {
        CacheStrategy cacheStrategy = currentStrategy();
        // 交给 delegate 的条件写：真正的原子语义在它背后（中央走单条 Lua 脚本）。
        // 早先这里自己拼 lookup + put，两步之间的窗口会让并发调用都判成"不存在"。
        Lookup<Object> existing = delegate.putIfAbsent(key, value, cacheStrategy);
        if (existing.isMiss()) {
            // 没拿到旧值 = 我们写进去了，与 Spring 的返回 null 语义一致
            return null;
        }
        Object current = existing.optional().orElse(null);
        return current == null ? null : new SimpleValueWrapper(current);
    }

    @Override
    public void evict(Object key) {
        CacheStrategy cacheStrategy = currentStrategy();
        delegate.evict(key, cacheStrategy);
    }

    @Override
    public void clear() {
        CacheStrategy cacheStrategy = currentStrategy();
        // 清空 namespace 是合法业务操作（@CacheEvict 不给 key 就是它），
        // 但影响面是整个 namespace，日志留一条便于事后定位
        log.debug("[spring-cache]-clear namespace={}", getName());
        delegate.clear(cacheStrategy);
    }

    /**
     * 取回被包装的 cache4j 门面。
     *
     * <p>Spring 的 {@link Cache} 接口只暴露 get/put/evict，拿不到版本、热度、
     * 统计这些 cache4j 特有的能力。需要那些能力时用它取回原对象，
     * 而不是改成强转——多包一层就转不动了。</p>
     *
     * @return 被包装的缓存门面
     */
    public StrategyCache4j<Object, Object> unwrap() {
        return delegate;
    }

    /**
     * 把 Spring 的 {@link Callable} 适配成 {@link Supplier}。
     *
     * <p>{@code Supplier} 不能抛受检异常，而 {@code Callable} 可以。翻译方式与 Spring
     * 自己的约定一致：受检异常包成 {@link ValueRetrievalException}。</p>
     */
    private record CallableSupplier<T>(Object key, Callable<T> callable) implements Supplier<Object> {

        @Override
        public Object get() {
            try {
                return callable.call();
            } catch (RuntimeException e) {
                throw e;
            } catch (Exception e) {
                throw new org.springframework.cache.Cache.ValueRetrievalException(key, callable, e);
            }
        }
    }
}
