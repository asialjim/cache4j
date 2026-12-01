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

package com.asialjim.cache4j.local.caffeine;

import com.asialjim.cache4j.Cache4jKey;
import com.asialjim.cache4j.Cache4jKeyVersion;
import com.asialjim.cache4j.Cache4jKeyVersionDetector;
import com.asialjim.cache4j.Lookup;
import com.asialjim.cache4j.level.StaticLocalCache4j;
import com.asialjim.cache4j.local.AbstractStaticLocalCache4j;
import com.asialjim.cache4j.strategy.CacheStrategy;
import lombok.extern.slf4j.Slf4j;

import java.util.Objects;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Supplier;

/**
 * {@code STATIC} 策略的 Caffeine 实现。
 *
 * <p>STATIC 的语义是"本地优先"：本地命中直接返回，未命中查中央并回填，本地有容量与 TTL 淘汰。
 * 因此<strong>读和写都会落到本地</strong>（与 {@code DYNAMIC} 相反——那边只允许读路径回填）。</p>
 *
 * <p>版本管理（版本表、分区索引、对账）全部继承自
 * {@link AbstractStaticLocalCache4j}→{@code AbstractVersionedLocalCache4j}，
 * 本类只负责"怎么存"。</p>
 *
 * @param <V> 值类型
 * @author Asial Jim
 */
@Slf4j
public class CaffeineStaticLocalCache4j<V> extends AbstractStaticLocalCache4j<V> {
    public static StaticLocalCache4j.Provider provider(Cache4jKeyVersionDetector versionDetector) {
        return new Provider() {
            @Override
            public <V> StaticLocalCache4j<V> provide(CacheStrategy strategy) {
                return new CaffeineStaticLocalCache4j<>(strategy, versionDetector);
            }
        };
    }

    private final CacheStrategy strategy;
    /**
     * 副本容器。
     *
     * <p>不是 final：Caffeine 的 {@code maximumSize} 与 {@code expireAfterWrite} 都是
     * 建的时候传进去的，策略的容量或 TTL 变了只能换一个新实例。</p>
     */
    private final AtomicReference<CaffeineStore4j<V>> storage = new AtomicReference<>();

    /**
     * @param strategy        缓存策略
     * @param versionDetector 中央版本探测器
     */
    public CaffeineStaticLocalCache4j(CacheStrategy strategy, Cache4jKeyVersionDetector versionDetector) {
        super(versionDetector);
        this.strategy = strategy;
        this.storage.set(new CaffeineStore4j<>(strategy, key -> whenLocalCacheExpired(key, strategy)));
        markStorageBuilt(strategy);
    }

    @Override
    public CacheStrategy getCacheStrategy() {
        return strategy;
    }

    // ------------------------------------------------------------------ StrategyCache4j

