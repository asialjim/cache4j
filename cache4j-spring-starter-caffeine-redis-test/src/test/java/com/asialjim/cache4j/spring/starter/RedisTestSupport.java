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

import org.junit.jupiter.api.Assumptions;
import org.springframework.data.redis.connection.RedisStandaloneConfiguration;
import org.springframework.data.redis.connection.lettuce.LettuceConnectionFactory;
import org.springframework.data.redis.core.RedisTemplate;
import org.springframework.data.redis.serializer.GenericJackson2JsonRedisSerializer;
import org.springframework.data.redis.serializer.GenericJacksonJsonRedisSerializer;
import org.springframework.data.redis.serializer.RedisSerializer;
import org.springframework.data.redis.serializer.StringRedisSerializer;

/**
 * 真实 Redis 的集成测试支撑：连接、模板、可用性探测。
 *
 * <p>Redis 不可达时用 {@link Assumptions#assumeTrue} 跳过，<strong>不让整个构建失败</strong>——
 * 集成测试依赖外部环境，缺席属于正常情况。</p>
 *
 * <p>连接参数可用 {@code -Dcache4j.test.redis.host / port} 覆盖。</p>
 */
final class RedisTestSupport {

    private RedisTestSupport() {
    }

    static String host() {
        return System.getProperty("cache4j.test.redis.host", "127.0.0.1");
    }

    static int port() {
        return Integer.getInteger("cache4j.test.redis.port", 6379);
    }

    /**
     * 建立连接工厂；不可达时让测试跳过。
     *
     * @return 连接工厂
     */
    static LettuceConnectionFactory connectionFactory() {
        RedisStandaloneConfiguration configuration =
                new RedisStandaloneConfiguration(host(), port());
        String password = System.getProperty("cache4j.test.redis.password");
        if (password != null && !password.isEmpty()) {
            configuration.setPassword(password);
        }
        LettuceConnectionFactory factory = new LettuceConnectionFactory(configuration);
        factory.afterPropertiesSet();

        boolean reachable;
        try (var connection = factory.getConnection()) {
            reachable = "PONG".equalsIgnoreCase(connection.ping());
        } catch (RuntimeException e) {
            reachable = false;
        }
        Assumptions.assumeTrue(reachable,
                () -> "Redis 不可达（" + host() + ":" + port() + "），跳过集成测试");
        return factory;
    }

    /**
     * 一个与项目默认配置一致的模板：key 用字符串，值用 JSON。
     *
     * <p>值的序列化器必须能处理任意对象——负副本走的是哨兵对象，
     * 若用只能处理特定类型的序列化器会直接失败。</p>
     *
     * @param factory 连接工厂
     * @return 模板
     */
    static RedisTemplate<String, Object> template(LettuceConnectionFactory factory) {
        RedisTemplate<String, Object> template = new RedisTemplate<>();
        template.setConnectionFactory(factory);
        template.setKeySerializer(new StringRedisSerializer());
        template.setHashKeySerializer(new StringRedisSerializer());
        template.setValueSerializer(valueSerializer());
        template.setHashValueSerializer(new StringRedisSerializer());
        template.afterPropertiesSet();
        return template;
    }

    /**
     * 值的序列化器。
     *
     * <p>刻意用<strong>默认配置</strong>的 {@link GenericJacksonJsonRedisSerializer}：
     * 不关 {@code FAIL_ON_EMPTY_BEANS}、不改 typing 策略。
     * 负副本能正常往返，靠的是 {@code NegativeSentinel4j} 本身满足三个条件
     * （有属性、非 final、有公开无参构造），而不是靠测试侧放宽序列化配置。</p>
     *
     * <p>如果哪天有人把它改回空对象或加回 {@code final}，这里的负副本用例会立刻红。</p>
     */
    private static RedisSerializer<Object> valueSerializer() {
        return GenericJacksonJsonRedisSerializer.builder().enableUnsafeDefaultTyping().build();
    }

    /**
     * 清理本测试写过的东西，避免污染环境。
     *
     * @param factory 连接工厂
     * @param prefix  要清空的前缀
     */
    static void cleanup(LettuceConnectionFactory factory, String prefix) {
        try (var connection = factory.getConnection()) {
            var keys = connection.keyCommands().keys((prefix + "*").getBytes(java.nio.charset.StandardCharsets.UTF_8));
            if (keys != null && !keys.isEmpty()) {
                connection.keyCommands().unlink(keys.toArray(new byte[0][]));
            }
        }
    }

}
