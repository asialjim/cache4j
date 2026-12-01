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
 * NONE 策略的本地缓存：<b>什么都不存</b>。
 *
 * <h2>它不是"没用"，而是降级开关</h2>
 * <p>某个 namespace 出问题时（本地副本疑似不一致、或者刚扩了一批节点），把它切成 NONE，
 * 各节点立刻停止使用本地副本、全部回落到中央。这比"清一次本地缓存"彻底得多——
 * 清空之后很快又会积累出新的副本，而 NONE 是持续生效的。</p>
 *
 * <h2>为什么是 record 且无状态</h2>
 * <p>它不持有任何字段：没有容器、没有版本表、没有热点窗口。所有方法要么空实现、
 * 要么直接透传 loader。多个实例之间没有任何区别，等价于一个单例。</p>
 *
 * <h2>版本表也不写</h2>
 * <p>{@code putWithRevision} 走接口的 default 空实现。不存副本的 namespace 留一张
 * 永远不会被比对命中版本表，只是白白占内存。</p>
 *
 * @param <V> 值类型（本实现不使用，仅为接口对齐）
 * @author Asial Jim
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
