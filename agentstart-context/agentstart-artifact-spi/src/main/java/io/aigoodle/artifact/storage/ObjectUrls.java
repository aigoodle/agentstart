package io.aigoodle.artifact.storage;

import java.net.URI;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.stream.Collectors;

public final class ObjectUrls {
    private ObjectUrls() {}

    public static String objectUrl(String base, String key) {
        URI uri = URI.create(base);
        if (!("http".equals(uri.getScheme()) || "https".equals(uri.getScheme()))
                || uri.getHost() == null
                || uri.getUserInfo() != null
                || uri.getQuery() != null
                || uri.getFragment() != null)
            throw new IllegalArgumentException(
                    "Object base URL must be an absolute HTTP(S) URL without credentials, query or fragment");
        return base.replaceAll("/+$", "") + "/"
                + Arrays.stream(key.split("/", -1)).map(ObjectUrls::encode).collect(Collectors.joining("/"));
    }

    private static String encode(String value) {
        return URLEncoder.encode(value, StandardCharsets.UTF_8).replace("+", "%20");
    }

    public static String disposition(String filename, boolean download) {
        return (download ? "attachment" : "inline") + "; filename=\"" + filename.replaceAll("[^a-zA-Z0-9._-]", "_")
                + "\"; filename*=UTF-8''" + encode(filename);
    }
}
