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

import com.asialjim.cache4j.central.redis.AbstractRedisCentralCache4j;
import com.asialjim.cache4j.central.redis.RedisClient4j;
import com.asialjim.cache4j.strategy.CacheStrategy;

/**
 * Spring 环境下的 Redis 中央缓存：把 Redis 客户端与一份策略绑在一起。
 *
 * <p>骨架 {@link AbstractRedisCentralCache4j} 只管 key 布局与读写语义，
 * 但"这个缓存用哪份策略"必须由外部给——本类就是这一层绑定，
 * 让调用方拿到一个可以直接用、不需再传策略的实例。</p>
 */
public class SpringRedisCentralCache4j<V> extends AbstractRedisCentralCache4j<V> {
    private final CacheStrategy cacheStrategy;
    public SpringRedisCentralCache4j(
            RedisClient4j<V> client,
            CacheStrategy cacheStrategy
    ) {

        super(client);
        this.cacheStrategy = cacheStrategy;
    }

    @Override
    public CacheStrategy getCacheStrategy() {
        return this.cacheStrategy;
    }
}
