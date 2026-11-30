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

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 精确滑动窗口：升热判定必须准，所以这一层不能像草图那样"宁可高估"。
 */
class HotWindowTest {

    private static final long WINDOW_MILLIS = 60_000L;
    private static final long NOW = 1_000_000L;

    @Test
    @DisplayName("计数在窗口内累加")
    void countsAccumulateWithinWindow() {
        HotWindow window = new HotWindow(60, WINDOW_MILLIS);
        assertEquals(1L, window.incrementAndCount(NOW));
        assertEquals(2L, window.incrementAndCount(NOW));
        assertEquals(3L, window.incrementAndCount(NOW));
    }

    @Test
    @DisplayName("跨过一个完整窗口后旧计数被淘汰")
    void countsExpireAfterWindow() {
        HotWindow window = new HotWindow(60, WINDOW_MILLIS);
        for (int i = 0; i < 5; i++) {
            window.incrementAndCount(NOW);
        }
        // 前进一个完整窗口：所有旧片都过期
        long afterWindow = window.incrementAndCount(NOW + WINDOW_MILLIS + 1);
        assertEquals(1L, afterWindow, "整窗滑过后应只剩本次计数，实测=" + afterWindow);
    }

    @Test
    @DisplayName("只前进半个窗口时旧计数仍在")
    void countsSurvivePartialWindowSlide() {
        HotWindow window = new HotWindow(60, WINDOW_MILLIS);
        for (int i = 0; i < 5; i++) {
            window.incrementAndCount(NOW);
        }
        long afterHalf = window.incrementAndCount(NOW + WINDOW_MILLIS / 2);
        assertTrue(afterHalf > 5L,
                "半窗滑过后大部分旧计数应保留，实测=" + afterHalf);
    }

    @Test
    @DisplayName("count 只读不增加")
    void countDoesNotIncrement() {
        HotWindow window = new HotWindow(60, WINDOW_MILLIS);
        window.incrementAndCount(NOW);
        window.incrementAndCount(NOW);

        assertEquals(2L, window.count(NOW));
        assertEquals(2L, window.count(NOW), "count 不应改变计数");
    }

    @Test
    @DisplayName("seed 写入一个起始计数")
    void seedPrimesTheWindow() {
        HotWindow window = new HotWindow(60, WINDOW_MILLIS);
        window.seed(NOW, 100L);
        assertEquals(101L, window.incrementAndCount(NOW),
                "seed 之后累加应从 100 起算");
    }

    @Test
    @DisplayName("片数下限为 2，避免除零")
    void slicesHaveFloor() {
        HotWindow window = new HotWindow(0, WINDOW_MILLIS);
        assertEquals(1L, window.incrementAndCount(NOW));
    }
}
