package io.aigoodle.memory.extraction;

import io.aigoodle.memory.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.regex.Pattern;

/** Explicit user facts only. Stable fact keys permit corrections without retaining contradictory names/styles. */
public final class RuleBasedMemoryExtractor implements MemoryExtractor {
    private static final Pattern DURABLE_FACT = Pattern.compile(
            "(?iu)(?:^|[。！？.!?]\\s*)(我叫|我的名字是|我(?:现在)?喜欢|我不再喜欢|我偏好|我希望|my name is|i prefer|i like)\\s*([^。！？.!?]{1,160})");

    @Override
    public List<MemoryWrite> extract(MemoryExchange exchange) {
        if (exchange.userContent() == null || exchange.userContent().isBlank()) return List.of();
        var matcher = DURABLE_FACT.matcher(exchange.userContent().strip());
        List<MemoryWrite> result = new ArrayList<>();
        while (matcher.find()) {
            String prefix = matcher.group(1).toLowerCase(Locale.ROOT);
            String value = matcher.group(2).strip();
            String content = prefix + (prefix.matches("[a-z ].*") ? " " : "") + value;
            String key;
            if (Set.of("我叫", "我的名字是", "my name is").contains(prefix)) key = "identity.name";
            else if (value.matches("(?iu).*(回答|回复|answer|response).*")) key = "preference.answer-style";
            else
                key = "preference:"
                        + UUID.nameUUIDFromBytes(value.toLowerCase(Locale.ROOT).getBytes(StandardCharsets.UTF_8));
            result.add(new MemoryWrite(
                    exchange.tenantId(),
                    exchange.ownerId(),
                    null,
                    MemoryTier.LONG_TERM,
                    MemoryRole.FACT,
                    content,
                    .9,
                    Map.of("source", "explicit-user-statement", "extractor", "rule-based", "factKey", key)));
        }
        return result;
    }
}
