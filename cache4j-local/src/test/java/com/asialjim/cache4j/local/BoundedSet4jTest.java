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
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 有界 Set 用于热 key 集合与分区索引，容量失效会让准入判定整体失准。
 */
class BoundedSet4jTest {

    @Test
    @DisplayName("容量上限：超出后 size 不再增长")
    void sizeNeverExceedsCapacity() {
        BoundedSet4j<String> set = BoundedSet4j.lru(3);
        set.add("a");
        set.add("b");
        set.add("c");
        set.add("d");
        assertEquals(3, set.size());
    }

    @Test
    @DisplayName("LRU 淘汰最久未访问的元素")
    void lruEvictsLeastRecentlyUsed() {
        BoundedSet4j<String> set = BoundedSet4j.lru(3);
        set.add("a");
        set.add("b");
        set.add("c");

        assertTrue(set.contains("a"), "访问 a 使其成为最近使用");
        set.add("d");

        assertTrue(set.contains("a"), "刚访问过的 a 应保留");
        assertFalse(set.contains("b"), "最久未用的 b 应被淘汰");
    }

    @Test
    @DisplayName("peek 判断存在性但不刷新 LRU 顺序")
    void peekDoesNotRefreshOrder() {
        BoundedSet4j<String> set = BoundedSet4j.lru(3);
        set.add("a");
        set.add("b");
        set.add("c");

        assertTrue(set.peek("a"), "peek 应能查到");
        set.add("d");

        assertFalse(set.peek("a"),
                "peek 不应刷新顺序；监控轮询若刷新顺序，被查的 key 将永远不被淘汰");
        assertTrue(set.peek("c"));
        assertTrue(set.peek("d"));
    }

    @Test
    @DisplayName("重复添加不增加 size")
    void addIsIdempotent() {
        BoundedSet4j<String> set = BoundedSet4j.lru(5);
        set.add("a");
        set.add("a");
        assertEquals(1, set.size());
    }

    @Test
    @DisplayName("淘汰计数累加")
    void evictedCountAccumulates() {
        BoundedSet4j<String> set = BoundedSet4j.lru(2);
        set.add("a");
        set.add("b");
        assertEquals(0L, set.evictedCount());
        set.add("c");
        assertEquals(1L, set.evictedCount());
    }

    @Test
    @DisplayName("remove 后 size 减少")
    void removeWorks() {
        BoundedSet4j<String> set = BoundedSet4j.fifo(3);
        set.add("a");
        assertTrue(set.remove("a"));
        assertFalse(set.contains("a"));
        assertEquals(0, set.size());
    }

    @Test
    @DisplayName("snapshot 返回副本，可安全用于遍历中删除")
    void snapshotIsSafeToMutate() {
        BoundedSet4j<String> set = BoundedSet4j.lru(5);
        set.add("a");
        set.add("b");

        set.snapshot().forEach(set::remove);
        assertTrue(set.isEmpty());
    }

    @Test
    @DisplayName("clear 清空并保留容量")
    void clearKeepsCapacity() {
        BoundedSet4j<String> set = BoundedSet4j.lru(3);
        set.add("a");
        set.clear();
        assertTrue(set.isEmpty());
        assertEquals(3, set.capacity());
    }
}
