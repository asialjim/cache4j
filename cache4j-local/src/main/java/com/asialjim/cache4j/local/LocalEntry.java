package com.asialjim.cache4j.local;

/**
 * 本地副本。
 *
 * @param version  写入时的中央版本；对账时与中央当前版本比对，不等即失效
 * @param expireAt 过期时刻（<strong>毫秒时间戳</strong>）；{@link Long#MAX_VALUE} 表示不过期
 * @param value    值；{@code null} 表示"确认不存在"的负副本
 * @param <V>      值类型
 * @author Asial Jim
 */
public record LocalEntry<V>(long version, long expireAt, V value) {

    /**
     * @return 是否是负副本
     */
    public boolean negative() {
        return value == null;
    }

    /**
     * 是否已过期。
     *
     * @param nowMillis 当前时刻（毫秒）
     * @return {@code true} 表示已过期
     */
    public boolean expired(long nowMillis) {
        return expireAt != Long.MAX_VALUE && nowMillis > expireAt;
    }
}
