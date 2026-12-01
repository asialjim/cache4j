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

package com.asialjim.cache4j.strategy;

/**
 * 本地缓存策略：决定"谁有资格占用本地空间"。
 *
 * <h2>三者的本质区别不是"存不存"，而是"凭什么是你"</h2>
 * <p>{@link #NONE} 谁都不存；{@link #STATIC} 读到就存；{@link #DYNAMIC} 要热了才存。
 * 选择依据是数据的访问分布：分布均匀且基数可控用 STATIC，长尾明显用 DYNAMIC，
 * 一致性要求高或刚出过问题用 NONE。</p>
 *
 * <h2>策略可以被运行期覆盖</h2>
 * <p>{@link CacheBlock#getLocalStrategy()} 给的是<b>声明值</b>，策略仓库里配的值优先。
 * 所以线上把某个 namespace 从 STATIC 临时切成 NONE 再切回来，不需要发版。</p>
 *
 * @author Asial Jim
 */
public enum LocalStrategy {

    /**
     * 本地不存值，读请求直接落到中央缓存；中央命中的值也不回填本地。
     */
    NONE,

    /**
     * 本地优先：命中直接返回，未命中查中央并回填；本地有容量与 TTL 淘汰。
     */
    STATIC,

    /**
     * 只让高频（热点）key 进入本地：本地窗口频次达标立即升热；本地不升热时由中央补偿查询；
     * 降热只认中央 {@code COOLING}。
     */
    DYNAMIC
}
