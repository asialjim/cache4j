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

package com.asialjim.cache4j.level;

import com.asialjim.cache4j.*;
import com.asialjim.cache4j.strategy.CacheStrategy;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.function.Supplier;

/**
 * 缓存门面：把本地层与中央层编排成一个缓存。
 *
 * <h2>读的顺序</h2>
 * <pre>
 * 本地命中？ --是--> 返回（含负副本）
 *   |否
 *   v
 * 中央（带请求合并）-> 回源 -> 写回中央 -> 按策略回填本地
 * </pre>
 * <p>本地命中就不再碰中央，这是本地缓存存在的全部意义。本地未命中时进入中央层的
 * 合并通道：同一个 key 只有一个线程真正回源，其余等它的结果。</p>
 *
 * <h2>写的顺序（与读相反）</h2>
 * <pre>
 * 先写中央并拿到版本 --> 再用这个版本写本地
 * </pre>
 * <p>顺序不能反：中央是权威，本地只是它的副本。先写本地再写中央，中途失败就会留下
 * "本地有新值、中央还是旧值"的分裂状态，而别的节点读到的仍是旧的。</p>
 *
 * <p>版本必须来自中央的写入返回值，不能写完再查——查到的可能已是别人更新的版本，
 * 本地就会拿着<b>这次的值</b>配<b>别人的版本</b>，对账时自认为新鲜。</p>
 *
 * <h2>写本地写什么，由策略决定</h2>
 * <p>门面只负责"把版本传下去"，具体行为由 {@link LocalCache4j#putWithRevision} 自己判断：
 * {@code NONE} 什么都不写、{@code STATIC} 写版本表和副本、{@code DYNAMIC} 先判热点再决定。
 * 编排层不该知道这些差异。</p>
 *
 * @param <K> key 类型
 * @param <V> 值类型
 * @author Asial Jim
 */
public final class Cache4jImpl<K, V> implements StrategyCache4j<K, V> {
    private static final Logger log = LoggerFactory.getLogger(Cache4jImpl.class);
    private final CacheStrategy cacheStrategy;
    private final KeyEncoder keyEncoder;
    private final MixedLocalCache4j<V> localCache4j;
    private final CentralCache4j<V> centralCache4j;

    public Cache4jImpl(CacheStrategy cacheStrategy,
                       KeyEncoder keyEncoder,
                       StaticLocalCache4j.Provider staticLocalCacheProvider,
                       DynamicLocalCache4j.Provider dynamicLocalCacheProvider,
                       CentralCache4j.Provider centralCache4jProvider) {
        this.cacheStrategy = cacheStrategy;
        this.keyEncoder = keyEncoder;
        this.localCache4j = new MixedLocalCache4j<>(cacheStrategy, staticLocalCacheProvider, dynamicLocalCacheProvider);
        this.centralCache4j = centralCache4jProvider.provide(cacheStrategy);
    }

    @Override
    public CacheStrategy getCacheStrategy() {
        return this.cacheStrategy;
    }

    @Override
    public Lookup<V> get(K key, Supplier<V> valueLoader, CacheStrategy strategySnapshot) {
        Cache4jKey cacheKey = this.key(key, strategySnapshot);
        // 走 getWithRevision 而不是 get：中央回源时会把版本带出来，
        // 本地层拿着这个版本写副本，"值与版本同源"，对账才有可靠依据。
        return this.localCache4j.getWithRevision(
                cacheKey,
                () -> this.centralCache4j.get(
                        cacheKey,
                        valueLoader,
                        strategySnapshot
                ),
                strategySnapshot);
    }

    @Override
    public Lookup<V> lookup(K key, CacheStrategy strategySnapshot) {
        Cache4jKey cacheKey = this.key(key, strategySnapshot);
        // 本地副本
        Lookup<V> localLookUp = this.localCache4j.lookup(cacheKey, strategySnapshot);

        // 本地存在缓存,直接返回
        // 如果缓存策略不允许空值缓存，但确实本地查询到的缓存为空时，应当相应Lookup.Miss
        if (!localLookUp.isMiss()) {
            log.debug("[{}]-{}-{}", "缓存门面","读缓存","本地缓存命中");
            return localLookUp;
        }
        log.debug("[{}]-{}-{}", "缓存门面","读缓存","本地缓存Miss");

        // 中央缓存副本
        Lookup<V> centralLookup = this.centralCache4j.lookup(cacheKey, strategySnapshot);
        // 中央缓存命中
        if (!centralLookup.isMiss()) {
            log.debug("[{}]-{}-{}", "缓存门面","读缓存","中央缓存命中");
            V value = centralLookup.optional().orElse(null);
            // 如果缓存策略明确不允许缓存空值，则不应存储数据
            this.localCache4j.put(cacheKey, value, strategySnapshot);
        }

        return centralLookup;
    }