    @Override
    public Lookup<V> lookup(Cache4jKey key, CacheStrategy strategySnapshot) {
        ensureStorageUpToDate(strategySnapshot);
        Lookup<V> load = storage().load(versioned(key, strategySnapshot));
        log.debug("[{}]-{}-{}", "Caffeine静态缓存", "读Key=" + key.localKey() + "缓存", (load.isMiss() ? "未命中" : "命中"));
        return load;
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
     * <p>STATIC 未命中就回填（含负副本），保证下一次读命中。
     * 版本优先用回源方给的——与 {@code putWithRevision} 用的是同一个入口，
     * 所以"回源写入"和"调用方写入"在版本来源上不会分叉。</p>
     *
     * @param key      key
     * @param loader   回源动作
     * @param strategy 策略
     * @return 三态结果
     */
    @Override
    public Lookup<V> getWithRevision(Cache4jKey key, Supplier<Lookup<V>> loader, CacheStrategy strategy) {
        ensureStorageUpToDate(strategy);
        Lookup<V> local = lookup(key, strategy);
        if (!local.isMiss()) {
            return local;
        }
        if (loader == null) {
            return Lookup.miss();
        }
        Lookup<V> loaded = loader.get();
        Long revision = versionOf(loaded);
        if (revision != null && revision > 0L) {
            putWithRevision(key, loaded.optional().orElse(null), revision, strategy);
        } else {
            Cache4jKey versioned = versioned(key, strategy);
            if (loaded.optional().isEmpty()) {
                storage().storeNegative(versioned);
            } else {
                storage().store(versioned, loaded.optional().orElse(null));
            }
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
    public void put(Cache4jKey key, V value, CacheStrategy strategySnapshot) {
        ensureStorageUpToDate(strategySnapshot);
        log.debug("[{}]-{}-{}", "Caffeine静态缓存", "写Key=" + key.localKey() + "缓存", (Objects.nonNull(value) ? "正副本" : "负副本"));
        Cache4jKey versioned = versioned(key, strategySnapshot);
        if (value == null) {
            storage().storeNegative(versioned);
        } else {
            storage().store(versioned, value);
        }
    }

    /**
     * 用中央给的版本写本地。
     *
     * <p>本实现把版本拼进 {@code localKey}——版本一变 key 就变，旧副本自然不命中。
     * 所以这里必须用<b>给定的</b> revision 去拼，而不是走 {@code versioned(...)}
     * 再去查一次：查出来的可能是别的节点刚写的新版本，与这次写入的值并不对应。</p>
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
        Cache4jKey given = new Cache4jKey(key.namespace(), key.key(),
                Cache4jKeyVersion.defaultValueOf(key.key(), () -> revision));
        if (value == null) {
            storage().storeNegative(given);
        } else {
            storage().store(given, value);
        }
    }

    @Override
    public void putSync(Cache4jKey key, V value, CacheStrategy strategySnapshot) {
        ensureStorageUpToDate(strategySnapshot);
        // STATIC 的 put 本来就是同步写本地，两者等价
        put(key, value, strategySnapshot);
    }

    @Override
    public void evict(Cache4jKey key, CacheStrategy strategySnapshot) {
        ensureStorageUpToDate(strategySnapshot);
        delete(key.key(), strategySnapshot);
    }

    @Override
    public void clear(CacheStrategy strategySnapshot) {
        ensureStorageUpToDate(strategySnapshot);
        storage().clear();
    }

    // ------------------------------------------------------------------ 父类钩子

    @Override
    protected void delete(String key, CacheStrategy strategySnapshot) {
        ensureStorageUpToDate(strategySnapshot);
        storage().delete(key);
    }

    /**
     * 取当前容器。
     *
     * @return 容器
     */
    private CaffeineStore4j<V> storage() {
        return this.storage.get();
    }

    /**
     * 策略版本变了：换一个新 Caffeine 容器。
     *
     * <p>新实例按新策略的容量与 TTL 建，旧副本随旧实例一起丢弃——
     * 那是唯一能让"改配置生效"的办法，Caffeine 的这两项都没有运行时修改接口。</p>
     *
     * @param strategy 新策略
     */
    @Override
    protected void rebuildStorage(CacheStrategy strategy) {
        this.storage.set(new CaffeineStore4j<>(strategy, key -> whenLocalCacheExpired(key, strategy)));
    }

    /**
     * 把逻辑 key 换成带版本的 key。
     *
     * <p>版本进 key 是本层唯一的失效机制：版本一变，拼出来的 {@code localKey} 就变，
     * 旧副本<b>自然</b>不再命中，不需要遍历清理。</p>
     *
     * <h2>版本从哪取：优先 key 上带的</h2>
     * <p>带版本的 key 是本次读<b>刚从中央同步回来</b>的那个版本，用它写副本，
     * "副本的版本"与"读的那一刻中央的版本"天然一致。</p>
     *
     * <p>反过来如果一律查本地版本表，会出现这种情况：首次写入时本地表还是空的
     * （版本算作 0），等第一次对账把中央的版本 1 同步下来，同一个逻辑 key 拼出的
     * localKey 就从 {@code ...:0} 变成 {@code ...:1}——<b>数据根本没变，副本却失效了</b>。
     * 那等于每个对账周期清空一次缓存。</p>
     *
     * <p>key 上没带版本时才回落本地版本表，与
     * {@code DefaultDynamicLocalCache4j#currentVersion} 的优先级保持一致。</p>
     *
     * @param key   逻辑 key
     * @param strategySnapshot 策略快照
     * @return 带版本的 key；两处都取不到版本时返回入参
     */
    private Cache4jKey versioned(Cache4jKey key, CacheStrategy strategySnapshot) {
        Long fromKey = key.versionSupplier() == null ? null : key.versionSupplier().get();
        if (fromKey != null) {
            return new Cache4jKey(key.namespace(), key.key(),
                    Cache4jKeyVersion.defaultValueOf(key.key(), () -> fromKey));
        }
        Cache4jKeyVersion version = keyVersion(key.key(), strategySnapshot);
        //noinspection ConstantValue
        if (Objects.isNull(version)) {
            return key;
        }
        return new Cache4jKey(key.namespace(), key.key(), version);
    }

    /**
     * 本地当前条目数的估算值（观测用）。
     *
     * <p>取 Caffeine 的估算而非精确值：精确计数要在每次读写上加同步，
     * 而这个数字只用来观察容量够不够，不值得为它付代价。STATIC 策略下它还会包含
     * 尚未被 TTL 清掉的条目。</p>
     *
     * @return 估算条目数
     */
    @SuppressWarnings("unused")
    public long estimatedSize() {
        return storage().estimatedSize();
    }

    @Override
    public String toString() {
        return "CaffeineStaticLocalCache4j{namespace=" + strategy.namespace() + '}';
    }
}
