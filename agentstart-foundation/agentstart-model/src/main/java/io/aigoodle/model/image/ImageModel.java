package io.aigoodle.model.image;

import java.util.List;
import java.util.Map;

/** Provider image SPI. References are URLs/data URLs, never local filesystem paths. */
public interface ImageModel {
    Map<String, Object> generate(String prompt, List<String> images, Map<String, Object> parameters);
}
