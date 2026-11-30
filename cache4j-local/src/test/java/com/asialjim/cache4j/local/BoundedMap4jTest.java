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

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 有界 Map 是本地簿记的地基：热 key 集合、窗口表、版本表全都建在它上面。
 * 容量失效或淘汰顺序错乱，上层的一切统计都会跟着偏。
 */
class BoundedMap4jTest {

    @Test
    @DisplayName("容量上限：写入超过容量后 size 不再增长")
    void sizeNeverExceedsCapacity() {
        BoundedMap4j<String, Integer> map = BoundedMap4j.lru(3);
        map.put("a", 1);
        map.put("b", 2);
        map.put("c", 3);
        map.put("d", 4);

        assertEquals(3, map.size(), "容量 3 的 Map 写入 4 条后仍应只有 3 条");
        assertEquals(3, map.capacity());
    }

    @Test
    @DisplayName("LRU：最久未访问的先被淘汰")
    void lruEvictsLeastRecentlyUsed() {
        BoundedMap4j<String, Integer> map = BoundedMap4j.lru(3);
        map.put("a", 1);
        map.put("b", 2);
        map.put("c", 3);

        // 访问 a，使其成为最近使用；此时最久未用的是 b
        assertEquals(1, map.get("a"));

        map.put("d", 4);

        assertTrue(map.containsKey("a"), "刚访问过的 a 应保留");
        assertTrue(map.containsKey("c"), "较新的 c 应保留");
        assertTrue(map.containsKey("d"), "新写入的 d 应保留");
        assertFalse(map.containsKey("b"), "最久未使用的 b 应被淘汰");
    }

    @Test
    @DisplayName("FIFO：按写入顺序淘汰，读不改变顺序")
    void fifoEvictsOldestWritten() {
        BoundedMap4j<String, Integer> map = BoundedMap4j.fifo(3);
        map.put("a", 1);
        map.put("b", 2);
        map.put("c", 3);

        // FIFO 下读 a 不应影响淘汰顺序
        assertEquals(1, map.get("a"));

        map.put("d", 4);

        assertFalse(map.containsKey("a"), "FIFO 下最早写入的 a 必然被淘汰");
        assertTrue(map.containsKey("d"));
    }

    @Test
    @DisplayName("淘汰计数会累加")
    void evictedCountAccumulates() {
        BoundedMap4j<String, Integer> map = BoundedMap4j.lru(2);
        map.put("a", 1);
        map.put("b", 2);
        assertEquals(0L, map.evictedCount(), "未超容量时不应有淘汰");

        map.put("c", 3);
        map.put("d", 4);
        assertEquals(2L, map.evictedCount(), "写入 4 条、容量 2，应淘汰 2 次");
    }

    @Test
    @DisplayName("putIfAbsent：已存在时不覆盖")
    void putIfAbsentKeepsExisting() {
        BoundedMap4j<String, Integer> map = BoundedMap4j.lru(4);
        assertNull(map.putIfAbsent("a", 1), "首次写入返回 null");
        assertEquals(1, map.putIfAbsent("a", 2), "已存在时返回旧值");
        assertEquals(1, map.get("a"), "旧值不应被覆盖");
    }

    @Test
    @DisplayName("computeIfAbsent：只在缺失时计算")
    void computeIfAbsentComputesOnce() {
        BoundedMap4j<String, Integer> map = BoundedMap4j.lru(4);
        assertEquals(1, map.computeIfAbsent("a", k -> 1));
        assertEquals(1, map.computeIfAbsent("a", k -> 2), "已存在时不应重新计算");
    }

    @Test
    @DisplayName("snapshot 返回副本，遍历时删除不会 CME")
    void snapshotIsSafeToMutateWhileIterating() {
        BoundedMap4j<String, Integer> map = BoundedMap4j.lru(5);
        map.put("a", 1);
        map.put("b", 2);

        Map<String, Integer> snapshot = map.snapshot();
        snapshot.keySet().forEach(map::remove);

        assertTrue(map.isEmpty(), "通过 snapshot 删除应生效且不抛异常");
    }

    @Test
    @DisplayName("putAll 批量写入同样受容量约束")
    void putAllRespectsCapacity() {
        BoundedMap4j<String, Integer> map = BoundedMap4j.lru(2);
        map.putAll(Map.of("a", 1, "b", 2, "c", 3));
        assertTrue(map.size() <= 2, "批量写入后不得突破容量，实测 size=" + map.size());
    }

    @Test
    @DisplayName("onEvicted 回调在淘汰时触发")
    void onEvictedCallbackFires() {
        List<String> evicted = new ArrayList<>();
        BoundedMap4j<String, Integer> map = BoundedMap4j.lru(2);
        map.onEvicted((key, value) -> evicted.add(key));

        map.put("a", 1);
        map.put("b", 2);
        map.put("c", 3);

        assertEquals(1, evicted.size(), "应恰好淘汰一条");
        assertEquals("a", evicted.get(0), "淘汰的应是最久未用的 a");
    }

    @Test
    @DisplayName("clear 清空并保留容量")
    void clearKeepsCapacity() {
        BoundedMap4j<String, Integer> map = BoundedMap4j.lru(3);
        map.put("a", 1);
        map.clear();

        assertTrue(map.isEmpty());
        assertEquals(3, map.capacity(), "clear 不应改变容量");
    }
}
