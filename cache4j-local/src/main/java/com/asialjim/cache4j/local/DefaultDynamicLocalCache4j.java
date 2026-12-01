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

import com.asialjim.cache4j.Cache4jHotKeyDetector;
import com.asialjim.cache4j.Cache4jKey;
import com.asialjim.cache4j.Cache4jKeyVersionDetector;
import com.asialjim.cache4j.Lookup;
import com.asialjim.cache4j.level.DynamicLocalCache4j;
import com.asialjim.cache4j.strategy.CacheStrategy;

import java.util.Objects;
import java.util.Optional;
import java.util.function.Supplier;

/**
 * DYNAMIC 策略的默认本地实现：只有热 key 才占本地空间。
 *
 * <p>与 {@link DefaultStaticLocalCache4j} 的差别在于"谁有资格进本地"：
 * STATIC 读到就存，DYNAMIC 要等热度判定通过才存。判断依据来自
 * {@link AbstractDynamicLocalCache4j} 的滑动窗口与本地草图，配合中央热度探测器校准。</p>
 *
 * <h2>为什么它需要两个探测器</h2>
 * <p>版本探测器决定"手里的副本还新不新鲜"，热度探测器决定"这个 key 配不配占本地"。
 * 两者职责不重叠，缺任何一个 DYNAMIC 都跑不起来。</p>
 */
public final class DefaultDynamicLocalCache4j<V> extends AbstractDynamicLocalCache4j<V> {
    private final CacheStrategy cacheStrategy;
    private final BoundedMap4j<String, LocalEntry<V>> boundedMap4j;

    public static DynamicLocalCache4j.Provider provider(
            Cache4jKeyVersionDetector versionDetector, Cache4jHotKeyDetector hotKeyDetector
    ) {
        return new DynamicLocalCache4j.Provider() {
            @Override
            public <V> DynamicLocalCache4j<V> provide(CacheStrategy strategy) {
                return new DefaultDynamicLocalCache4j<V>(strategy, versionDetector, hotKeyDetector);
            }
        };
    }

    /**
     * @param versionDetector 中央版本探测器
     * @param hotKeyDetector  中央热 key 探测器；{@code null} 表示 {@code coordination=LOCAL}
     */
    public DefaultDynamicLocalCache4j(CacheStrategy cacheStrategy,
                                      Cache4jKeyVersionDetector versionDetector,
                                      Cache4jHotKeyDetector hotKeyDetector) {
        super(versionDetector, hotKeyDetector);
        this.cacheStrategy = cacheStrategy;
        int capacity = Optional.ofNullable(cacheStrategy.localMaxSize()).map(Supplier::get).orElse(10_000L).intValue();
        boundedMap4j = BoundedMap4j.lru(capacity);
    }

    @Override
    protected Lookup<V> load(Cache4jKey key) {
        LocalEntry<V> local = this.boundedMap4j.get(key.key());
        if (Objects.isNull(local))
            return Lookup.miss();
        if (local.expired(System.currentTimeMillis()))
            return Lookup.miss();

        // 走父类的版本表，而不是 key 上那次构造期的取值：
        // Cache4jKey 可能被复用，它带的版本是"构造那一刻"的快照，
        // 拿它比对等于永远在看过去——对账就白做了。
        long version = local.version();
        Long currentVersion = super.version(key.key(), getCacheStrategy());
        if (Objects.equals(currentVersion, version)) {
            return local.negative() ? Lookup.negative(version) : Lookup.hit(version, local.value());
        }
        return Lookup.miss();
    }

    @Override
    protected void store(Cache4jKey key, V value) {
        long version = currentVersion(key);
        LocalEntry<V> entry = new LocalEntry<>(version, getCacheStrategy().expireAt(value), value);
        this.boundedMap4j.put(key.key(), entry);
    }

    @Override
    protected void storeNegative(Cache4jKey key) {
        long version = currentVersion(key);
        LocalEntry<V> entry = new LocalEntry<>(version, getCacheStrategy().expireAt(null), null);
        this.boundedMap4j.put(key.key(), entry);
    }

    /**
     * 取这个 key 当前应记的版本。
     *
     * <h2>为什么优先取 key 上带的</h2>
     * <p>带版本的 key 是本次读<b>刚从中央同步回来的</b>那个版本——用它写下副本，
     * "副本的版本"与"读的那一刻中央的版本"天然一致，不会出现"拿 A 时刻的数据
     * 配 B 时刻的版本"这种让对账永远对不上的组合。</p>
     *
     * <h2>回落版本表</h2>
     * <p>key 上没带版本时（不走中央的路径、或版本未知）才查本地版本表。
     * 都取不到就给 0，与 {@code AbstractVersionedLocalCache4j#version} 的兜底一致。</p>
     *
     * @param key 带版本的 key
     * @return 当前版本；未知时为 0
     */
    private long currentVersion(Cache4jKey key) {
        Long fromKey = key.versionSupplier() == null ? null : key.versionSupplier().get();
        if (fromKey != null) {
            return fromKey;
        }
        Long fromTable = super.version(key.key(), getCacheStrategy());
        return fromTable == null ? 0L : fromTable;
    }

    @Override
    protected void clearStorage() {
        this.boundedMap4j.clear();
    }

    @Override
    protected void delete(String key, CacheStrategy strategy) {
        this.boundedMap4j.remove(key);
    }

    @Override
    public CacheStrategy getCacheStrategy() {
        return this.cacheStrategy;
    }
}
