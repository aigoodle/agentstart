/*
 * Copyright 2023-present the original author or authors.
 * Adapted for AgentStart from Spring AI mcp-spring-webflux 2.0.1 (Apache-2.0).
 * Changes: platform-owned transport package and configuration, no Spring AI runtime dependency.
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *      https://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package io.aigoodle.mcp.auth.transport;

import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.stream.Collectors;
import org.springframework.web.reactive.function.server.ServerRequest;

/**
 * Utility class for working with HTTP headers. Internal use only.
 *
 * <p>
 * * This is the reactive version of
 * the corresponding Servlet header normalization
 *
 * @author Daniel Garnier-Moiroux
 * @author Yanming Zhou
 */
final class HeaderUtils {

    private HeaderUtils() {}

    static Map<String, List<String>> collectHeaders(ServerRequest request) {
        return request.headers().asHttpHeaders().headerSet().stream()
                .collect(Collectors.toUnmodifiableMap(e -> e.getKey().toLowerCase(Locale.ROOT), Map.Entry::getValue));
    }
}
