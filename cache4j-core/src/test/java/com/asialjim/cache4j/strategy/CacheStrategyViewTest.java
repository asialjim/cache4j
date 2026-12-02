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

package com.asialjim.cache4j.strategy;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.time.Duration;

import static org.junit.jupiter.api.Assertions.*;

/**
 * 视图 ↔ 属性的双向转换。
 *
 * <p>这里最容易踩的是<b>可空包装类型的拆箱</b>：策略里大量字段是 {@code Long} /
 * {@code Integer}，手工构造或库里某列为 {@code NULL} 时都是空值，
 * 而 {@code Duration.ofSeconds(null)}、{@code null.toSeconds()}、{@code Math.toIntExact(null)}
 * 三种写法都会直接 NPE。</p>
 */
class CacheStrategyViewTest {

    @Test
    @DisplayName("入参为 null：返回 null 而不是抛异常")
    void nullInputReturnsNull() {
        assertNull(CacheStrategyView.viewOf(null));
        assertNull(CacheStrategyView.propertyOf(null));
    }

    @Test
    @DisplayName("属性全空：转视图不 NPE，所有时长字段保持 null")
    void allNullPropertyDoesNotThrow() {
        CacheStrategyProperty empty = new CacheStrategyProperty();

        CacheStrategyView view = assertDoesNotThrow(() -> CacheStrategyView.viewOf(empty),
                "空属性转视图不该因为拆箱而崩");

        assertNull(view.getLocalTtl());
        assertNull(view.getVersionCheckInterval());
        assertNull(view.getHotWindow());
        assertNull(view.getCentralTtl());
    }

    @Test
    @DisplayName("视图全空：转属性不 NPE")
    void allNullViewDoesNotThrow() {
        CacheStrategyView empty = new CacheStrategyView();

        CacheStrategyProperty property = assertDoesNotThrow(() -> CacheStrategyView.propertyOf(empty),
                "空视图转属性不该因为 null.toSeconds() 而崩");

        assertNull(property.getLocalTtl());
        assertNull(property.getCentralTtl());
        assertNull(property.getGlobalDemoteWindows());
    }

    @Test
    @DisplayName("往返一致：属性 → 视图 → 属性，时长字段不丢")
    void roundTripKeepsValues() {
        CacheStrategyProperty original = new CacheStrategyProperty();
        original.setNamespace("rt");
        original.setLocalStrategy("DYNAMIC");
        original.setVersion(3);
        original.setLocalTtl(120L);
        original.setCentralTtl(7200L);
        original.setHotWindow(30L);
        original.setGlobalDemoteWindows(2);

        CacheStrategyProperty back = CacheStrategyView.propertyOf(CacheStrategyView.viewOf(original));

        assertEquals(original.getNamespace(), back.getNamespace());
        assertEquals(original.getVersion(), back.getVersion());
        assertEquals(original.getLocalTtl(), back.getLocalTtl());
        assertEquals(original.getCentralTtl(), back.getCentralTtl());
        assertEquals(original.getHotWindow(), back.getHotWindow());
        assertEquals(original.getGlobalDemoteWindows(), back.getGlobalDemoteWindows(),
                "Integer 字段原样传递——这里原本的 Math.toIntExact 既多余又会 NPE");
    }

    @Test
    @DisplayName("小数秒按整秒截断，不四舍五入")
    void fractionalSecondsTruncate() {
        CacheStrategyView view = new CacheStrategyView();
        view.setLocalTtl(Duration.ofMillis(1_500L));       // 1.5 秒

        CacheStrategyProperty property = CacheStrategyView.propertyOf(view);

        assertEquals(1L, property.getLocalTtl(),
                "策略模型里的时长单位是秒，1.5 秒应截成 1 而不是四舍五入成 2");
    }
}
