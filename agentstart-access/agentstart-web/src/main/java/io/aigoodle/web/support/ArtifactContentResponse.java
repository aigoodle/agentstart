package io.aigoodle.web.support;

import static io.aigoodle.common.context.UserContextHolder.*;

import io.aigoodle.artifact.*;
import java.io.InputStream;
import java.util.*;
import java.util.function.Supplier;
import org.springframework.http.*;
import org.springframework.web.server.ResponseStatusException;

/** Shared authorization/range contract. Streams are opened lazily by the web stack's IO worker. */
public record ArtifactContentResponse(HttpStatus status, HttpHeaders headers, Supplier<InputStream> content) {
    public static ArtifactContentResponse prepare(
            ArtifactService service, String id, String ticket, boolean download, String range) {
        String tenant = currentTenantId(), owner = currentUserId();
        if (ticket != null)
            try {
                var grant = service.grant(id, ticket);
                tenant = grant.tenant();
                owner = grant.owner();
                download = grant.download();
            } catch (IllegalArgumentException invalid) {
                throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Invalid artifact access");
            }
        var file = service.file(tenant, owner, id);
        long total = file.byteSize(), start = 0, end = total - 1;
        var headers = new HttpHeaders();
        headers.set("Accept-Ranges", "bytes");
        headers.set("X-Content-Type-Options", "nosniff");
        headers.setCacheControl("private, no-store");
        if (range != null)
            try {
                var ranges = HttpRange.parseRanges(range);
                if (ranges.size() != 1) throw new IllegalArgumentException();
                start = ranges.getFirst().getRangeStart(total);
                end = ranges.getFirst().getRangeEnd(total);
                if (start < 0 || start >= total || end < start) throw new IllegalArgumentException();
            } catch (IllegalArgumentException invalid) {
                headers.set("Content-Range", "bytes */" + total);
                return new ArtifactContentResponse(HttpStatus.REQUESTED_RANGE_NOT_SATISFIABLE, headers, null);
            }
        long length = end - start + 1;
        boolean attachment =
                download || !Set.of("image", "video", "audio", "pdf").contains(file.kind());
        headers.setContentLength(length);
        headers.setContentType(MediaType.parseMediaType(attachment ? "application/octet-stream" : file.mimeType()));
        headers.setContentDisposition((attachment ? ContentDisposition.attachment() : ContentDisposition.inline())
                .filename(file.filename(), java.nio.charset.StandardCharsets.UTF_8)
                .build());
        if (range != null) headers.set("Content-Range", "bytes " + start + "-" + end + "/" + total);
        String trustedTenant = tenant, trustedOwner = owner;
        long offset = start;
        return new ArtifactContentResponse(
                range == null ? HttpStatus.OK : HttpStatus.PARTIAL_CONTENT,
                headers,
                () -> service.open(trustedTenant, trustedOwner, id, offset, length));
    }
}
