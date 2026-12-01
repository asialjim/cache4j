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
import com.asialjim.cache4j.spring.SpringRedisCentralCache4j;
import com.asialjim.cache4j.strategy.CacheStrategy;
import com.asialjim.cache4j.strategy.CacheStrategyProperty;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;


import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * 中央写入必须把版本带回来。
 *
 * <p>这是版本链的起点：上层要拿着这个返回值去写本地副本。一旦在这里丢掉版本，
 * 上层就只能自己再查一次，而"查到的版本"与"刚写的值"未必对应。</p>
 */
class PutAndGetRevisionTest {

    @Test
    @DisplayName("正副本：返回底层写入产生的版本")
    void returnsRevisionFromWrite() {
        RedisSkeletonTest.FakeClient client = new RedisSkeletonTest.FakeClient();
        SpringRedisCentralCache4j<String> cache = new SpringRedisCentralCache4j<>(client, strategy());

        long revision = cache.putAndGetRevision(key("a"), "v", strategy());

        assertEquals(42L, revision, "FakeClient.write 固定返回 42，应原样透上来");
        assertEquals(1, client.writtenKeys.size());
    }

    @Test
    @DisplayName("负副本：同样返回版本")
    void returnsRevisionFromNegativeWrite() {
        RedisSkeletonTest.FakeClient client = new RedisSkeletonTest.FakeClient();
        SpringRedisCentralCache4j<String> cache = new SpringRedisCentralCache4j<>(client, strategy());

        long revision = cache.putAndGetRevision(key("b"), null, strategy());

        assertEquals(43L, revision, "负副本走 writeNegative，它返回 43");
        assertEquals("(negative)", client.writtenKeys.get(0).substring(client.writtenKeys.get(0).length() - 10));
    }

    @Test
    @DisplayName("中央故障 + failOpen：返回 0，上层据此跳过本地更新")
    void returnsZeroWhenCentralBrokenAndFailOpen() {
        // "中央写失败"这条路径由 CentralFailOpenTest 用真实异常覆盖；
        // 这里验证的是"根本没装配中央"时同样返回 0。
        com.asialjim.cache4j.level.CentralCache4j<String> cache =
                new com.asialjim.cache4j.central.UnUsableCentralCache4j<>(strategy());

        assertEquals(0L, cache.putAndGetRevision(key("c"), "v", strategy()),
                "没有中央时不该产生版本，上层据此跳过本地更新");
    }

    private static CacheStrategy strategy() {
        return CacheStrategyProperty.builder()
                .namespace("pr")
                .localStrategy("STATIC")
                .build()
                .cacheStrategy();
    }

    private static Cache4jKey key(String k) {
        return new Cache4jKey("pr", k, () -> 1L);
    }
}
