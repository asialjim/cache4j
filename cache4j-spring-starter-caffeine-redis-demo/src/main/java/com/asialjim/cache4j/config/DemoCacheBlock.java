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

package com.asialjim.cache4j.config;

import com.asialjim.cache4j.strategy.CacheBlock;
import com.asialjim.cache4j.strategy.LocalStrategy;
import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Getter;

/**
 * 缓存声明：三种本地策略各演示一个 namespace。
 *
 * <p>枚举是声明的唯一来源。{@code @Cacheable(cacheNames = "...")} 里的名字必须来自这里——
 * 拼错的话 {@code CacheStrategyDataSource.Default} 会用一个默认策略顶上，缓存照样「能跑」，
 * 只是策略不是你声明的那份，而且没有任何提示。</p>
 */
@Getter
@AllArgsConstructor(access = AccessLevel.PRIVATE)
public enum DemoCacheBlock implements CacheBlock {

    /**
     * STATIC：本地全量缓存，读写都落本地。
     */
    STATIC_ENTRY("demo:static", "静态缓存演示", LocalStrategy.STATIC),

    /**
     * DYNAMIC：只有热点才进本地，本地副本由读路径回填。
     */
    DYNAMIC_ENTRY("demo:dynamic", "动态缓存演示", LocalStrategy.DYNAMIC),

    /**
     * NONE：本地不缓存，每次读都到中央。
     */
    NONE_ENTRY("demo:none", "无本地缓存演示", LocalStrategy.NONE);

    private final String namespace;
    private final String description;
    private final LocalStrategy localStrategy;
}
