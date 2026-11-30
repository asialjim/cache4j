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
 * 缓存快： 具有相同业务属性的缓存名称集合, 这些集合对应的缓存，具有相同的策略属性
 * 如：缓存过期时间，本地策略等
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
