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

package com.asialjim.cache4j;

import com.asialjim.cache4j.strategy.CacheStrategy;

import java.util.function.Supplier;

/**
 * 绑定了固定策略的缓存门面。
 *
 * <p>{@link Cache4j} 的每次操作都要外部传入 {@code CacheStrategy}，用在单例 bean 里很别扭：
 * 一个缓存对应一份策略，没必要每次调用都让调用方重复一遍。本接口把这层配对关系固化下来。</p>
 *
 * <h2>快照语义</h2>
 * <p>每个 {@code default} 方法先取一次 {@link CacheStrategy#snapshot()}，再把同一份快照
 * 贯穿整个操作。这一点很关键：一次读可能跨本地、中央两跳，如果中途策略被改了，
 * 前后两跳用的就是两套 TTL 与阈值，行为无法解释。带 {@code strategySnapshot} 参数的重载
 * 就是给需要"自己控制快照边界"的场景准备的。</p>
 */
public interface StrategyCache4j<K, V> extends Cache4j<K, V> {
    /**
     * 缓存策略
     */
    CacheStrategy getCacheStrategy();

    @Override
    default String name() {
        return getCacheStrategy().namespace();
    }

    default Lookup<V> get(K key, Supplier<V> valueLoader) {
        CacheStrategy snapshot = getCacheStrategy().snapshot();
        return get(key, valueLoader, snapshot);
    }

    Lookup<V> get(K key, Supplier<V> valueLoader, CacheStrategy strategySnapshot);

    /**
     * 仅当 key 不存在时写入（带策略快照）。
     *
     * <p>默认实现同样是"查了再写"，非原子。需要原子语义的实现必须覆写。</p>
     *
     * @param key              key
     * @param value            值
     * @param strategySnapshot 策略快照
     * @return 已存在时返回已有的那份；写入成功返回 {@code Miss}
     */
    default Lookup<V> putIfAbsent(K key, V value, CacheStrategy strategySnapshot) {
        Lookup<V> existing = lookup(key, strategySnapshot);
        if (!existing.isMiss()) {
            return existing;
        }
        put(key, value, strategySnapshot);
        return Lookup.miss();
    }

    /**
     * 仅当 key 不存在时写入。
     *
     * @param key   key
     * @param value 值
     * @return 已存在时返回已有的那份；写入成功返回 {@code Miss}
     */
    default Lookup<V> putIfAbsent(K key, V value) {
        return putIfAbsent(key, value, getCacheStrategy().snapshot());
    }

    /**
     * 读取缓存，不回源数据源。
     *
     * @param key key
     * @return 三态结果
     */
    default Lookup<V> lookup(K key) {
        CacheStrategy snapshot = getCacheStrategy().snapshot();
        return lookup(key, snapshot);
    }

    Lookup<V> lookup(K key, CacheStrategy strategySnapshot);

    /**
     * 写入。
     *
     * @param key   key
     * @param value 值；{@code null} 表示"确认不存在"
     */
    default void put(K key, V value) {
        CacheStrategy snapshot = getCacheStrategy().snapshot();
        put(key, value, snapshot);
    }

    default void putSync(K key, V value) {
        CacheStrategy snapshot = getCacheStrategy().snapshot();
        putSync(key,value,snapshot);
    }

    void put(K key, V value, CacheStrategy strategySnapshot);

    void putSync(K key, V value, CacheStrategy strategySnapshot);

    /**
     * 失效单个 key。
     *
     * @param key key
     */
    default void evict(K key) {
        CacheStrategy snapshot = getCacheStrategy().snapshot();
        evict(key, snapshot);
    }

    void evict(K key, CacheStrategy strategySnapshot);

    /**
     * 清空该缓存名下的全部数据。
     */
    default void clear() {
        CacheStrategy snapshot = getCacheStrategy().snapshot();
        clear(snapshot);
    }

    void clear(CacheStrategy strategySnapshot);
}
