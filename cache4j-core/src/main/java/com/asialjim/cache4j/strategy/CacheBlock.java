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
 * 缓存块：一个缓存声明，对应一个 namespace。
 *
 * <h2>它只是"声明"，不是"配置"</h2>
 * <p>本接口只要求三件事：叫什么都（namespace）、默认用什么本地策略、给人看的用途说明。
 * 容量、TTL、热度阈值这些调优参数<b>不在</b>这里——它们该放在可持久化的策略仓库里，
 * 运维改一行就能生效，不用发版。</p>
 *
 * <p>两者是叠加关系：仓库里<b>有</b>该 namespace 就用仓库的值，<b>没有</b>就回落到这里的声明值。
 * 所以新增缓存时先写枚举（保证代码里有声明），再按需往仓库补调优参数。</p>
 *
 * <h2>为什么要求实现方是枚举</h2>
 * <p>{@code CacheBlockScanner} 只认枚举。这样"这个应用声明了哪些缓存"在编译期就是可穷尽的，
 * IDE 能列全、能跳转；而接口实现类做不到——谁都可以实现一个，无从枚举。</p>
 *
 * @author Asial Jim
 */
public interface CacheBlock {
    /**
     * @return 缓存命名空间（例如 {@code user:detail}）；允许 {@code [A-Za-z0-9._:-]}，长度 ≤ 64
     */
    String getNamespace();

    /**
     * @return 初始本地策略（<strong>声明值</strong>，可被策略仓库的运行期配置覆盖）
     */
    LocalStrategy getLocalStrategy();

    /**
     * @return 用途说明；<strong>必须非空</strong>，运维要据此判断这个缓存是干什么用的
     */
    String getDescription();
}
