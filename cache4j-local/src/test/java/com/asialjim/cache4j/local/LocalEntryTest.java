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

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 本地副本的过期判断。单位错位曾让「120 秒」变成「120 毫秒」，
 * 这类错误不会报错，只表现为缓存好像没生效。
 */
class LocalEntryTest {

    @Test
    @DisplayName("负副本由 value == null 判定")
    void negativeFollowsNullValue() {
        assertTrue(new LocalEntry<>(1L, Long.MAX_VALUE, null).negative());
        assertFalse(new LocalEntry<>(1L, Long.MAX_VALUE, "v").negative());
    }

    @Test
    @DisplayName("严格超过过期时刻才算过期")
    void expiresAfterDeadline() {
        LocalEntry<String> entry = new LocalEntry<>(1L, 1_000L, "v");
        assertFalse(entry.expired(999L));
        // 实现用的是 now > expireAt：到点那一刻仍算有效，严格越过才失效
        assertFalse(entry.expired(1_000L), "恰好到点不算过期");
        assertTrue(entry.expired(1_001L));
    }

    @Test
    @DisplayName("MAX_VALUE 表示永不过期")
    void maxValueNeverExpires() {
        LocalEntry<String> entry = new LocalEntry<>(1L, Long.MAX_VALUE, "v");
        assertFalse(entry.expired(Long.MAX_VALUE - 1));
        assertFalse(entry.expired(System.currentTimeMillis()));
    }
}
