package io.aigoodle.artifact;

import java.io.*;
import java.net.*;
import java.net.http.*;
import java.nio.file.*;
import java.time.Duration;
import java.util.Base64;

/** Bounded disk streaming; remote URLs must use HTTPS and public network addresses. */
public class ArtifactDownloader {
    private static final java.util.concurrent.ScheduledExecutorService TIMEOUTS =
            java.util.concurrent.Executors.newSingleThreadScheduledExecutor(Thread.ofPlatform()
                    .daemon(true)
                    .name("artifact-download-timeout")
                    .factory());
    private final long maxBytes;
    private final HttpClient http = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(10))
            .followRedirects(HttpClient.Redirect.NEVER)
            .build();

    public ArtifactDownloader(long maxBytes) {
        this.maxBytes = maxBytes;
    }

    long maxBytes() {
        return maxBytes;
    }

    public Path fetch(String source) throws Exception {
        Path file = Files.createTempFile("artifact-", ".part");
        try {
            if (source.startsWith("data:")) {
                int comma = source.indexOf(',');
                if (comma < 0 || !source.substring(0, comma).endsWith(";base64") || source.length() > maxBytes * 2)
                    throw new IOException("Invalid data URL");
                try (var in = Base64.getDecoder()
                        .wrap(new ByteArrayInputStream(
                                source.substring(comma + 1).getBytes(java.nio.charset.StandardCharsets.US_ASCII)))) {
                    copy(in, file);
                }
            } else {
                URI uri = URI.create(source);
                for (int redirects = 0; ; redirects++) {
                    validate(uri);
                    var response = http.send(
                            HttpRequest.newBuilder(uri)
                                    .timeout(Duration.ofMinutes(3))
                                    .GET()
                                    .build(),
                            HttpResponse.BodyHandlers.ofInputStream());
                    try (var in = response.body()) {
                        if (response.statusCode() >= 300 && response.statusCode() < 400 && redirects < 3) {
                            uri = uri.resolve(
                                    response.headers().firstValue("location").orElseThrow());
                            continue;
                        }
                        if (response.statusCode() != 200) throw new IOException("Source download failed");
                        copy(in, file);
                        break;
                    }
                }
            }
            if (Files.size(file) == 0) throw new IOException("Empty artifact");
            return file;
        } catch (Exception e) {
            Files.deleteIfExists(file);
            throw e;
        }
    }

    static void validate(URI uri) throws Exception {
        if (!"https".equalsIgnoreCase(uri.getScheme())
                || uri.getHost() == null
                || uri.getUserInfo() != null
                || (uri.getPort() != -1 && uri.getPort() != 443)) throw new IOException("HTTPS source required");
        for (var address : InetAddress.getAllByName(uri.getHost())) {
            byte[] b = address.getAddress();
            if (address.isAnyLocalAddress()
                    || address.isLoopbackAddress()
                    || address.isLinkLocalAddress()
                    || address.isSiteLocalAddress()
                    || address.isMulticastAddress()
                    || (b.length == 16 && (b[0] & 0xfe) == 0xfc)
                    || (b.length == 4
                            && ((b[0] & 255) == 0
                                    || ((b[0] & 255) == 100 && (b[1] & 255) >= 64 && (b[1] & 255) <= 127))))
                throw new IOException("Public source required");
        }
    }

    private void copy(InputStream in, Path file) throws IOException {
        var deadline = TIMEOUTS.schedule(
                () -> {
                    try {
                        in.close();
                    } catch (IOException ignored) {
                    }
                },
                3,
                java.util.concurrent.TimeUnit.MINUTES);
        try (var out = Files.newOutputStream(file)) {
            byte[] buffer = new byte[65536];
            long size = 0;
            int n;
            while ((n = in.read(buffer)) != -1) {
                size += n;
                if (size > maxBytes) throw new IOException("Artifact exceeds size limit");
                out.write(buffer, 0, n);
            }
        } finally {
            deadline.cancel(false);
        }
    }
}
