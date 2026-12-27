package io.aigoodle.web.controller;

import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import io.aigoodle.artifact.ArtifactService;
import io.aigoodle.common.context.CurrentUser;
import io.aigoodle.common.context.UserContextHolder;
import io.aigoodle.web.support.AudioUpload;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.util.unit.DataSize;

class AudioServletUploadTest {
    @Test
    void checksIdentityAndHostLimitBeforeArchiving() throws Exception {
        var files = mock(ArtifactService.class);
        var controller = new AudioServletUploadController(new AudioUpload(files, DataSize.ofBytes(32)));
        var mvc = MockMvcBuilders.standaloneSetup(controller).build();
        var request = post("/audio-files").contentType(MediaType.APPLICATION_OCTET_STREAM);
        mvc.perform(request.content(new byte[33])).andExpect(status().isUnauthorized());
        UserContextHolder.set(
                CurrentUser.builder().tenantId("tenant").userId("owner").build());
        try {
            mvc.perform(request.content(new byte[33])).andExpect(status().is(413));
            verifyNoInteractions(files);
            byte[] data = "ID3-test-content".getBytes(java.nio.charset.StandardCharsets.UTF_8);
            mvc.perform(request.content(data)).andExpect(status().isOk());
            verify(files)
                    .storeBytes(
                            "tenant",
                            "owner",
                            null,
                            "audio.upload",
                            "上传音频",
                            "audio.mp3",
                            "audio/mpeg",
                            data,
                            new ArtifactService.LocalOrigin(null, null, null, null));
        } finally {
            UserContextHolder.clear();
        }
    }
}
