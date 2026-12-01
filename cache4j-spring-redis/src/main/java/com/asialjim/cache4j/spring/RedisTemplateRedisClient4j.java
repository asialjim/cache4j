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

import com.asialjim.cache4j.Lookup;
import com.asialjim.cache4j.central.redis.RedisAccessException4j;
import com.asialjim.cache4j.central.redis.RedisClient4j;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataAccessException;
import org.springframework.data.redis.connection.RedisConnection;
import org.springframework.data.redis.connection.RedisConnectionCommands;
import org.springframework.data.redis.connection.RedisConnectionFactory;
import org.springframework.data.redis.connection.ReturnType;
import org.springframework.data.redis.core.Cursor;
import org.springframework.data.redis.core.RedisTemplate;
import org.springframework.data.redis.core.ScanOptions;
import org.springframework.data.redis.serializer.RedisSerializer;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * {@link RedisClient4j} 的 Spring Data Redis 实现。
 *
 * <h2>序列化：借用 {@code RedisTemplate} 的序列化器，不自定格式</h2>
 * <p>值的编码交给 {@code template.getValueSerializer()}。这样用户配置什么序列化器，
 * Redis 里就是什么格式——用 {@code redis-cli} 看到的内容和他在别处用同一个
 * {@code RedisTemplate} 看到的一致。若自己定一套 JSON，用户的序列化配置就形同虚设。</p>
 *
 * <h2>脚本执行走低层 {@code connection.eval}</h2>
 * <p>{@code RedisTemplate#execute(script, keys, args...)} 会用 {@code argsSerializer}
 * 把<strong>所有</strong> ARGV 再编码一遍。而这里的参数里既有"已序列化好的值字节"，
 * 又有纯字符串（版本 field、TTL）——再编码一次就毁了。所以自己拼 {@code byte[][]}：
 * keys 在前、args 在后，交给 {@code scriptingCommands().eval}。</p>
 *
 * <h2>负副本：{@link NegativeSentinel4j}</h2>
 * <p>见该类的说明——不用字节前缀，避免破坏序列化器。</p>
 *
 * @param <V> 值类型
 * @author Asial Jim
 */
public class RedisTemplateRedisClient4j<V> implements RedisClient4j<V> {

    private static final Logger log = LoggerFactory.getLogger(RedisTemplateRedisClient4j.class);

    /**
     * 清空 namespace 时单批删除的规模。
     *
     * <p>一千是折中：太小往返次数多，太大则单条命令参数过长、单批耗时抖动明显。
     * 清空是低频操作，差几批没人在意。</p>
     */
    private static final int CLEAR_BATCH = 1_000;

    private static final String TIME_SEPARATOR = "|";

    private final RedisTemplate<String, V> template;
    private final RedisSerializer<V> valueSerializer;
    /**
     * 负副本序列化后的字节。构造时算一次，写负副本时直接用。
     */
    private final byte[] negativeBytes;

    public RedisTemplateRedisClient4j(RedisTemplate<String, V> template) {
        this.template = Objects.requireNonNull(template, "template");
        this.valueSerializer = valueSerializerOf(template);
        // 哨兵不是 V，要按"能序列化任意对象"的视角用它；转换安全的前提是
        // 序列化器的泛型只是声明性的（Jackson 系列都如此）
        this.negativeBytes = anySerializerOf(template).serialize(NegativeSentinel4j.INSTANCE);
        //noinspection ConstantValue
        if (Objects.isNull(this.negativeBytes)) {
            throw new IllegalStateException(
                    "valueSerializer 无法序列化 NegativeSentinel4j，负副本将无法表示；"
                            + "请改用 Jackson2JsonRedisSerializer 或 GenericJackson2sonRedisSerializer");
        }
    }

    // ------------------------------------------------------------------ 值

    @Override
    public Lookup<V> read(String dataKey, String revisionKey, String revisionField) {
        // 值与版本在一次往返里取回：分两次不只是多一趟，还可能读到错位快照
        Object result = eval(RedisScripts4j.READ_WITH_REVISION, ReturnType.MULTI,
                List.of(bytes(dataKey), bytes(revisionKey)),
                List.of(bytes(revisionField)));
        if (!(result instanceof List<?> list) || list.size() < 2) {
            return Lookup.miss();
        }
        long revision = toLong(list.get(0));
        byte[] raw = list.get(1) instanceof byte[] bytes ? bytes : null;
        if (raw == null) {
            // 中央没有这条数据。Miss 不带版本（三态里只有 Hit/Negative 携带），
            // 但"版本非 0 而数据没有"意味着中央删过这条，语义上仍是一次 Miss。
            if (revision != 0L) {
                log.debug("[{}]-{}-{}", "SpringRedis", "读", "版本存在但数据缺失，key=" + dataKey);
            }
            return Lookup.miss();
        }
        V value = valueSerializer.deserialize(raw);
        if (value instanceof NegativeSentinel4j) {
            return Lookup.negative(revision);
        }
        return Lookup.hit(revision, value);
    }

    @Override
    public long write(String dataKey, V value, long ttlSeconds, String revisionKey, String revisionField) {
        byte[] payload = valueSerializer.serialize(value);
        //noinspection ConstantValue
        if (payload == null) {
            throw new RedisAccessException4j("valueSerializer 对值返回了 null，key=" + dataKey);
        }
        return doWrite(RedisScripts4j.WRITE_WITH_REVISION, dataKey, payload, ttlSeconds, revisionKey, revisionField);
    }

    @Override
    public Lookup<V> writeIfAbsent(String dataKey, V value, long ttlSeconds, String revisionKey, String revisionField) {
        byte[] payload = valueSerializer.serialize(value);
        //noinspection ConstantValue
        if (payload == null) {
            throw new RedisAccessException4j("valueSerializer 对值返回了 null，key=" + dataKey);
        }
        // 一次往返同时得到三件事：写没写成、已有的值是什么、它对应哪一版
        Object result = eval(RedisScripts4j.WRITE_IF_ABSENT_WITH_REVISION, ReturnType.MULTI,
                List.of(bytes(dataKey), bytes(revisionKey)),
                List.of(bytes(revisionField), payload, bytes(String.valueOf(Math.max(0L, ttlSeconds)))));
        if (!(result instanceof List<?> list) || list.size() < 3) {
            return Lookup.miss();
        }
        long existed = toLong(list.get(0));
        long revision = toLong(list.get(2));
        if (existed == 1L) {
            // 我们写进去了，没有旧值可交
            return Lookup.miss();
        }
        byte[] raw = list.get(1) instanceof byte[] bytes ? bytes : null;
        if (raw == null || raw.length == 0) {
            return Lookup.miss();
        }
        V existing = valueSerializer.deserialize(raw);
        if (existing instanceof NegativeSentinel4j) {
            return Lookup.negative(revision);
        }
        return Lookup.hit(revision, existing);
    }

    @Override
    public long writeNegative(String dataKey, long ttlSeconds, String revisionKey, String revisionField) {
        return doWrite(RedisScripts4j.WRITE_WITH_REVISION, dataKey, negativeBytes, ttlSeconds, revisionKey, revisionField);
    }

    @SuppressWarnings("SameParameterValue")
    private long doWrite(byte[] script, String dataKey, byte[] payload, long ttlSeconds,
                         String revisionKey, String revisionField) {
        Object result = eval(script, ReturnType.INTEGER,
                List.of(bytes(dataKey), bytes(revisionKey)),
                List.of(bytes(revisionField), payload, bytes(String.valueOf(Math.max(0L, ttlSeconds)))));
        return toLong(result);
    }

    @Override
    public void delete(String dataKey, String revisionKey, String revisionField) {
        eval(RedisScripts4j.DELETE_WITH_REVISION, ReturnType.INTEGER,
                List.of(bytes(dataKey), bytes(revisionKey)),
                List.of(bytes(revisionField)));
    }

    // ------------------------------------------------------------------ 版本

    @Override
    public Map<String, Long> readVersions(String revisionKey, Set<String> fields) {
        if (fields == null || fields.isEmpty()) {
            return Map.of();
        }
        List<String> ordered = new ArrayList<>(fields);
        byte[][] rawFields = new byte[ordered.size()][];
        for (int i = 0; i < ordered.size(); i++) {
            rawFields[i] = bytes(ordered.get(i));
        }
        List<byte[]> raw = execute(connection ->
                connection.hashCommands().hMGet(bytes(revisionKey), rawFields));

        Map<String, Long> result = new HashMap<>(Math.max(16, ordered.size() * 2));
        if (raw == null) {
            return result;
        }
        for (int i = 0; i < ordered.size() && i < raw.size(); i++) {
            Long revision = parseRevision(text(raw.get(i)));
            if (revision != null) {
                result.put(ordered.get(i), revision);
            }
            // 取不到 = 中央没有这个 key，不放进结果；上层据此清掉本地副本
        }
        return result;
    }

    private static Long parseRevision(String stored) {
        if (stored == null || stored.isEmpty()) {
            return null;
        }
        int at = stored.indexOf(TIME_SEPARATOR);
        String revisionPart = at < 0 ? stored : stored.substring(0, at);
        try {
            return Long.parseLong(revisionPart.trim());
        } catch (NumberFormatException e) {
            return null;
        }
    }

    // ------------------------------------------------------------------ 清空

    @Override
    public void clearByPrefix(String prefix) {
        try {
            ScanOptions options = ScanOptions.scanOptions()
                    .match(prefix + "*")
                    .count(CLEAR_BATCH)
                    .build();
            List<byte[]> batch = new ArrayList<>(CLEAR_BATCH);
            try (Cursor<byte[]> cursor = execute(connection -> connection.keyCommands().scan(options))) {
                while (cursor.hasNext()) {
                    batch.add(cursor.next());
                    if (batch.size() >= CLEAR_BATCH) {
                        unlink(batch);
                        batch = new ArrayList<>(CLEAR_BATCH);
                    }
                }
            }
            if (!batch.isEmpty()) {
                unlink(batch);
            }
        } catch (RedisAccessException4j e) {
            throw e;
        } catch (RuntimeException e) {
            throw new RedisAccessException4j("清空前缀失败：" + prefix, e);
        }
    }

    private void unlink(List<byte[]> keys) {
        byte[][] array = keys.toArray(new byte[0][]);
        execute(connection -> connection.keyCommands().unlink(array));
    }

    // ------------------------------------------------------------------ 热度

    @Override
    public Map<String, Long> accumulateHotKey(String hotKeyPrefix, long windowSeconds, Map<String, Long> deltas) {
        if (deltas == null || deltas.isEmpty()) {
            return Map.of();
        }
        List<byte[]> args = new ArrayList<>(deltas.size() * 2 + 3);
        args.add(bytes(hotKeyPrefix));
        args.add(bytes(String.valueOf(Math.max(1L, windowSeconds))));
        // 当前窗口 TTL：保留两个窗口，供"读时合并"
        args.add(bytes(String.valueOf(Math.max(1L, windowSeconds) * 2L)));
        deltas.forEach((key, delta) -> {
            args.add(bytes(key));
            args.add(bytes(String.valueOf(delta == null ? 0L : delta)));
        });
        Object result = eval(RedisScripts4j.ACCUMULATE_HOTKEY, ReturnType.MULTI, List.of(), args);
        return flatten(result);
    }

    @Override
    public Map<String, Long> readHotKeyCounts(String hotKeyPrefix, long windowSeconds, Set<String> fields) {
        if (fields == null || fields.isEmpty()) {
            return Map.of();
        }
        List<byte[]> args = new ArrayList<>(fields.size() + 2);
        args.add(bytes(hotKeyPrefix));
        args.add(bytes(String.valueOf(Math.max(1L, windowSeconds))));
        fields.forEach(field -> args.add(bytes(field)));
        Object result = eval(RedisScripts4j.READ_HOTKEY, ReturnType.MULTI, List.of(), args);
        return flatten(result);
    }

    /**
     * 把 Lua 脚本返回的嵌套结果摊平成 {@code key -> 数值}。
     *
     * <p>批量读版本时脚本返回的是"每个分片一组"的嵌套结构，而调用方只想按 key 查版本，
     * 所以在这里一次性摊平。空值与非法条目直接跳过，不抛异常——
     * 少一个 key 的版本只会让它多回源一次，不值得让整次对账失败。</p>
     *
     * @param raw 脚本原始返回值
     * @return 摊平后的 key 到数值映射
     */
    private static Map<String, Long> flatten(Object raw) {
        if (!(raw instanceof List<?> list) || list.isEmpty()) {
            return Map.of();
        }
        Map<String, Long> result = new LinkedHashMap<>(Math.max(16, list.size()));
        for (int i = 0; i + 1 < list.size(); i += 2) {
            String field = text((byte[]) list.get(i));
            if (field != null) {
                result.put(field, toLong(list.get(i + 1)));
            }
        }
        return result;
    }

    // ------------------------------------------------------------------ 其他

    @Override
    public long timeSeconds() {
        Long millis = execute(connection -> connection.serverCommands().time());
        if (millis == null) {
            throw new RedisAccessException4j("Redis TIME 返回空值");
        }
        return millis / 1000L;
    }

    @Override
    public boolean ping() {
        try {
            String pong = execute(RedisConnectionCommands::ping);
            return pong != null;
        } catch (RuntimeException e) {
            log.debug("[{}]-{}-{}", "SpringRedis", "探活", "失败：" + e);
            return false;
        }
    }

    @Override
    public void close() {
        // 连接由 RedisConnectionFactory 管理，这里不持有需要释放的资源
    }

    // ------------------------------------------------------------------ 内部

    /**
     * 执行一段脚本。
     *
     * @param script     脚本文本
     * @param returnType 返回类型
     * @param keys       KEYS
     * @param args       ARGV
     * @return 脚本返回值
     */
    private Object eval(byte[] script, ReturnType returnType, List<byte[]> keys, List<byte[]> args) {
        byte[][] keysAndArgs = new byte[keys.size() + args.size()][];
        for (int i = 0; i < keys.size(); i++) {
            keysAndArgs[i] = keys.get(i);
        }
        for (int i = 0; i < args.size(); i++) {
            keysAndArgs[keys.size() + i] = args.get(i);
        }
        return execute(connection -> connection.scriptingCommands()
                .eval(script, returnType, keys.size(), keysAndArgs));
    }

    private <T> T execute(ConnectionCallback4j<T> callback) {
        try (RedisConnection connection = connectionFactory().getConnection()) {
            return callback.doInConnection(connection);
        } catch (DataAccessException e) {
            throw new RedisAccessException4j("Redis 访问失败", e);
        }
    }

    private RedisConnectionFactory connectionFactory() {
        RedisConnectionFactory factory = template.getConnectionFactory();
        if (factory == null) {
            throw new RedisAccessException4j("RedisTemplate 未配置 ConnectionFactory");
        }
        return factory;
    }

    @SuppressWarnings("unchecked")
    private static RedisSerializer<Object> anySerializerOf(RedisTemplate<?, ?> template) {
        RedisSerializer<?> serializer = template.getValueSerializer();
        if (serializer == null) {
            throw new IllegalStateException("RedisTemplate 未配置 valueSerializer，无法确定值的编码格式");
        }
        return (RedisSerializer<Object>) serializer;
    }

    @SuppressWarnings("unchecked")
    private static <V> RedisSerializer<V> valueSerializerOf(RedisTemplate<String, V> template) {
        RedisSerializer<?> serializer = template.getValueSerializer();
        if (serializer == null) {
            throw new IllegalStateException("RedisTemplate 未配置 valueSerializer，无法确定值的编码格式");
        }
        return (RedisSerializer<V>) serializer;
    }

    private static byte[] bytes(String text) {
        return text == null ? new byte[0] : text.getBytes(StandardCharsets.UTF_8);
    }

    private static String text(byte[] bytes) {
        return bytes == null ? null : new String(bytes, StandardCharsets.UTF_8);
    }

    private static long toLong(Object value) {
        if (value instanceof Number number) {
            return number.longValue();
        }
        if (value instanceof byte[] bytes) {
            try {
                return Long.parseLong(text(bytes).trim());
            } catch (NumberFormatException | NullPointerException e) {
                return 0L;
            }
        }
        return 0L;
    }

    /**
     * 与 Spring 的 {@code RedisCallback} 同形，但允许抛运行时异常、返回值非空。
     *
     * @param <T> 返回类型
     */
    @FunctionalInterface
    private interface ConnectionCallback4j<T> {
        T doInConnection(RedisConnection connection);
    }
}
