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
 * 频次草图是热 key 判定的第一道筛子。它只会高估、不会低估——
 * 但"只会高估"的前提是不同 key 不共享计数器，宽度配错时这条前提就没了。
 */
class FrequencySketchTest {

    private static final long WINDOW = 60_000L;

    @Test
    @DisplayName("同一 key 连续计数递增")
    void countsAccumulate() {
        FrequencySketch sketch = new FrequencySketch(14, 4, WINDOW, 0L);
        assertEquals(1L, sketch.incrementAndEstimate("k", 0L));
        assertEquals(2L, sketch.incrementAndEstimate("k", 0L));
        assertEquals(3L, sketch.incrementAndEstimate("k", 0L));
    }

    @Test
    @DisplayName("不同 key 的计数相互独立（宽度配错时会串味）")
    void differentKeysDoNotShareCounters() {
        FrequencySketch sketch = new FrequencySketch(14, 4, WINDOW, 0L);
        for (int i = 0; i < 10; i++) {
            sketch.incrementAndEstimate("hot", 0L);
        }
        long cold = sketch.incrementAndEstimate("cold", 0L);

        assertTrue(cold <= 3,
                "冷 key 的估计值不应接近热 key 的 10；若串味说明草图宽度退化成 1，实测=" + cold);
    }

    @Test
    @DisplayName("窗口到期后计数重置")
    void countsResetAfterWindow() {
        FrequencySketch sketch = new FrequencySketch(14, 4, WINDOW, 0L);
        for (int i = 0; i < 5; i++) {
            sketch.incrementAndEstimate("k", 0L);
        }
        // 跨过整个窗口
        long afterReset = sketch.incrementAndEstimate("k", WINDOW + 1);
        assertTrue(afterReset <= 1,
                "窗口轮转后旧计数应被清空，实测=" + afterReset);
    }

    @Test
    @DisplayName("格数 = width × depth")
    void sizeIsWidthTimesDepth() {
        FrequencySketch sketch = new FrequencySketch(14, 4, WINDOW, 0L);
        assertEquals((1 << 14) * 4, sketch.size(),
                "宽度是位数、深度是层数；宽度 14 位 = 16384 槽");
    }

    @Test
    @DisplayName("非法参数有兜底，不会抛异常")
    void degenerateParametersAreClamped() {
        // 宽度 0 位、深度 0 层：内部会夹到最小值
        FrequencySketch sketch = new FrequencySketch(0, 0, 0L, 0L);
        assertEquals(1L, sketch.incrementAndEstimate("k", 0L));
    }
}
