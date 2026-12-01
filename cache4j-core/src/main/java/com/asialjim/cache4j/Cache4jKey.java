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

package com.asialjim.cache4j;

import java.nio.charset.StandardCharsets;
import java.util.Objects;
import java.util.function.Supplier;

/**
 * 缓存键：命名空间 + 业务 key + 版本读取器。
 *
 * <h2>为什么要带版本</h2>
 * <p>本地副本靠版本判断新鲜度。同一个逻辑 key 在不同版本下是不同的本地条目——
 * 版本一变，拼出来的 {@code localKey} 就变，旧副本自然不命中，不需要遍历清理。
 * 这就是 {@link #localKey()} 把版本拼进去的原因。</p>
 *
 * <p>版本用 {@link Supplier} 延迟读取而不是构造时算好：版本随时间变化，
 * 提前取出来会让这份 key 立刻过期。只持有"怎么读"，不持有"读到的值"。</p>
 *
 * <h2>本地键与中央键是两套布局</h2>
 * <ul>
 *   <li>{@link #localKey()} —— 带版本、不带 hash tag，因为本地就是自己进程内的一个 map；</li>
 *   <li>{@link #centralKey()} —— 不带版本、带 Cluster hash tag，因为版本单独存在
 *       {@code __rev} HASH 里，而 hash tag 保证同 namespace 的 key 落在同一个槽，
 *       让"改数据 + 改版本"能在一个 Lua 里完成。</li>
 * </ul>
 *
 * <h2>值相等语义</h2>
 * <p>record 默认的 equals 会连 {@code versionSupplier} 一起比，而两个不同的 lambda
 * 永远不相等。所以 {@code Cache4jKey} <b>不能</b>当 map 的 key 用——
 * 要用 {@link #localKey()} 或 {@link #centralKey()} 这类字符串。</p>
 *
 * @param namespace       命名空间
 * @param key             业务 key（已编码）
 * @param versionSupplier 版本读取器；可为 {@code null}，表示这份 key 不区分版本
 * @author Asial Jim
 */
public record Cache4jKey(String namespace, String key, Supplier<Long> versionSupplier) {

    /**
     * 本地缓存键，形如 {@code C4J-L1:{namespace}:{key}:{version}}。
     *
     * <h2>版本为什么放进 key</h2>
     * <p>这是本地副本的失效机制本身：版本一变，拼出来的 key 就变，旧副本<b>自然</b>不再命中，
     * 不需要遍历清理。所以本地缓存里可能同时存在同一个逻辑 key 的多个版本副本，
     * 它们会各自按 TTL 过期或被容量淘汰掉。</p>
     *
     * <p>{@code L1} 指第一层（本地）；中央层见 {@link #centralKey()}。</p>
     *
     * <h2>取不到版本时用 NONE-VERSION</h2>
     * <p>不用 {@code null} 或空串，是为了让这个 key 看起来仍然是一个正常的、
     * 带版本的 key——它只是"版本未知"。这样日志里一眼能看出是版本没取到，
     * 而不是 key 拼错了。</p>
     *
     * @return 本地缓存键
     */
    public String localKey() {
        String version = null;
        if (Objects.nonNull(versionSupplier)) {
            Long l = versionSupplier.get();
            if (Objects.nonNull(l))
                version = String.valueOf(l);
        }

        if (Objects.isNull(version))
            version = "NONE-VERSION";

        return String.format("C4J-L1:%s:%s:%s", namespace, key, version);
    }

    /**
     * 中央缓存键，形如 {@code C4J-L2:{namespace}:#{hashTag}:{key}}。
     *
     * <h2>为什么不带版本</h2>
     * <p>与本地相反：中央是所有节点共享的那一份，同一个逻辑 key 只能有一个值。
     * 版本单独存在每 namespace 的 {@code __rev} HASH 里，与数据分开——
     * 这样对账时只读版本、不读数据值，代价小得多。</p>
     *
     * <h2>{@code #{}} 是 Redis Cluster 的 hash tag</h2>
     * <p>Cluster 按 key 的 CRC16 取模分 16384 个槽。把 namespace 的哈希包进
     * <code>#{}</code> 后，<b>同一 namespace 下的所有 key 都落到同一个槽</b>——
     * 这是必须的：写入要在一个 Lua 里同时改数据与版本，而 Cluster 只允许
     * 单次脚本操作同一个槽内的 key。</p>
     *
     * <p>代价是热点会集中在一个节点上，换来的是"版本与数据永远一致"。
     * 对缓存的元数据来说这个交换是划算的。</p>
     *
     * @return 中央缓存键
     */
    public String centralKey() {
        String hash = hashTag(namespace);
        String template = "C4J-L2:%s:#{%s}:%s";
        return String.format(template, namespace, hash, key);
    }

