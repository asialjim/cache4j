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

import com.asialjim.cache4j.Cache4jKey;
import com.asialjim.cache4j.Lookup;
import com.asialjim.cache4j.strategy.CacheStrategy;
import com.asialjim.cache4j.strategy.CacheStrategyProperty;

import java.util.Objects;
import java.util.function.Supplier;

/**
 * 本地缓存策略
 * NONE，本地不缓存
 *
 * @param <V>
 */
public record NoneLocalCache4j<V>() implements LocalCache4j<V> {
    public static final NoneLocalCache4j<?> INSTANCE = new NoneLocalCache4j<>();

    @Override
    public CacheStrategy getCacheStrategy() {
        return CacheStrategyProperty.noneLocalCacheStrategy;
    }

    /**
     * 读：自己不存任何东西，直接把回源结果透出去。
     *
     * <p>返回 {@code Miss} 而不是"带空值的 Hit"：NONE 策略没有本地副本，
     * 也就没有资格断言"这个 key 不存在"——那是回源方的结论，不是它的。</p>
     */
    @Override
    public Lookup<V> get(Cache4jKey key, Supplier<V> valueLoader, CacheStrategy strategySnapshot) {
        if (Objects.isNull(valueLoader)) {
            return Lookup.miss();
        }
        V value = valueLoader.get();
        // 版本交给上层自己补：NONE 不存副本，也就无从知道这份值是哪一版
        return Objects.isNull(value) ? Lookup.miss() : Lookup.hit(null, value);
    }

    @Override
    public Lookup<V> lookup(Cache4jKey key, CacheStrategy strategySnapshot) {
        return Lookup.miss();
    }

    @Override
    public void put(Cache4jKey key, V value, CacheStrategy strategySnapshot) {

    }

    @Override
    public void putSync(Cache4jKey key, V value, CacheStrategy strategySnapshot) {

    }


    @Override
    public void evict(Cache4jKey key, CacheStrategy strategySnapshot) {

    }

    @Override
    public void clear(CacheStrategy strategySnapshot) {

    }
}
