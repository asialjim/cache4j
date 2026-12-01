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
 * 全部 Redis Lua 脚本集中在这里。
 *
 * <h2>为什么每段都要用 Lua</h2>
 * <p>缓存里每一次写都要同时改两处：数据本身和它的版本号。这两件事必须原子——
 * 如果分两次往返，中间失败就会留下"数据更新了但版本没变"，于是别的节点全都
 * 认为自己的旧副本还是新的，而且永远发现不了。</p>
 *
 * <p>读同样需要原子：一次往返同时取回值与版本，避免"值和版本来自两个不同时刻"的错位快照。</p>
 *
 * <h2>时间一律取 {@code redis.call('TIME')}</h2>
 * <p>版本号用<b>中央</b>时钟打底，不用各节点的本地时钟。本地时钟不可信——
 * 没同步 NTP、容器长期漂移、云主机迁移跳变都会让它偏。版本比较本身只看
 * "相不相等"，所以不需要各节点时钟同步；但版本必须单调，而这只能在中央保证。</p>
 *
 * <h2>脚本清单</h2>
 * <ul>
 *   <li>{@link #READ_WITH_REVISION} —— 值与版本一次取回；</li>
 *   <li>{@link #WRITE_WITH_REVISION} —— 写值 + 推进版本，返回新版本；</li>
 *   <li>{@link #WRITE_IF_ABSENT_WITH_REVISION} —— 条件写，已存在时把旧值一起带回；</li>
 *   <li>{@link #DELETE_WITH_REVISION} —— 删值 + 删版本 field；</li>
 *   <li>{@link #ACCUMULATE_HOTKEY} —— 按窗口累加热度；</li>
 *   <li>{@link #READ_HOTKEY} —— 批量读窗口热度。</li>
 * </ul>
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
     * 条件写：数据已存在就什么都不做。
     * <p>
     * 与 WRITE_WITH_REVISION 的差别只有开头那个 EXISTS 判断，
     * 但就是这一点决定了它必须是一段独立脚本：判定与写入在同一个 Lua 里执行才有原子性。
     * 如果拆成客户端先查再写，中间那段窗口足够让另一个线程也判定为"不存在"，
     * 于是两个写入者都以为自己是第一个——后写的静默覆盖先写的。
     * <p>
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
