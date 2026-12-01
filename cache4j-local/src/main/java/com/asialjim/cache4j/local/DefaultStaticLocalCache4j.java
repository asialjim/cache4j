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

package com.asialjim.cache4j.local;

import com.asialjim.cache4j.Cache4jKey;
import com.asialjim.cache4j.Cache4jKeyVersionDetector;
import com.asialjim.cache4j.Lookup;
import com.asialjim.cache4j.level.StaticLocalCache4j;
import com.asialjim.cache4j.strategy.CacheStrategy;

import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Supplier;

/**
 * STATIC 策略的默认本地实现：用一个容量有界的 map 装副本。
 *
 * <p>容量取自策略的 {@code localMaxSize}。超限后按访问顺序淘汰最久未用的条目——
 * 在 STATIC 语义下这是兜底而不是常态：真到了频繁淘汰的地步，说明这个 namespace
 * 不该用 STATIC，而该换成 DYNAMIC 或干脆放大容量。</p>
 *
 * <p>通过 {@link #provider} 暴露工厂，让上层按 namespace 的策略现建实例，
 * 而不是让本类自己去读策略。</p>
 */
public final class DefaultStaticLocalCache4j<V> extends AbstractStaticLocalCache4j<V> {
    private final CacheStrategy cacheStrategy;

    /**
     * 副本容器。
     *
     * <p>不是 final：策略的容量变了必须换一个新容器——{@code BoundedMap4j} 的容量
     * 是构造时定的，改不了。</p>
     */
    private final AtomicReference<BoundedMap4j<String, LocalEntry<V>>> storage = new AtomicReference<>();

    public static StaticLocalCache4j.Provider provider(Cache4jKeyVersionDetector centralCache4jKeyVersionDetector){
        return new Provider() {
            @Override
            public <V> StaticLocalCache4j<V> provide(CacheStrategy strategy) {
                return new DefaultStaticLocalCache4j<>(strategy, centralCache4jKeyVersionDetector);
            }
        };
    }

    public DefaultStaticLocalCache4j(CacheStrategy cacheStrategy, Cache4jKeyVersionDetector centralCache4jKeyVersionDetector) {
        super(centralCache4jKeyVersionDetector);
        this.cacheStrategy = cacheStrategy;
        this.storage.set(newStorage(cacheStrategy));
        markStorageBuilt(cacheStrategy);
    }

    /**
     * 按策略建一个新容器。
     *
     * @param strategy 策略
     * @return 按 {@code localMaxSize} 定容量的 LRU 容器
     */
    private static <V> BoundedMap4j<String, LocalEntry<V>> newStorage(CacheStrategy strategy) {
        int capacity = Optional.ofNullable(strategy.localMaxSize())
                .map(Supplier::get).orElse(10_000L).intValue();
        return BoundedMap4j.lru(capacity);
    }

    /**
     * 取当前容器。
     *
     * @return 容器
     */
    private BoundedMap4j<String, LocalEntry<V>> storage() {
        return this.storage.get();
    }

    /**
     * 策略版本变了：换一个按新容量建的空容器。
     *
     * <p>旧副本一律丢弃——它们是按旧策略的 TTL 与容量放进去的，留着只会让行为难以解释。</p>
     *
     * @param strategy 新策略
     */
    @Override
    protected void rebuildStorage(CacheStrategy strategy) {
        this.storage.set(newStorage(strategy));
    }

    @Override
    protected void delete(String key, CacheStrategy strategy) {
        ensureStorageUpToDate(strategy);
        this.storage().remove(key);
    }

    @Override
    public CacheStrategy getCacheStrategy() {
        return this.cacheStrategy;
    }

    @Override
    public Lookup<V> get(Cache4jKey key, Supplier<V> valueLoader, CacheStrategy strategySnapshot) {
        ensureStorageUpToDate(strategySnapshot);
        return getWithRevision(key,
                valueLoader == null ? null : () -> Lookup.hit(null, valueLoader.get()),
                strategySnapshot);
    }

