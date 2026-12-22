package io.aigoodle.artifact;

import java.util.List;

public interface VideoCaptionService {
    record Cue(String text, double startFraction, double endFraction) {}

    record Style(String color, String background, boolean stroke, double fontSize, double bottom) {}

    record Request(String headline, Style style, List<Cue> cues) {}

    ArtifactFile caption(String tenant, String owner, String artifactId, Request request);
}
