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

import org.springframework.beans.factory.ObjectProvider;

import java.util.Collections;
import java.util.Iterator;

/**
 * 测试用的 {@link ObjectProvider}：有值就返回，没有就用兜底。
 *
 * <p>{@code ObjectProvider} 是个大接口，但配置类只用到了
 * {@code getIfAvailable(Supplier)} 这一个方法，其余方法在这里只需给出安全实现。</p>
 *
 * @param <T> bean 类型
 */
final class SingleBeanProvider<T> implements ObjectProvider<T> {

    private final T value;

    private SingleBeanProvider(T value) {
        this.value = value;
    }

    /**
     * 容器里有这个 bean。
     *
     * @param value bean 实例
     * @param <T>   类型
     * @return 提供者
     */
    static <T> ObjectProvider<T> of(T value) {
        return new SingleBeanProvider<>(value);
    }

    /**
     * 容器里没有这个 bean。
     *
     * @param <T> 类型
     * @return 提供者
     */
    static <T> ObjectProvider<T> empty() {
        return new SingleBeanProvider<>(null);
    }

    @Override
    @SuppressWarnings("NullableProblems")
    public T getObject() {
        if (value == null) {
            throw new IllegalStateException("测试中该 bean 不存在");
        }
        return value;
    }

    @Override
    @SuppressWarnings("NullableProblems")
    public T getObject(Object... args) {
        return getObject();
    }

    @Override
    public T getIfAvailable() {
        return value;
    }

    @Override
    public T getIfUnique() {
        return value;
    }

    @Override
    @SuppressWarnings("NullableProblems")
    public Iterator<T> iterator() {
        return value == null ? Collections.emptyIterator() : Collections.singleton(value).iterator();
    }
}
