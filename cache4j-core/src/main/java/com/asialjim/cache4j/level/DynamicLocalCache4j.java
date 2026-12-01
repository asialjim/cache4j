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
 * DYNAMIC 策略的本地缓存：<b>只有热 key 才占本地空间</b>。
 *
 * <h2>它和 STATIC 的差别只有一个：谁有资格进本地</h2>
 * <p>STATIC 读到就存；DYNAMIC 要等热度判定通过才存。判断依据是本地滑动窗口频次 +
 * 本地草图（CMS）粗筛，再结合中央热度探测器的裁决校准——本地只看得到自己的流量，
 * 多节点下必须靠中央汇总，否则每个节点都以为自己是全部。</p>
 *
 * <h2>为什么它也兼任版本探测器</h2>
 * <p>本地有副本就要能判断新鲜度，所以 DYNAMIC 同样需要版本表与对账能力，
 * 和 {@link StaticLocalCache4j} 一样 extends {@code Cache4jKeyVersionDetector}。</p>
 *
 * <h2>写路径不会把它变热</h2>
 * <p>热度统计的是<b>读</b>频次——目的就是保护中央缓存，而写无论怎么做都保护不了中央。
 * 所以 {@code putWithRevision} 遇到冷 key 直接跳过，不写版本表也不写副本；
 * 判定用 {@code hot()}（纯查询）而不是 {@code access()}（会计频次）。</p>
 *
 * @param <V> 值类型
 * @author Asial Jim
 */
public interface DynamicLocalCache4j<V> extends LocalCache4j<V>, Cache4jKeyVersionDetector {

    /**
     * 动态本地缓存生产商
     */
    @FunctionalInterface
    interface Provider {
        <V> DynamicLocalCache4j<V> provide(CacheStrategy strategy);
    }
}
