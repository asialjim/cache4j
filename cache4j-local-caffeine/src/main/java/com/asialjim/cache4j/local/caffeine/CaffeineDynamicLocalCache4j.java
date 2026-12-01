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

import com.asialjim.cache4j.Cache4jHotKeyDetector;
import com.asialjim.cache4j.Cache4jKey;
import com.asialjim.cache4j.Cache4jKeyVersionDetector;
import com.asialjim.cache4j.Lookup;
import com.asialjim.cache4j.level.DynamicLocalCache4j;
import com.asialjim.cache4j.local.AbstractDynamicLocalCache4j;
import com.asialjim.cache4j.strategy.CacheStrategy;

import java.util.concurrent.atomic.AtomicReference;

/**
 * {@code DYNAMIC} 策略的 Caffeine 实现。
 *
 * <p>热 key 准入、升降温、上报、版本对账<strong>全部</strong>在
 * {@link AbstractDynamicLocalCache4j} 里，本类只提供四件事：</p>
 * <ul>
 *   <li>{@link #load} —— 从 Caffeine 读</li>
 *   <li>{@link #store} / {@link #storeNegative} —— 写 Caffeine（<strong>只会被读路径的回填调用</strong>）</li>
 *   <li>{@link #clearStorage} / {@link #delete} —— 清空与单条删除</li>
 * </ul>
 *
 * <p>注意 {@code put} / {@code putSync} 在父类里是 {@code final} 空实现——
 * {@code DYNAMIC} 下写不落本地，本地副本的唯一来源是读路径回填。</p>
 *
 * @param <V> 值类型
 * @author Asial Jim
 */
public class CaffeineDynamicLocalCache4j<V> extends AbstractDynamicLocalCache4j<V> {
    public static DynamicLocalCache4j.Provider provider(
            Cache4jKeyVersionDetector versionDetector,
            Cache4jHotKeyDetector hotKeyDetector
    ) {
        return new Provider() {

            @Override
            public <V> DynamicLocalCache4j<V> provide(CacheStrategy strategy) {
                return new CaffeineDynamicLocalCache4j<>(strategy, versionDetector, hotKeyDetector);
            }
        };
    }

    private final CacheStrategy strategy;
    /**
     * 副本容器。
     *
     * <p>不是 final：容量与 TTL 变了必须换新实例。</p>
     */
    private final AtomicReference<CaffeineStore4j<V>> storage = new AtomicReference<>();

    /**
     * @param strategy        缓存策略
     * @param versionDetector 中央版本探测器
     * @param hotKeyDetector  中央热 key 探测器；{@code null} 表示 {@code coordination=LOCAL}
     */
    public CaffeineDynamicLocalCache4j(CacheStrategy strategy,
                                       Cache4jKeyVersionDetector versionDetector,
                                       Cache4jHotKeyDetector hotKeyDetector) {
        super(versionDetector, hotKeyDetector);
        this.strategy = strategy;
        this.storage.set(new CaffeineStore4j<>(strategy, key -> whenLocalCacheExpired(key, strategy)));
        markStorageBuilt(strategy);
    }

    @Override
    public CacheStrategy getCacheStrategy() {
        return strategy;
    }

    // ------------------------------------------------------------------ 存储钩子

    @Override
    protected Lookup<V> load(Cache4jKey key) {
        return storage().load(key);
    }

    @Override
    protected void store(Cache4jKey key, V value) {
        storage().store(key, value);
    }

    @Override
    protected void storeNegative(Cache4jKey key) {
        storage().storeNegative(key);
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
     * @param strategy 新策略
     */
    @Override
    protected void rebuildStorage(CacheStrategy strategy) {
        super.rebuildStorage(strategy);
        this.storage.set(new CaffeineStore4j<>(strategy, key -> whenLocalCacheExpired(key, strategy)));
    }

    @Override
    protected void clearStorage() {
        storage().clear();
    }

    @Override
    protected void delete(String key, CacheStrategy strategySnapshot) {
        storage().delete(key);
    }

    /**
     * 本地当前条目数的估算值（观测用）。
     *
     * <p>取 Caffeine 的估算而非精确值：精确计数要在每次读写上加同步，
     * 而这个数字只用来观察容量够不够，不值得为它付代价。DYNAMIC 策略下它还会包含
     * 尚未被 TTL 清掉的条目。</p>
     *
     * @return 估算条目数
     */
    public long estimatedSize() {
        return storage().estimatedSize();
    }

    @Override
    public String toString() {
        return "CaffeineDynamicLocalCache4j{namespace=" + strategy.namespace()
                + ", hotKey=" + (hotKeyReady() ? "GLOBAL" : "LOCAL") + '}';
    }
}
