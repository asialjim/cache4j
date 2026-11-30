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

package com.asialjim.cache4j.central.redis;

/**
 * Redis 访问失败。
 *
 * <p>适配层统一用它包装客户端异常，避免把 Jedis / Lettuce / Spring 的异常类型漏到上层。
 * 上层只需关心"Redis 这次没成"，不必关心是哪家的客户端。</p>
 *
 * @author Asial Jim
 */
public class RedisAccessException4j extends RuntimeException {

    public RedisAccessException4j(String message) {
        super(message);
    }

    public RedisAccessException4j(String message, Throwable cause) {
        super(message, cause);
    }
}
