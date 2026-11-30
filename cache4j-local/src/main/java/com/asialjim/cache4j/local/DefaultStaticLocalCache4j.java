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
    private final BoundedMap4j<String, LocalEntry<V>> boundedMap4j;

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
        int capacity = Optional.ofNullable(cacheStrategy.localMaxSize()).map(Supplier::get).orElse(10_000L).intValue();
        boundedMap4j = BoundedMap4j.lru(capacity);
    }

    @Override
    protected void delete(String key, CacheStrategy strategy) {
        boundedMap4j.remove(key);
    }

    @Override
    public CacheStrategy getCacheStrategy() {
        return this.cacheStrategy;
    }

    @Override
    public V get(Cache4jKey key, Supplier<V> valueLoader, CacheStrategy strategySnapshot) {
        Lookup<V> lookup = this.lookup(key, strategySnapshot);
        if (!lookup.isMiss())
            // 命中（含负副本）直接返回，不再回源
            return lookup.optional().orElse(null);
        if (valueLoader == null)
            return null;

        V value = valueLoader.get();
        // 回源结果写回中央：下一次其它节点/本节点的请求就不必再穿透
        put(key, value, strategySnapshot);
        return value;
    }

    @Override
    public Lookup<V> lookup(Cache4jKey key, CacheStrategy strategySnapshot) {
        return lookup(key.key(), strategySnapshot);
    }

    private Lookup<V> lookup(String key, CacheStrategy strategySnapshot) {
        LocalEntry<V> local = this.boundedMap4j.get(key);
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
        Long version = super.version(key.key(), strategySnapshot);
        LocalEntry<V> entry = new LocalEntry<>(version, strategySnapshot.expireAt(value), value);
        this.boundedMap4j.put(key.key(),entry);
    }

    @Override
    public void putSync(Cache4jKey key, V value, CacheStrategy strategySnapshot) {
        // 不需要额外同步：底层 BoundedMap4j.put 已经加锁。
        // 之前的 synchronized (key.key()) 既多余又危险——锁的是 String，
        // 内容相同但不是同一实例时根本不互斥，等于给自己一个"已同步"的错觉。
        put(key, value, strategySnapshot);
    }

    @Override
    public void evict(Cache4jKey key, CacheStrategy strategySnapshot) {
        this.boundedMap4j.remove(key.key());
    }

    @Override
    public void clear(CacheStrategy strategySnapshot) {
        this.boundedMap4j.clear();
    }
}
