package io.aigoodle.model.video;

import io.aigoodle.common.exception.PlatformException;

/** An explicit vendor rejection, distinguished from an uncertain transport outcome. */
public final class VideoSubmissionRejectedException extends PlatformException {
    public VideoSubmissionRejectedException(String code) {
        super(code, "Video provider rejected the request: " + code, null);
    }
}