    private static final int[] CRC16_TABLE = {
            0x0000, 0x1021, 0x2042, 0x3063, 0x4084, 0x50a5, 0x60c6, 0x70e7,
            0x8108, 0x9129, 0xa14a, 0xb16b, 0xc18c, 0xd1ad, 0xe1ce, 0xf1ef,
            0x1231, 0x0210, 0x3273, 0x2252, 0x52b5, 0x4294, 0x72f7, 0x62d6,
            0x9339, 0x8318, 0xb37b, 0xa35a, 0xd3bd, 0xc39c, 0xf3ff, 0xe3de,
            0x2462, 0x3443, 0x0420, 0x1401, 0x64e6, 0x74c7, 0x44a4, 0x5485,
            0xa56a, 0xb54b, 0x8528, 0x9509, 0xe5ee, 0xf5cf, 0xc5ac, 0xd58d,
            0x3653, 0x2672, 0x1611, 0x0630, 0x76d7, 0x66f6, 0x5695, 0x46b4,
            0xb75b, 0xa77a, 0x9719, 0x8738, 0xf7df, 0xe7fe, 0xd79d, 0xc7bc,
            0x48c4, 0x58e5, 0x6886, 0x78a7, 0x0840, 0x1861, 0x2802, 0x3823,
            0xc9cc, 0xd9ed, 0xe98e, 0xf9af, 0x8948, 0x9969, 0xa90a, 0xb92b,
            0x5af5, 0x4ad4, 0x7ab7, 0x6a96, 0x1a71, 0x0a50, 0x3a33, 0x2a12,
            0xdbfd, 0xcbdc, 0xfbbf, 0xeb9e, 0x9b79, 0x8b58, 0xbb3b, 0xab1a,
            0x6ca6, 0x7c87, 0x4ce4, 0x5cc5, 0x2c22, 0x3c03, 0x0c60, 0x1c41,
            0xedae, 0xfd8f, 0xcdec, 0xddcd, 0xad2a, 0xbd0b, 0x8d68, 0x9d49,
            0x7e97, 0x6eb6, 0x5ed5, 0x4ef4, 0x3e13, 0x2e32, 0x1e51, 0x0e70,
            0xff9f, 0xefbe, 0xdfdd, 0xcffc, 0xbf1b, 0xaf3a, 0x9f59, 0x8f78,
            0x9188, 0x81a9, 0xb1ca, 0xa1eb, 0xd10c, 0xc12d, 0xf14e, 0xe16f,
            0x1080, 0x00a1, 0x30c2, 0x20e3, 0x5004, 0x4025, 0x7046, 0x6067,
            0x83b9, 0x9398, 0xa3fb, 0xb3da, 0xc33d, 0xd31c, 0xe37f, 0xf35e,
            0x02b1, 0x1290, 0x22f3, 0x32d2, 0x4235, 0x5214, 0x6277, 0x7256,
            0xb5ea, 0xa5cb, 0x95a8, 0x8589, 0xf56e, 0xe54f, 0xd52c, 0xc50d,
            0x34e2, 0x24c3, 0x14a0, 0x0481, 0x7466, 0x6447, 0x5424, 0x4405,
            0xa7db, 0xb7fa, 0x8799, 0x97b8, 0xe75f, 0xf77e, 0xc71d, 0xd73c,
            0x26d3, 0x36f2, 0x0691, 0x16b0, 0x6657, 0x7676, 0x4615, 0x5634,
            0xd94c, 0xc96d, 0xf90e, 0xe92f, 0x99c8, 0x89e9, 0xb98a, 0xa9ab,
            0x5844, 0x4865, 0x7806, 0x6827, 0x18c0, 0x08e1, 0x3882, 0x28a3,
            0xcb7d, 0xdb5c, 0xeb3f, 0xfb1e, 0x8bf9, 0x9bd8, 0xabbb, 0xbb9a,
            0x4a75, 0x5a54, 0x6a37, 0x7a16, 0x0af1, 0x1ad0, 0x2ab3, 0x3a92,
            0xfd2e, 0xed0f, 0xdd6c, 0xcd4d, 0xbdaa, 0xad8b, 0x9de8, 0x8dc9,
            0x7c26, 0x6c07, 0x5c64, 0x4c45, 0x3ca2, 0x2c83, 0x1ce0, 0x0cc1,
            0xef1f, 0xff3e, 0xcf5d, 0xdf7c, 0xaf9b, 0xbfba, 0x8fd9, 0x9ff8,
            0x6e17, 0x7e36, 0x4e55, 0x5e74, 0x2e93, 0x3eb2, 0x0ed1, 0x1ef0
    };

    /**
     * 标准 CRC16/XMODEM 查表实现，用于算 Cluster 槽位。
     *
     * <p>逐字节：取当前 CRC 高 8 位与输入字节异或得表下标，再左移 8 位异或表项，
     * 最后截断到 16 位。</p>
     *
     * @param data 待计算字节
     * @return 16 位 CRC
     */
    private static int crc16(byte[] data) {
        int crc = 0;
        for (byte b : data) {
            // 取高8位，和当前字节异或，查表
            int idx = ((crc >>> 8) ^ (b & 0xFF)) & 0xFF;
            crc = ((crc << 8) ^ CRC16_TABLE[idx]) & 0xFFFF;
        }
        return crc;
    }

    /**
     * 把 namespace 映射成 5 位大写十六进制的 hash tag。
     *
     * <p>取 {@code crc16(namespace) % 16384}，正好落在 Redis Cluster 的槽位编号范围内；
     * 补零成 5 位是因为 16383 的十六进制是 {@code 3FFF}，五位保证长度固定、易读。</p>
     *
     * <p>用 namespace 而不是完整 key 做 tag：目的是让<b>同一 namespace 的全部 key</b>
     * 共用一个槽，而不是让每个 key 各自分散。</p>
     *
     * @param key 命名空间
     * @return 5 位十六进制 hash tag
     */
    private static String hashTag(String key) {
        byte[] bytes = key.getBytes(StandardCharsets.UTF_8);
        int i = crc16(bytes) % 16384;
        return String.format("%05X", i);
    }
}
