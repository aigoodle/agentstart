package io.aigoodle.model.runtime;

import io.aigoodle.model.image.ImageModel;
import io.aigoodle.model.provider.ModelEndpoint;

/** Applies platform instrumentation to provider image calls. */
public interface ImageModelDecorator {
    ImageModel decorate(ImageModel delegate, ModelEndpoint endpoint);
}
