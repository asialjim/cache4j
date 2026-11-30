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

import java.util.Map;
import java.util.Set;

/**
 * 批量取回一组 key 在中央的版本号。
 *
 * <p>本地缓存靠版本判断"手里的副本还新不新鲜"。逐条去中央问一次是最直观的做法，
 * 但那样对账成本会随本地 key 数量线性增长，反而把对账本身变成压力源。
 * 所以这里设计成<b>批量</b>：一次给一批 key，一次拿回一批版本。</p>
 *
 * <h2>与 {@link Cache4jKeyVersion} 的分工</h2>
 * <p>本接口是"批量问"，用于周期性对账；{@link Cache4jKeyVersion} 是"单条 lazy 读"，
 * 用于读路径上顺手取一条。</p>
 */
public interface Cache4jKeyVersionDetector {
    /**
     * 从本地缓存中获取版本号
     */
    Cache4jKeyVersion keyVersion(String key, CacheStrategy strategy);

    /**
     * 批量版本号查询
     * <p>
     * 根据 缓存策略 获取分区版本存储位置
     */
    Map<String, Long> partitionVersion(Set<String> key, CacheStrategy strategy);
}
