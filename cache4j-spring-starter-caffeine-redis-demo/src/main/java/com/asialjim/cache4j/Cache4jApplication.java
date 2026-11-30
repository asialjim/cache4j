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

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

@SpringBootApplication
/**
 * 演示应用的启动类。
 *
 * <p>用 Spring Boot 直接跑：{@code mvn package} 后 {@code java -jar} 即可，
 * 接口在 {@code /demo} 下，每个响应都带本次耗时与累计回源次数，
 * 便于对照三种本地策略的实际差别。</p>
 */
public class Cache4jApplication {
    public static void main(String[] args) {
        SpringApplication.run(Cache4jApplication.class,args);
    }
}
