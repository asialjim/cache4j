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

package com.asialjim.cache4j.spring;

import com.asialjim.cache4j.central.redis.AbstractRedisKeyVersionDetector4j;
import com.asialjim.cache4j.central.redis.RedisClient4j;

/**
 * Spring 环境下的 Redis 版本探测器。
 *
 * <p>与热度探测器同构：骨架负责批量读版本，本类只提供客户端。</p>
 *
 * <p>版本探测是对账的输入——本地副本是否过期，全靠这里读回来的中央版本判断。</p>
 */
public class SpringRedisKeyVersionDetector4j extends AbstractRedisKeyVersionDetector4j {
    private final RedisClient4j<?> redisClient4j;

    public SpringRedisKeyVersionDetector4j(RedisClient4j<?> redisClient4j) {
        this.redisClient4j = redisClient4j;
    }

    @Override
    protected RedisClient4j<?> client() {
        return redisClient4j;
    }
}
