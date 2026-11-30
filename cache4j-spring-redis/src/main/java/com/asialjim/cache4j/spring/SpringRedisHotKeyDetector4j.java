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

import com.asialjim.cache4j.central.redis.AbstractRedisHotKeyDetector4j;
import com.asialjim.cache4j.central.redis.RedisClient4j;

/**
 * Spring 环境下的 Redis 热度探测器。
 *
 * <p>骨架已经把上报与批量读取的逻辑写好了，只留 {@link #client()} 一个抽象方法。
 * 本类做的就是把注入进来的客户端交出去——没有额外逻辑，
 * 存在的意义是让骨架不必知道依赖从哪来。</p>
 */
public class SpringRedisHotKeyDetector4j extends AbstractRedisHotKeyDetector4j {
    private final RedisClient4j<?> redisClient4j;

    public SpringRedisHotKeyDetector4j(RedisClient4j<?> redisClient4j) {
        this.redisClient4j = redisClient4j;
    }


    @Override
    protected RedisClient4j<?> client() {
        return this.redisClient4j;
    }
}
