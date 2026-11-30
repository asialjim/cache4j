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
 * 顶级接口：缓存
 *
 * @param <K>
 * @param <V>
 */
public interface Cache4j<K, V> {
    String name();


    V get(K key, Supplier<V> valueLoader);

    /**
     * 读取缓存，不回源。
     *
     * @param key key
     * @return 三态结果
     */
    Lookup<V> lookup(K key);

    /**
     * 写入。
     *
     * @param key   key
     * @param value 值；{@code null} 表示"确认不存在"
     */
    void put(K key, V value);
    void putSync(K key, V value);

        /**
     * 失效单个 key。
     *
     * @param key key
     */
    void evict(K key);

    /**
     * 清空该缓存名下的全部数据。
     */
    void clear();
}
