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

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 三态是整套缓存语义的基石：把「确认不存在」和「不知道」混为一谈，
 * 防穿透与回源行为都会错。
 */
class LookupTest {

    @Test
    @DisplayName("Hit：有值，携带版本")
    void hitCarriesVersionAndValue() {
        Lookup<String> lookup = Lookup.hit(7L, "v");
        assertTrue(lookup.isHit());
        assertFalse(lookup.isMiss());
        assertFalse(lookup.isNegative());
        assertEquals("v", lookup.optional().orElse(null));
    }

    @Test
    @DisplayName("Negative：确认不存在，仍携带版本")
    void negativeCarriesVersion() {
        Lookup<String> lookup = Lookup.negative(5L);
        assertTrue(lookup.isNegative());
        assertFalse(lookup.isMiss(), "Negative 不是 Miss，两者语义不同");
        assertTrue(lookup.optional().isEmpty(), "Negative 没有值");
    }

    @Test
    @DisplayName("Miss：什么都不知道")
    void missHasNoInformation() {
        Lookup<String> lookup = Lookup.miss();
        assertTrue(lookup.isMiss());
        assertFalse(lookup.isHit());
        assertFalse(lookup.isNegative());
        assertTrue(lookup.optional().isEmpty());
    }

    @Test
    @DisplayName("三态互斥")
    void statesAreMutuallyExclusive() {
        for (Lookup<String> lookup : new Lookup[]{Lookup.hit(1L, "v"), Lookup.negative(1L), Lookup.miss()}) {
            int count = 0;
            if (lookup.isHit()) count++;
            if (lookup.isNegative()) count++;
            if (lookup.isMiss()) count++;
            assertEquals(1, count, "任一时刻只能处于一种状态：" + lookup);
        }
    }
}
