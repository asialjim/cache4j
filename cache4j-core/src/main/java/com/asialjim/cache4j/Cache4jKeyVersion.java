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

import lombok.AllArgsConstructor;
import lombok.Getter;

import java.util.Objects;
import java.util.function.Supplier;

/**
 * 一条「key + 版本读取器」的组合。
 *
 * <p>由 {@code Cache4jKeyVersionDetector} 交给本地缓存：本地拿到它以后才知道
 * 这个 key 当前应有的版本是多少，进而判断手里的副本是否还新鲜。</p>
 *
 * <h2>为什么版本延迟到 get() 才读</h2>
 * <p>版本会随时间变化，如果构造时就把值取出来，中间任何一次写入都会让这份版本立刻过期。
 * 所以这里只持有<b>怎么读</b>，不持有<b>读到的值</b>。</p>
 *
 * <p>{@link #get()} 恒不返回 {@code null}：取不到时回落 {@code 0L}。
 * 版本比较只看"相不相等"，一个稳定的 {@code 0L} 至少不会把每次读都判成"版本变了"。</p>
 */
@AllArgsConstructor
public abstract class Cache4jKeyVersion implements Supplier<Long> {
    @Getter
    private final String key;

    public static final Cache4jKeyVersion NULL_VERSION_KEY = defaultValueOf("", () -> null);

    /**
     * 用"key + 版本读取方式"造一个版本载体。
     *
     * <h2>为什么传 {@code Supplier} 而不是 {@code long}</h2>
     * <p>版本会随时间变化。构造时就把值取出来，中间任何一次写入都会让这份版本立刻过期。
     * 所以这里只持有<b>怎么读</b>，不持有<b>读到的值</b>。</p>
     *
     * <h2>版本取不到时给 0</h2>
     * <p>{@code supplier} 为 {@code null}、或它返回 {@code null}，都回落 {@code 0L}。
     * 版本比较只看"相不相等"，一个稳定的 0 至少不会让每次读都判成"版本变了"。</p>
     *
     * @param key     key
     * @param version 版本读取器；可为 {@code null}
     * @return 版本载体
     */
    public static Cache4jKeyVersion defaultValueOf(String key, Supplier<Long> version) {
        return new Cache4jKeyVersion(key) {
            @Override
            public Long get() {
                if (Objects.nonNull(version))
                    return version.get();
                return 0L;
            }
        };
    }
}
