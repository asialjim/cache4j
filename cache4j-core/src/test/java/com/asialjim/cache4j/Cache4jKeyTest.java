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
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * key 布局是跨层协议：本地与中央必须能各自稳定地算出同一个字符串，
 * 且同一 namespace 的各类 key 必须落在同一个集群槽位。
 */
class Cache4jKeyTest {

    private static Cache4jKey key(String namespace, String key, Long version) {
        return new Cache4jKey(namespace, key, () -> version);
    }

    @Test
    @DisplayName("localKey 带版本：版本变化即换 key")
    void localKeyIncludesVersion() {
        String v1 = key("ns", "k", 1L).localKey();
        String v2 = key("ns", "k", 2L).localKey();

        assertNotEquals(v1, v2,
                "本地 key 必须包含版本，否则旧副本会被当新副本读到");
    }

    @Test
    @DisplayName("版本为空时用固定占位，不抛异常")
    void localKeyHandlesMissingVersion() {
        String nullVersion = key("ns", "k", null).localKey();
        String noSupplier = new Cache4jKey("ns", "k", null).localKey();

        assertTrue(nullVersion.contains("NONE-VERSION"));
        assertTrue(noSupplier.contains("NONE-VERSION"));
        assertEquals(nullVersion, noSupplier, "两种「没有版本」的情形应产出同一个 key");
    }

    @Test
    @DisplayName("centralKey 的 hash tag 只由 namespace 决定")
    void centralKeyHashTagDependsOnNamespaceOnly() {
        String a = key("order", "k1", 1L).centralKey();
        String b = key("order", "k2", 99L).centralKey();

        String tagA = extractTag(a);
        String tagB = extractTag(b);

        assertTrue(tagA != null);
        assertEquals(tagA, tagB,
                "同 namespace 的不同 key 必须同槽，否则对账无法一次 HMGET 读多个 field");
    }

    @Test
    @DisplayName("不同 namespace 的 hash tag 通常不同")
    void centralKeyHashTagDiffersByNamespace() {
        String tagA = extractTag(key("order", "k", 1L).centralKey());
        String tagB = extractTag(key("customer", "k", 1L).centralKey());

        assertNotEquals(tagA, tagB);
    }

    @Test
    @DisplayName("centralKey 不含本地前缀")
    void centralKeyIsSeparateNamespaceFromLocalKey() {
        Cache4jKey k = key("ns", "k", 1L);
        assertTrue(k.localKey().startsWith("C4J-L1:"));
        assertTrue(k.centralKey().startsWith("C4J-L2:"),
                "本地与中央必须使用不同的 key 前缀，避免误删或误读");
    }

    private static String extractTag(String key) {
        int start = key.indexOf("#{");
        int end = key.indexOf('}');
        return start < 0 || end < 0 ? null : key.substring(start, end + 1);
    }
}
