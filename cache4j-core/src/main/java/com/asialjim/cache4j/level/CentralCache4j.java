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

import com.asialjim.cache4j.Cache4j;
import com.asialjim.cache4j.Cache4jKey;
import com.asialjim.cache4j.StrategyCache4j;
import com.asialjim.cache4j.strategy.CacheStrategy;

/**
 * 中央缓存
 *
 * @param <V>
 */
public interface CentralCache4j<V> extends StrategyCache4j<Cache4jKey, V> {
    /**
     * 动态本地缓存生产商
     */
    @FunctionalInterface
    interface Provider {
        <V> CentralCache4j<V> provide(CacheStrategy strategy);
    }

}