    /**
     * 写入：先写中央并拿到版本，再用<b>同一个版本</b>更新本地。
     *
     * <h2>为什么本地不再简单失效</h2>
     * <p>原先的做法是"写中央 + 让本地失效"，下一次读必然回源一次。改成直接带着
     * 版本写本地之后，写完立刻就能读到新值，省掉那一次必然的回源。</p>
     *
     * <h2>版本为什么必须来自中央的返回值</h2>
     * <p>如果写完再单独去查一次版本，中间可能已被别的节点写入了更新的版本，
     * 本地就会拿着<b>这次的值</b>配<b>别人的版本</b>——对账时自认为新鲜，
     * 直到下个周期才发现，属于最难排查的一类不一致。</p>
     *
     * <h2>什么情况下不更新本地</h2>
     * <p>中央返回 {@code 0} 表示写入没成功（中央不可用且已按 failOpen 降级）。
     * 这时<b>不</b>碰本地：中央都没落下去，本地却更新了，就会出现
     * "只有本节点能看到的新值"，多节点下必然读出不一致。</p>
     *
     * <p>至于各策略具体写不写、写什么，交给
     * {@link com.asialjim.cache4j.level.LocalCache4j#putWithRevision} 自己判断——
     * 编排层只负责"把版本传下去"。</p>
     *
     * @param key   key
     * @param value 值；{@code null} 表示"确认不存在"
     */
    @Override
    public void put(K key, V value, CacheStrategy strategySnapshot) {
        Cache4jKey cacheKey = this.key(key, strategySnapshot);
        long revision = centralCache4j.putAndGetRevision(cacheKey, value, strategySnapshot);
        if (revision == 0L) {
            log.warn("[{}]-{}-{}", "缓存门面", "写缓存",
                    "ns=" + cacheKey.namespace() + " 中央未写入（failOpen 降级），跳过本地更新");
            return;
        }
        localCache4j.putWithRevision(cacheKey, value, revision, strategySnapshot);
        log.debug("[{}]-{}-{}", "缓存门面", "写缓存",
                "ns=" + cacheKey.namespace() + " key=" + cacheKey.key() + " rev=" + revision);
    }

    /**
     * 同步写入：与 {@link #put} 语义相同，只是要求中央写完才返回。
     *
     * <p>两者现在实现一致——因为 {@code put} 也需要版本的返回值，而拿版本这件事
     * 本身就要求同步。保留这个方法名是为了让调用方能<b>表达意图</b>：
     * "我接下来要立刻读它，别给我排队"。</p>
     *
     * @param key   key
     * @param value 值；{@code null} 表示"确认不存在"
     */
    @Override
    public void putSync(K key, V value, CacheStrategy strategySnapshot) {
        put(key, value, strategySnapshot);
    }


    /**
     * 仅当 key 不存在时写入，走中央的原子条件写。
     *
     * <h2>为什么必须覆写</h2>
     * <p>接口给的默认实现是"先查再写"，两步之间别的线程可能已经写进去了——
     * 两个线程都会判定为不存在，后者静默覆盖前者。这里把判定下沉到存储侧的
     * 单条脚本里，"我是第一个"才是真的。</p>
     *
     * <h2>本地怎么处理</h2>
     * <p>中央写成功后才写本地，用的是中央返回的版本。本地不需要再做条件判断：
     * 中央是权威，本地只是它的副本，覆盖自己的旧副本无害。</p>
     */
    @Override
    public Lookup<V> putIfAbsent(K key, V value, CacheStrategy strategySnapshot) {
        Cache4jKey cacheKey = this.key(key, strategySnapshot);
        Lookup<V> existing = centralCache4j.putIfAbsent(cacheKey, value, strategySnapshot);
        if (!existing.isMiss()) {
            // 中央已经有了：把它同步到本地，让下一次读能命中
            existing.optional().ifPresent(v -> localCache4j.put(cacheKey, v, strategySnapshot));
            log.debug("[{}]-{}-{}", "缓存门面", "条件写",
                    "ns=" + cacheKey.namespace() + " key=" + cacheKey.key() + " 已存在，未写入");
            return existing;
        }
        // 中央写入成功（或降级忽略）：本地按策略落一份
        localCache4j.put(cacheKey, value, strategySnapshot);
        log.debug("[{}]-{}-{}", "缓存门面", "条件写",
                "ns=" + cacheKey.namespace() + " key=" + cacheKey.key() + " 写入成功");
        return Lookup.miss();
    }

    @Override
    public void evict(K key, CacheStrategy strategySnapshot) {
        Cache4jKey cacheKey = this.key(key, strategySnapshot);
        this.centralCache4j.evict(cacheKey, strategySnapshot);
        this.localCache4j.evict(cacheKey, strategySnapshot);
    }

    @Override
    public void clear(CacheStrategy strategySnapshot) {
        this.centralCache4j.clear(strategySnapshot);
        this.localCache4j.clear(strategySnapshot);
    }

    private void evictLocal(Cache4jKey key, CacheStrategy strategySnapshot) {
        this.localCache4j.evict(key, strategySnapshot);
    }

    private Cache4jKey key(K key, CacheStrategy cacheStrategySnapshot) {
        String keyString = keyEncoder.encode(key);
        return new Cache4jKey(cacheStrategySnapshot.namespace(), keyString, localCache4j.keyVersion(keyString, cacheStrategySnapshot));
    }
}
