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

import java.nio.charset.StandardCharsets;

/**
 * 本适配层需要的 Lua 脚本。
 *
 * <p>全部脚本都用 {@code redis.call('TIME')} 取服务端时间——版本号和热度窗口都由它决定。
 * 客户端传进来的时间一概不用：多节点、跨时区、NTP 失准，只能靠"问同一个 Redis"消除。
 * （时区本身不是问题，{@code currentTimeMillis} 是 UTC epoch，跨时区取值相同。）</p>
 *
 * @author Asial Jim
 */
public final class RedisScripts4j {

    private RedisScripts4j() {
    }

    /**
     * 取服务端毫秒时间，拼在每个脚本开头。
     */
    private static final String TIME = """
            local t = redis.call('TIME')
            local nowMillis = tonumber(t[1]) * 1000 + math.floor(tonumber(t[2]) / 1000)
            """;

    /**
     * 读值 + 读版本，<strong>一次往返</strong>。
     *
     * <pre>
     * KEYS[1] = 数据 key   KEYS[2] = 版本 HASH key   ARGV[1] = 版本 field
     * 返回    = { revision, value 或 false }
     * </pre>
     *
     * <p>值与版本分属两个 key，分两次读就是两次往返；而且两次之间若有写入，
     * 会读到"值已更新、版本还是旧"的错位快照。一次脚本里取出来才是同一个时点。</p>
     *
     * <p>数据不存在时仍返回版本（可能是 0），让调用方自己决定怎么解读：
     * 版本非 0 而数据没有，说明中央删过这条。</p>
     */
    public static final byte[] READ_WITH_REVISION = """
            local value = redis.call('GET', KEYS[1])
            local rev = redis.call('HGET', KEYS[2], ARGV[1])
            local revision = 0
            if rev then
                revision = tonumber(string.match(rev, '^(%d+)')) or 0
            end
            return {revision, value or false}
            """.getBytes(StandardCharsets.UTF_8);

    /**
     * 写值 + 更新版本，<strong>原子</strong>。
     *
     * <pre>
     * KEYS[1] = 数据 key        KEYS[2] = 版本 HASH key
     * ARGV[1] = 版本 field      ARGV[2] = 已序列化的值字节
     * ARGV[3] = TTL 秒数（&lt;= 0 不过期）
     * 返回    = 新版本号
     * </pre>
     *
     * <p>版本取 {@code max(now, cur + 1)}：既保证"每次写都不同"，又不依赖节点间时钟同步
     * ——比较时只看是否相等，不看大小。</p>
     */
    public static final byte[] WRITE_WITH_REVISION = bytes(TIME + """
            local field = ARGV[1]
            local ttl = tonumber(ARGV[3])
            local cur = redis.call('HGET', KEYS[2], field)
            local rev = nowMillis
            if cur then
                local curRev = tonumber(string.match(cur, '^(%d+)'))
                if curRev and curRev >= rev then
                    rev = curRev + 1
                end
            end
            local expireAt = 0
            if ttl > 0 then
                expireAt = nowMillis + ttl * 1000
                redis.call('SET', KEYS[1], ARGV[2], 'EX', ttl)
            else
                redis.call('SET', KEYS[1], ARGV[2])
            end
            redis.call('HSET', KEYS[2], field, rev .. '|' .. expireAt)
            return rev
            """);

