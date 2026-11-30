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

package com.asialjim.cache4j.key;

import com.asialjim.cache4j.KeyEncoder;

/**
 * 直接把 key 转成字符串的 {@link KeyEncoder}。
 *
 * <p>{@code String.valueOf(key)} 对 {@code null} 也安全（得到 {@code "null"}），
 * 不需要额外的判空分支。</p>
 *
 * <p>本实现无状态，用 {@link #INSTANCE} 而不是每次 {@code new}：
 * 它出现在每次读写的热点路径上，少一次分配就少一次 GC 压力。
 * 也正因为无状态，它在多线程间共享是安全的。</p>
 */
public final class StringKeyEncoder implements KeyEncoder {
    public static final KeyEncoder INSTANCE = new StringKeyEncoder();

    @Override
    public String encode(Object key) {
        return String.valueOf(key);
    }
}
