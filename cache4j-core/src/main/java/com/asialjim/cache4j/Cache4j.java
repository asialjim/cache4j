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

import java.util.function.Supplier;

/**
 * 顶级接口：缓存
 *
 * @param <K>
 * @param <V>
 */
public interface Cache4j<K, V> {
    String name();


    /**
     * 读，未命中时回源。
     *
     * <h2>为什么返回 {@link Lookup} 而不是裸值</h2>
     * <p>回源有三种结论：读到值、确认不存在、以及没回源。返回裸值只能表达两种
     * （值和 {@code null}），"确认不存在"与"没取到"就分不开了——而前者要用来写负副本防穿透。</p>
     *
     * <p>另外 {@code Lookup} 带着版本号，调用方需要时可以直接拿，取裸值用
     * {@code lookup.optional().orElse(null)} 即可，不会比原来麻烦。</p>
     *
     * @param key         key
     * @param valueLoader 回源动作；{@code null} 表示不许回源
     * @return 三态结果
     */
    Lookup<V> get(K key, Supplier<V> valueLoader);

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
