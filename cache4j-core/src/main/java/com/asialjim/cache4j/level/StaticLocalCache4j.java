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

import com.asialjim.cache4j.Cache4jKeyVersionDetector;
import com.asialjim.cache4j.strategy.CacheStrategy;

/**
 * STATIC 策略的本地缓存：<b>本地全量保存</b>。
 *
 * <h2>适用场景</h2>
 * <p>key 基数可控、且每条都会被访问的数据（配置表、字典、小规模主数据）。
 * 反过来说，key 基数大且分布极不均匀时用 STATIC 会把堆撑爆——那该用
 * {@link DynamicLocalCache4j}。</p>
 *
 * <h2>读完就回填</h2>
 * <p>不做热点判定：读到就落本地（含负副本，用于防穿透）。代价是冷 key 也占空间，
 * 好处是实现简单、命中率只取决于容量够不够。</p>
 *
 * <h2>为什么它也兼任版本探测器</h2>
 * <p>本地有副本就要能判断新鲜度。版本表与对账逻辑在
 * {@code AbstractVersionedLocalCache4j} 里，本接口把"我是 STATIC"这个事实
 * 与"我提供版本"这个能力合成一个类型——需要版本探测器的地方直接要它就行。</p>
 *
 * @param <V> 值类型
 * @author Asial Jim
 */
public interface StaticLocalCache4j<V> extends LocalCache4j<V>, Cache4jKeyVersionDetector {

    /**
     * 静态本地缓存供应商
     */
    @FunctionalInterface
    interface Provider {
        <V> StaticLocalCache4j<V> provide(CacheStrategy strategy);
    }
}
