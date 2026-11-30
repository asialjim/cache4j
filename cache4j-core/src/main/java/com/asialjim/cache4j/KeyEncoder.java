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

/**
 * key 编码 SPI：把任意 key 转成确定性、单射、长度有界、跨进程稳定的字符串。
 *
 * <p>实现必须线程安全、确定性：不得引入随机数、时间戳或对象身份依赖。</p>
 *
 * @author Asial Jim
 */
@FunctionalInterface
public interface KeyEncoder {

    /**
     * 编码单个 key。
     *
     * @param key key，允许为 {@code null}
     * @return 规范编码
     */
    String encode(Object key);

    /**
     * 编码多参数 key（等价于把参数当作数组编码）。
     *
     * @param parts 参数
     * @return 规范编码
     */
    default String encodeAll(Object... parts) {
        return encode(parts);
    }
}
