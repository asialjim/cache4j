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

package com.asialjim.cache4j.local;

import com.asialjim.cache4j.Cache4jKeyVersionDetector;
import com.asialjim.cache4j.level.LocalCache4j;

/**
 * 既提供本地缓存、又能对外报出版本的本地缓存。
 *
 * <p>把两个角色合成一个接口，是因为它们共享同一份状态：版本表就挂在缓存实例上。
 * 拆成两个对象就要让它们互相引用，反而更难保证一致。</p>
 *
 * <p>实现方通常是 {@link AbstractVersionedLocalCache4j} 的子类，
 * 版本相关的读写全部由骨架类统一处理。</p>
 */
public interface VersionedLocalCache4j<V> extends LocalCache4j<V>, Cache4jKeyVersionDetector {
}
