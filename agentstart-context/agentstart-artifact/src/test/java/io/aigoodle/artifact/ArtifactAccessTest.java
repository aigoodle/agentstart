package io.aigoodle.artifact;

import static org.assertj.core.api.Assertions.*;

import org.junit.jupiter.api.Test;

class ArtifactAccessTest {
    @Test
    void capabilitiesBindIdentityFileAndTamperProofSignature() {
        var access = new ArtifactAccess("test-secret");
        String ticket = access.issue("t", "u", "abc", true);
        var grant = access.verify("abc", ticket);
        assertThat(grant.owner()).isEqualTo("u");
        assertThat(grant.download()).isTrue();
        assertThatThrownBy(() -> access.verify("other", ticket)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> access.verify("abc", ticket + "tampered"))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new ArtifactAccess("different").verify("abc", ticket))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void canonicalReferencesAcceptOnlyOwnRelativePaths() {
        String id = "a".repeat(64);
        assertThat(ArtifactService.referenceId("/agent-start/artifacts/" + id + "/content"))
                .isEqualTo(id);
        assertThat(ArtifactService.referenceId("/agent-start/artifacts/" + id + "/content?download=true"))
                .isEqualTo(id);
        assertThat(ArtifactService.referenceId("https://foreign.example/agent-start/artifacts/" + id + "/content"))
                .isNull();
    }
}