    /**
     * 读，回源通道带版本。
     *
     * <p>STATIC 的规矩是"读到就存本地"，所以这里不做准入判定，直接回填。
     * 版本优先用回源方给的——那是这份值真实对应的版本；
     * 给不出才退回 {@code versioned} 自己算。</p>
     *
     * @param key      key
     * @param loader   回源动作
     * @param strategy 策略
     * @return 三态结果
     */
    @Override
    public Lookup<V> getWithRevision(Cache4jKey key, Supplier<Lookup<V>> loader, CacheStrategy strategy) {
        ensureStorageUpToDate(strategy);
        Lookup<V> lookup = this.lookup(key, strategy);
        if (!lookup.isMiss()) {
            // 命中（含负副本）直接返回，不再回源
            return lookup;
        }
        if (loader == null) {
            return Lookup.miss();
        }
        // 中央提供的
        Lookup<V> loaded = loader.get();
        Long revision = versionOf(loaded);
        if (revision != null && revision > 0L) {
            putWithRevision(key, loaded.optional().orElse(null), revision, strategy);
        } else {
            put(key, loaded.optional().orElse(null), strategy);
        }
        return loaded;
    }

    /**
     * 取三态结果里的版本号。
     *
     * @param lookup 三态结果
     * @return 版本；未知时为 {@code null}
     */
    private static <V> Long versionOf(Lookup<V> lookup) {
        if (lookup instanceof Lookup.Hit<V> hit) {
            return hit.version();
        }
        if (lookup instanceof Lookup.Negative<V> negative) {
            return negative.version();
        }
        return null;
    }

    @Override
    public Lookup<V> lookup(Cache4jKey key, CacheStrategy strategySnapshot) {
        ensureStorageUpToDate(strategySnapshot);
        return lookup(key.key(), strategySnapshot);
    }

    private Lookup<V> lookup(String key, CacheStrategy strategySnapshot) {
        LocalEntry<V> local = this.storage().get(key);
        if (Objects.isNull(local))
            return Lookup.miss();
        if (local.expired(System.currentTimeMillis()))
            return Lookup.miss();

        long version = local.version();
        Long centralVersion = super.version(key, strategySnapshot);

        // centralVersion == 0 有两种来源，这里都按"版本未知、不参与比对"处理：
        //   ① 版本表还没建（刚启动、还没对过账）；
        //   ② 装配的是 UnUsableCentralKeyVersionDetector4j（纯本地部署）。
        // 代价是"中央确实删除了该 key"也会被当成未知——那种情况下本地副本会多活
        // 一个 localTtl 周期。对缓存来说，短暂脏读好过启动初期全部 miss。
        //noinspection DuplicatedCode
        boolean available = Objects.equals(centralVersion, 0L) || Objects.equals(version, centralVersion);
        if (available) {
            V value = local.value();
            if (Objects.nonNull(value))
                return Lookup.hit(version, local.value());
            return Lookup.negative(version);
        }
        return Lookup.miss();
    }

    @Override
    public void put(Cache4jKey key, V value, CacheStrategy strategySnapshot) {
        ensureStorageUpToDate(strategySnapshot);
        Long version = super.version(key.key(), strategySnapshot);
        LocalEntry<V> entry = new LocalEntry<>(version, strategySnapshot.expireAt(value), value);
        this.storage().put(key.key(), entry);
    }

    /**
     * 用中央给的版本写本地。
     *
     * <p>本实现把版本存在 {@link LocalEntry} 里，而不是拼进 map 的 key——
     * 所以写的时候直接把 {@code revision} 放进 entry 即可，不需要重新查版本。</p>
     *
     * <p>版本表也要记：对账是拿"本地版本表"与"中央版本表"比，
     * 只写副本不写表，下次对账会认为本地这个 key 版本未知（0），从而白回源一次。</p>
     *
     * @param key      key
     * @param value    值；{@code null} 表示负副本
     * @param revision 中央写入产生的版本
     * @param strategy 策略
     */
    @Override
    public void putWithRevision(Cache4jKey key, V value, long revision, CacheStrategy strategy) {
        ensureStorageUpToDate(strategy);
        recordVersion(key.key(), revision, strategy);
        LocalEntry<V> entry = new LocalEntry<>(revision, strategy.expireAt(value), value);
        this.storage().put(key.key(), entry);
    }

    @Override
    public void putSync(Cache4jKey key, V value, CacheStrategy strategySnapshot) {
        ensureStorageUpToDate(strategySnapshot);
        // 不需要额外同步：底层 BoundedMap4j.put 已经加锁。
        // 之前的 synchronized (key.key()) 既多余又危险——锁的是 String，
        // 内容相同但不是同一实例时根本不互斥，等于给自己一个"已同步"的错觉。
        put(key, value, strategySnapshot);
    }

    @Override
    public void evict(Cache4jKey key, CacheStrategy strategySnapshot) {
        ensureStorageUpToDate(strategySnapshot);
        this.storage().remove(key.key());
    }

    @Override
    public void clear(CacheStrategy strategySnapshot) {
        ensureStorageUpToDate(strategySnapshot);
        this.storage().clear();
    }
}
