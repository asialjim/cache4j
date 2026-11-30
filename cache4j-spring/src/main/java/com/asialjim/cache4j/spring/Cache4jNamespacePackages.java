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

import java.lang.annotation.Annotation;
import java.util.Collections;
import java.util.Set;

/**
 * 从类上收集 {@link Cache4jNamespacePackage} 声明的包名。
 *
 * <p>抽成独立工具是因为有两个时机需要它，而且两处都必须处理同样三件事：</p>
 *
 * <ul>
 *   <li>注解可能标在<b>父类</b>上——子类继承配置时不该丢声明；</li>
 *   <li>注解可能是<b>组合注解</b>的一部分——所以要在元注解里递归找；</li>
 *   <li>{@code value()} 留空表示"取标注类所在的包"。</li>
 * </ul>
 *
 * <p>两处各写一份的话，最容易出现的就是"注册器支持组合注解、反查不支持"这种
 * 说不清的行为差异，所以这里统一。</p>
 *
 * @author Asial Jim
 */
final class Cache4jNamespacePackages {

    /**
     * 递归查找元注解时允许的最大深度。
     *
     * <p>自定义注解的元注解互相引用时会无限递归，这个上限把它挡住。</p>
     */
    private static final int MAX_META_DEPTH = 8;

    private Cache4jNamespacePackages() {
    }

    /**
     * 收集一个类（含父类、含元注解）声明的包名。
     *
     * @param type  待检查的类；{@code null} 直接返回
     * @param into  收集结果，就地写入
     */
    static void collect(Class<?> type, Set<String> into) {
        if (type == null || Object.class.equals(type)) {
            return;
        }
        // 父类也要看：注解可能标在基类上。接口的 getSuperclass() 返回 null，必须判空
        collect(type.getSuperclass(), into);

        for (Annotation annotation : type.getAnnotations()) {
            Cache4jNamespacePackage declared = find(annotation, 0);
            if (declared == null) {
                continue;
            }
            add(declared, type, into);
        }
    }

    /**
     * 在注解及其元注解里找 {@link Cache4jNamespacePackage}。
     *
     * <p>必须遍历<strong>全部</strong>元注解——组合注解里目标注解未必是第一个。</p>
     *
     * @param annotation 待检查的注解
     * @param depth      当前递归深度
     * @return 找到的注解实例；没有返回 {@code null}
     */
    static Cache4jNamespacePackage find(Annotation annotation, int depth) {
        if (annotation == null || depth > MAX_META_DEPTH) {
            return null;
        }
        if (annotation instanceof Cache4jNamespacePackage found) {
            return found;
        }
        String name = annotation.annotationType().getName();
        // JDK 元注解（@Retention / @Target ...）不会携带业务标记，也不必再往里递归
        if (name.startsWith("java.lang.annotation")) {
            return null;
        }
        for (Annotation meta : annotation.annotationType().getAnnotations()) {
            Cache4jNamespacePackage found = find(meta, depth + 1);
            if (found != null) {
                return found;
            }
        }
        return null;
    }

    /**
     * 把一条声明的包名落进结果集：显式写了就用写的，留空取标注类所在包。
     *
     * @param declared 注解实例
     * @param owner    标注类
     * @param into     收集结果
     */
    static void add(Cache4jNamespacePackage declared, Class<?> owner, Set<String> into) {
        String[] explicit = declared.value();
        if (explicit != null && explicit.length > 0) {
            Collections.addAll(into, explicit);
            return;
        }
        Package ownerPackage = owner == null ? null : owner.getPackage();
        if (ownerPackage != null) {
            into.add(ownerPackage.getName());
        }
    }
}
