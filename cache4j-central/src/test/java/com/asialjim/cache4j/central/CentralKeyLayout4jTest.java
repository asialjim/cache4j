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

package com.asialjim.cache4j.central;

import com.asialjim.cache4j.Cache4jKey;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 三类 key（数据 / 版本 / 热度）的布局。前缀由抽象层钉死，窗口段留给存储层拼——
 * 这条切割线一旦模糊，"换存储就换了一套 key 空间"。
 */
class CentralKeyLayout4jTest {

    private static final CentralKeyLayout4j LAYOUT = CentralKeyLayout4j.INSTANCE;

    @Test
    @DisplayName("数据 key 与 core 里的 centralKey() 完全一致")
    void dataKeyMatchesCoreLayout() {
        Cache4jKey key = new Cache4jKey("order", "order:1001", () -> 1L);
        assertEquals(key.centralKey(), LAYOUT.dataKey(key),
                "布局工具与 core 必须同源，否则写入与读取会落在不同 key 上");
    }

    @Test
    @DisplayName("dataKeyPrefix 就是「key 段为空」的数据 key")
    void dataKeyPrefixEqualsEmptyKeyDataKey() {
        assertEquals(LAYOUT.dataKey("order", ""), LAYOUT.dataKeyPrefix("order"));
        assertTrue(LAYOUT.dataKeyPrefix("order").endsWith(":"), "前缀必须以冒号结尾");
    }

    @Test
    @DisplayName("前缀拼上业务 key 后与 dataKey 一致")
    void prefixConcatenationMatchesDataKey() {
        String prefix = LAYOUT.dataKeyPrefix("order");
        assertEquals(LAYOUT.dataKey("order", "order:1001"), prefix + "order:1001");
    }

    @Test
    @DisplayName("版本 key 与数据 key 共享同一个 hash tag")
    void revisionKeySharesHashTagWithDataKey() {
        String data = LAYOUT.dataKey("order", "k");
        String revision = LAYOUT.revisionKey("order");

        assertEquals(extractTag(data), extractTag(revision),
                "版本与数据必须同槽，否则对账的一次 HMGET 会跨槽被拒");
    }

    @Test
    @DisplayName("热度前缀与数据 key 共享同一个 hash tag")
    void hotKeyPrefixSharesHashTagWithDataKey() {
        String data = LAYOUT.dataKey("order", "k");
        String hot = LAYOUT.hotKeyPrefix("order");

        assertEquals(extractTag(data), extractTag(hot),
                "热度 key 与数据 key 也必须同槽");
    }

    @Test
    @DisplayName("热度前缀以 __hotkey: 结尾，供存储层拼窗口段")
    void hotKeyPrefixEndsWithHotKeySegment() {
        String prefix = LAYOUT.hotKeyPrefix("order");
        assertTrue(prefix.endsWith(":" + CentralKeyLayout4j.HOTKEY_SUFFIX + ":"),
                "实际=" + prefix);
    }

    @Test
    @DisplayName("版本 key 以 __rev 结尾")
    void revisionKeyEndsWithRevisionSegment() {
        assertTrue(LAYOUT.revisionKey("order").endsWith(":" + CentralKeyLayout4j.REVISION_SUFFIX));
    }

    @Test
    @DisplayName("field 规则：业务 key 本身，不二次编码")
    void fieldsAreBusinessKeys() {
        Cache4jKey key = new Cache4jKey("order", "order:1001", () -> 1L);
        assertEquals("order:1001", LAYOUT.revisionField(key));
        assertEquals("order:1001", LAYOUT.hotKeyField(key));
        assertEquals(LAYOUT.revisionField(key), LAYOUT.hotKeyField(key),
                "版本与热度应使用同一套 field 规则");
    }

    @Test
    @DisplayName("前缀里不含保留段，避免 SCAN 误伤")
    void dataKeyPrefixContainsNoReservedSegment() {
        String prefix = LAYOUT.dataKeyPrefix("order");
        assertFalse(prefix.contains(CentralKeyLayout4j.REVISION_SUFFIX));
        assertFalse(prefix.contains(CentralKeyLayout4j.HOTKEY_SUFFIX));
    }

    @Test
    @DisplayName("同 namespace 下不同业务 key 的 hash tag 相同")
    void sameNamespaceSameTag() {
        String a = extractTag(LAYOUT.dataKey("order", "a"));
        String b = extractTag(LAYOUT.dataKey("order", "b"));
        assertEquals(a, b);
    }

    @Test
    @DisplayName("不同 namespace 的 hash tag 不同")
    void differentNamespaceDifferentTag() {
        assertNotEquals(
                extractTag(LAYOUT.dataKey("order", "k")),
                extractTag(LAYOUT.dataKey("customer", "k")));
    }

    private static String extractTag(String key) {
        int start = key.indexOf("#{");
        int end = key.indexOf('}');
        return start < 0 || end < 0 ? null : key.substring(start, end + 1);
    }
}
