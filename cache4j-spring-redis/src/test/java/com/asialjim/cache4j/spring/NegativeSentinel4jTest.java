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

package com.asialjim.cache4j.spring;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Constructor;
import java.lang.reflect.Modifier;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 负副本哨兵的三条硬性要求。
 *
 * <p>它看着是个平凡的值对象，其实是防穿透链路的支点：任意一条不满足，
 * 负副本就会静默失效——不报错，只表现为"空值缓存好像没起作用"。</p>
 */
class NegativeSentinel4jTest {

    @Test
    @DisplayName("有属性：不是空对象，否则 Jackson 报 FAIL_ON_EMPTY_BEANS")
    void hasAtLeastOneProperty() {
        assertNotNull(NegativeSentinel4j.INSTANCE.getMarker(),
                "必须有一个属性，空对象会被 Jackson 的空 bean 检查直接拒绝");
    }

    @Test
    @DisplayName("不是 final：否则默认 typing 不写类型信息，读回来成了 LinkedHashMap")
    void isNotFinal() {
        assertFalse(Modifier.isFinal(NegativeSentinel4j.class.getModifiers()),
                "final 类在 activateDefaultTyping(NON_FINAL) 下不会被写入类型信息，"
                        + "反序列化只能得到 LinkedHashMap，instanceof 判定必然失败");
    }

    @Test
    @DisplayName("有公开无参构造：Jackson 反序列化需要")
    void hasPublicNoArgConstructor() throws Exception {
        Constructor<NegativeSentinel4j> constructor = NegativeSentinel4j.class.getConstructor();
        assertTrue(Modifier.isPublic(constructor.getModifiers()));
        assertNotNull(constructor.newInstance(), "必须能被实例化，否则反序列化直接抛异常");
    }

    @Test
    @DisplayName("单例可复用；反序列化出来的新实例与它相等")
    void instanceEquality() {
        NegativeSentinel4j another = new NegativeSentinel4j();
        assertEquals(NegativeSentinel4j.INSTANCE, another,
                "反序列化会创建新实例，判定不能用 ==，但 equals 应当成立");
        assertEquals(NegativeSentinel4j.INSTANCE.hashCode(), another.hashCode());
    }

    @Test
    @DisplayName("toString 便于排查")
    void toStringIsReadable() {
        assertEquals("cache4j-negative", NegativeSentinel4j.INSTANCE.toString());
    }
}
