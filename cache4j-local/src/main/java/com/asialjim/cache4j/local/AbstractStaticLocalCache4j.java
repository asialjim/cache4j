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

package com.asialjim.cache4j.local;

import com.asialjim.cache4j.Cache4jKeyVersionDetector;
import com.asialjim.cache4j.level.StaticLocalCache4j;
import com.asialjim.cache4j.strategy.CacheStrategy;

import java.util.Map;
import java.util.Set;

/**
 * STATIC 策略的本地缓存骨架。
 *
 * <p>STATIC 的含义是<b>本地全量保存</b>：每条读到的数据都会落到本地，
 * 不做热点判定。适合 key 基数可控、且每条都会被访问的数据。</p>
 *
 * <p>对账仍然要做——数据会变，本地副本不能永远停在第一次读到的样子。
 * 版本信号的来源统一委托给中央的版本探测器，本类只负责把它接到
 * {@link AbstractVersionedLocalCache4j} 的对账流程上。</p>
 */
public abstract class AbstractStaticLocalCache4j<V> extends AbstractVersionedLocalCache4j<V> implements StaticLocalCache4j<V> {
    public AbstractStaticLocalCache4j(Cache4jKeyVersionDetector centralCache4jKeyVersionDetector) {
        super(centralCache4jKeyVersionDetector);
    }

    @Override
    public Map<String, Long> partitionVersion(Set<String> key, CacheStrategy strategy) {
        return super.centralCache4jKeyVersionDetector.partitionVersion(key, strategy);
    }
}