    /**
     * 删除数据 + 删除版本，<strong>原子</strong>。
     *
     * <pre>
     * KEYS[1] = 数据 key   KEYS[2] = 版本 HASH key   ARGV[1] = 版本 field
     * </pre>
     *
     * <p>不保留 tombstone：对账时"本地有、中央缺 field"本身就表示已删除。</p>
     */
    /**
     * 条件写：数据已存在就什么都不做。
     *
     * 与 WRITE_WITH_REVISION 的差别只有开头那个 EXISTS 判断，
     * 但就是这一点决定了它必须是一段独立脚本：判定与写入在同一个 Lua 里执行才有原子性。
     * 如果拆成客户端先查再写，中间那段窗口足够让另一个线程也判定为"不存在"，
     * 于是两个写入者都以为自己是第一个——后写的静默覆盖先写的。
     *
     * 已存在时返回 -1，且不动版本：没写数据就没有新版本，
     * 平白推进版本只会让其他节点的副本无谓失效一次。
     */
    public static final byte[] WRITE_IF_ABSENT_WITH_REVISION = bytes(TIME + """
            local field = ARGV[1]
            local ttl = tonumber(ARGV[3])
            if redis.call('EXISTS', KEYS[1]) == 1 then
                local payload = redis.call('GET', KEYS[1])
                local cur = redis.call('HGET', KEYS[2], field)
                local rev = 0
                if cur then
                    local curRev = tonumber(string.match(cur, '^(%d+)'))
                    if curRev then
                        rev = curRev
                    end
                end
                return { 0, payload or '', rev }
            end
            local cur = redis.call('HGET', KEYS[2], field)
            local rev = nowMillis
            if cur then
                local curRev = tonumber(string.match(cur, '^(%d+)'))
                if curRev and curRev >= rev then
                    rev = curRev + 1
                end
            end
            local expireAt = 0
            if ttl > 0 then
                expireAt = nowMillis + ttl * 1000
                redis.call('SET', KEYS[1], ARGV[2], 'EX', ttl)
            else
                redis.call('SET', KEYS[1], ARGV[2])
            end
            redis.call('HSET', KEYS[2], field, rev .. '|' .. expireAt)
            return { 1, '', rev }
            """);

    public static final byte[] DELETE_WITH_REVISION = """
            redis.call('DEL', KEYS[1])
            redis.call('HDEL', KEYS[2], ARGV[1])
            return 1
            """.getBytes(StandardCharsets.UTF_8);

    /**
     * 累加热度并读回合并后的计数。
     *
     * <pre>
     * KEYS      = 空（窗口 key 由脚本自己拼，同 hash tag 保证同槽）
     * ARGV[1]   = 热度 key 前缀（以冒号结尾）
     * ARGV[2]   = hotWindow（秒）
     * ARGV[3]   = 当前窗口的 TTL（通常 2 × hotWindow）
     * ARGV[4..] = field, delta, field, delta ...
     * 返回      = field, count, field, count ...
     * </pre>
     *
     * <p><strong>窗口在这里算</strong>：让调用方先 {@code TIME} 再拼 key 是两次往返，
     * 而窗口本来就该由服务端时间决定。</p>
     */
    public static final byte[] ACCUMULATE_HOTKEY = bytes(TIME + """
            local prefix = ARGV[1]
            local window = math.max(1, tonumber(ARGV[2]) or 30)
            local ttl = tonumber(ARGV[3])
            local windowStart = math.floor(nowMillis / 1000 / window) * window
            local curKey = prefix .. windowStart
            local prevKey = prefix .. (windowStart - window)

            local fields = {}
            local deltas = {}
            for i = 4, #ARGV, 2 do
                fields[#fields + 1] = ARGV[i]
                deltas[#deltas + 1] = tonumber(ARGV[i + 1]) or 0
            end
            for i = 1, #fields do
                if deltas[i] ~= 0 then
                    redis.call('HINCRBY', curKey, fields[i], deltas[i])
                end
            end
            if ttl > 0 then
                redis.call('EXPIRE', curKey, ttl)
            end

            local out = {}
            for i = 1, #fields do
                local a = tonumber(redis.call('HGET', curKey, fields[i]) or '0')
                local b = tonumber(redis.call('HGET', prevKey, fields[i]) or '0')
                out[#out + 1] = fields[i]
                out[#out + 1] = a + b
            end
            return out
            """);

    /**
     * 只读热度（不累加），同样合并相邻两个窗口。
     *
     * <pre>
     * KEYS      = 空
     * ARGV[1]   = 热度 key 前缀   ARGV[2] = hotWindow（秒）   ARGV[3..] = field
     * 返回      = field, count ...
     * </pre>
     */
    public static final byte[] READ_HOTKEY = bytes(TIME + """
            local prefix = ARGV[1]
            local window = math.max(1, tonumber(ARGV[2]) or 30)
            local windowStart = math.floor(nowMillis / 1000 / window) * window
            local curKey = prefix .. windowStart
            local prevKey = prefix .. (windowStart - window)

            local out = {}
            for i = 3, #ARGV do
                local a = tonumber(redis.call('HGET', curKey, ARGV[i]) or '0')
                local b = tonumber(redis.call('HGET', prevKey, ARGV[i]) or '0')
                out[#out + 1] = ARGV[i]
                out[#out + 1] = a + b
            end
            return out
            """);

    private static byte[] bytes(String script) {
        return script.getBytes(StandardCharsets.UTF_8);
    }
}
