package io.aigoodle.web.controller;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import io.aigoodle.artifact.ArtifactDownloader;
import io.aigoodle.artifact.ArtifactObjectStore;
import io.aigoodle.artifact.ArtifactService;
import io.aigoodle.artifact.ChatArtifactService;
import io.aigoodle.artifact.ChatArtifactService.Scope;
import io.aigoodle.common.context.CurrentUser;
import io.aigoodle.common.context.PrincipalType;
import io.aigoodle.common.context.UserContextHolder;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

class ChatArtifactControllerTest {
    @Test
    void resolvesOnlyOwnerReferencesAndReturnsThePinnedVersionWithoutStorageLinks() throws Exception {
        var db = new DriverManagerDataSource("jdbc:h2:mem:" + UUID.randomUUID() + ";DB_CLOSE_DELAY=-1");
        new ResourceDatabasePopulator(new ClassPathResource("db/artifact-schema.sql")).execute(db);
        var files = new ArtifactService(new JdbcTemplate(db), new ArtifactObjectStore() {
            public Stored put(String key, String mime, Path path) throws IOException {
                return new Stored("bucket", key, Files.size(path), "test", "https://private.example/" + key);
            }

            public String signedUrl(String bucket, String key, String filename, boolean download) {
                throw new AssertionError("metadata must not issue storage links");
            }
        }, new ArtifactDownloader(1000));
        var chat = new ChatArtifactService(db, files);
        var scope = new Scope("tenant", "owner", null, "conversation");
        var one = chat.save(scope, "turn", 0, "page.html", "text/html", "html", "页面", new byte[] {1}, null);
        var two = chat.save(scope, "next", 0, "page.html", "text/html", "html", "页面", new byte[] {2}, one.refId());
        var mvc = MockMvcBuilders.standaloneSetup(new ArtifactController(files), new ChatArtifactController(chat)).build();
        String path = "/artifacts/chat/" + one.refId();
        try {
            mvc.perform(get(path)).andExpect(status().isUnauthorized());
            UserContextHolder.set(CurrentUser.builder().tenantId("tenant").userId("owner")
                    .principalType(PrincipalType.APP_API_KEY).build());
            mvc.perform(get(path)).andExpect(status().isForbidden());
            UserContextHolder.set(CurrentUser.builder().tenantId("tenant").userId("owner").appId("other")
                    .principalType(PrincipalType.CHAT_SESSION).build());
            mvc.perform(get(path)).andExpect(status().isNotFound());
            UserContextHolder.set(CurrentUser.builder().tenantId("tenant").userId("other").build());
            mvc.perform(get(path)).andExpect(status().isNotFound());
            UserContextHolder.set(CurrentUser.builder().tenantId("other").userId("owner").build());
            mvc.perform(get(path + "/versions")).andExpect(status().isNotFound());
            UserContextHolder.set(CurrentUser.builder().tenantId("tenant").userId("owner").build());
            mvc.perform(get(path)).andExpect(status().isOk())
                    .andExpect(jsonPath("$.data.artifactId").value(one.artifactId()))
                    .andExpect(jsonPath("$.data.version").value(1))
                    .andExpect(jsonPath("$.data.url").doesNotExist());
            mvc.perform(get(path + "/versions")).andExpect(status().isOk())
                    .andExpect(jsonPath("$.data[0].refId").value(two.refId()))
                    .andExpect(jsonPath("$.data[1].refId").value(one.refId()));
        } finally {
            UserContextHolder.clear();
        }
    }
}
