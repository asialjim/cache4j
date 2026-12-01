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

package com.asialjim.cache4j.spring.starter;

import com.asialjim.cache4j.Cache4jKey;
import com.asialjim.cache4j.Lookup;
import com.asialjim.cache4j.central.redis.RedisKeyLayout4j;
import com.asialjim.cache4j.spring.SpringRedisCentralCache4j;
import com.asialjim.cache4j.strategy.CacheStrategy;
import com.asialjim.cache4j.strategy.CacheStrategyProperty;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 条件写的原子语义验证。
 *
 * <p>要证明的是：<b>"判定不存在"与"写入"是一次完成的</b>，而不是客户端先查再写。
 * 后者在并发下会让两个调用者都判定为不存在，后写的静默覆盖先写的。</p>
 */
class PutIfAbsentTest {

    private static final long STUB_REVISION = 44L;

    @Test
    @DisplayName("首次写：写入成功，返回 Miss 表示没有旧值")
    void firstWriteSucceeds() {
        RedisSkeletonTest.FakeClient client = new RedisSkeletonTest.FakeClient();
        SpringRedisCentralCache4j<String> cache = new SpringRedisCentralCache4j<>(client, strategy());

        Lookup<String> result = cache.putIfAbsent(key("a"), "v1", strategy());

        assertTrue(result.isMiss(), "写入成功时没有旧值可返回");
        assertEquals(1, client.writtenKeys.size(), "应该真的写了一次");
    }

    @Test
    @DisplayName("已存在：不写，返回已有的那份")
    void existingIsReturnedWithoutWriting() {
        RedisSkeletonTest.FakeClient client = new RedisSkeletonTest.FakeClient();
        SpringRedisCentralCache4j<String> cache = new SpringRedisCentralCache4j<>(client, strategy());
        // 预置：这个 key 已经有了
        client.reads.put(RedisKeyLayout4j.INSTANCE.dataKey(key("b")), Lookup.hit(1L, "original"));

        Lookup<String> result = cache.putIfAbsent(key("b"), "v2", strategy());

        assertTrue(!result.isMiss(), "已存在时必须把旧值交出来");
        assertEquals("original", result.optional().orElse(null), "不能返回我们想写的新值");
        assertEquals(0, client.writtenKeys.size(), "已存在时一次都不该写");
    }

    @Test
    @DisplayName("连续两次写同一个 key：第二次必定失败返回旧值")
    void secondCallSeesFirstWrite() {
        RedisSkeletonTest.FakeClient client = new RedisSkeletonTest.FakeClient();
        SpringRedisCentralCache4j<String> cache = new SpringRedisCentralCache4j<>(client, strategy());
        Cache4jKey k = key("c");

        Lookup<String> first = cache.putIfAbsent(k, "v1", strategy());
        Lookup<String> second = cache.putIfAbsent(k, "v2", strategy());

        assertTrue(first.isMiss(), "第一次应该写成功");
        assertEquals("v1", second.optional().orElse(null),
                "第二次必须拿回第一次写进去的值，而不是自己想写的 v2");
        assertEquals(1, client.writtenKeys.size(),
                "只该写入一次——第二次必须被存储侧的 EXISTS 挡住");
    }

    private static CacheStrategy strategy() {
        return CacheStrategyProperty.builder()
                .namespace("pia")
                .localStrategy("NONE")
                .build()
                .cacheStrategy();
    }

    private static Cache4jKey key(String k) {
        return new Cache4jKey("pia", k, () -> STUB_REVISION);
    }
}
