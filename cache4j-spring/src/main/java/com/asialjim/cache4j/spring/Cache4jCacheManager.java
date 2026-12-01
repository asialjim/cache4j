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

import com.asialjim.cache4j.KeyEncoder;
import com.asialjim.cache4j.level.Cache4jImpl;
import com.asialjim.cache4j.level.CentralCache4j;
import com.asialjim.cache4j.level.DynamicLocalCache4j;
import com.asialjim.cache4j.level.StaticLocalCache4j;
import com.asialjim.cache4j.strategy.CacheStrategy;
import com.asialjim.cache4j.strategy.CacheStrategyReader;
import lombok.extern.slf4j.Slf4j;
import org.springframework.cache.Cache;
import org.springframework.cache.CacheManager;

import java.util.Collection;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Spring {@link CacheManager} 实现：把 {@code @Cacheable(cacheNames = "xxx")} 里的名字
 * 映射到一个 {@link Cache4jCache}。
 *
 * <h2>按需创建，而不是预注册</h2>
 * <p>{@code cache4j-2} 的缓存门面需要绑定一份 {@code CacheStrategy}，
 * 所以实例只能由使用方的给出——本模块不知道也不该知道
 * 本地/中央怎么装。第一次 {@code getCache(name)} 时创建，之后复用。</p>
 *
 * <h2>两种模式</h2>
 * <table border="1">
 *   <caption>{@code allowDynamicCreation}</caption>
 *   <tr><th>模式</th><th>行为</th><th>适用</th></tr>
 *   <tr><td>{@code true}</td>
 *       <td>任何名字都创建，{@code getCache} 永不返回 {@code null}</td>
 *       <td>策略由 {@code CacheStrategyReader} 按需读取时</td></tr>
 *   <tr><td>{@code false}</td>
 *       <td>只返回已创建过的；未知名字返回 {@code null}</td>
 *       <td>要求 cacheName 必须先声明的场景（能在启动期发现拼错）</td></tr>
 * </table>
 *
 * <p>默认 {@code true}：{@code cache4j} 的 {@code CacheBlock} 枚举本身就是声明源，
 * 但使用者可能只想要"用到即创建"的简单形态，不该被强制先注册一遍。</p>
 *
 * @author Asial Jim
 */
@Slf4j
public final class Cache4jCacheManager implements CacheManager {
    private final Map<String, Cache> caches = new ConcurrentHashMap<>();

    private final CacheStrategyReader cacheStrategyReader;
    private final KeyEncoder keyEncoder;
    private final StaticLocalCache4j.Provider staticLocalCacheProvider;
    private final DynamicLocalCache4j.Provider dynamicLocalCacheProvider;
    private final CentralCache4j.Provider centralCache4jProvider;

    public Cache4jCacheManager(
            KeyEncoder keyEncoder,
            CacheStrategyReader cacheStrategyReader,
            StaticLocalCache4j.Provider staticLocalCacheProvider,
            DynamicLocalCache4j.Provider dynamicLocalCacheProvider,
            CentralCache4j.Provider centralCache4jProvider
    ) {
        this.cacheStrategyReader = cacheStrategyReader;
        this.keyEncoder = keyEncoder;
        this.staticLocalCacheProvider = staticLocalCacheProvider;
        this.dynamicLocalCacheProvider = dynamicLocalCacheProvider;
        this.centralCache4jProvider = centralCache4jProvider;
    }


    @Override
    @SuppressWarnings("NullableProblems")
    public Cache getCache(String name) {
        return doGetCache(name);
    }

    private Cache doGetCache(String name) {
        return caches.computeIfAbsent(name, n -> {
            log.debug("[{}]-{}-{}", "Spring缓存管理器", "获取缓存", "namespace=" + n + "（首次，创建 Cache 实例）");
            CacheStrategy cacheStrategy = this.cacheStrategyReader.namespaceOf(n);
            Cache4jImpl<Object, Object> cache = new Cache4jImpl<>(cacheStrategy, keyEncoder, staticLocalCacheProvider, dynamicLocalCacheProvider, centralCache4jProvider);
            return new Cache4jCache(n, cache, cacheStrategyReader::namespaceOf);
        });
    }

    @Override
    @SuppressWarnings("NullableProblems")
    public Collection<String> getCacheNames() {
        return caches.keySet();
    }

    /**
     * 预注册一个缓存。
     *
     * <p>用于 {@code allowDynamicCreation=false} 的模式：先声明、后使用，
     * 拼错 cacheName 时会在运行期拿到 {@code null} 而不是悄悄建出一个空缓存。</p>
     *
     * @param name 缓存名
     * @return 注册后的缓存
     */
    public Cache register(String name) {
        return doGetCache(name);
    }

    /**
     * 把一个缓存从管理器里摘掉，并返回它。
     *
     * <p><b>只影响本进程</b>：已经写进中央的数据不动，其它节点也不受影响。
     * 摘掉之后再用同名 {@link #getCache} 会重新创建一个——那时候会重新读一次策略，
     * 所以改了库里的策略之后，摘一次就能让它生效，不必重启。</p>
     *
     * <p>返回被摘掉的对象而不是 {@code void}，是为了让调用方能确认"本来到底有没有"。</p>
     *
     * @param name 缓存名（namespace）
     * @return 被移除的缓存；不存在返回 {@code null}
     */
    public Cache unregister(String name) {
        return caches.remove(name);
    }
}
