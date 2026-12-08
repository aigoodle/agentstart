package io.aigoodle.channel.nativebot;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.aigoodle.channel.webhook.WebhookChannel;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;

@ExtendWith(OutputCaptureExtension.class)
class NativeAccountRestoreTest {
    @Test
    void skipsUnavailableChannelsAndRestoresLoadedAccounts(CapturedOutput output) {
        ObjectMapper json = new ObjectMapper();
        NativeAccountStore store = mock(NativeAccountStore.class);
        when(store.findEnabled()).thenReturn(List.of(
                new NativeAccountStore.SavedAccount("wechat-official", "legacy",
                        new NativeAccountStore.Saved("公众号", true, Map.of())),
                new NativeAccountStore.SavedAccount("webhook", "current",
                        new NativeAccountStore.Saved("Webhook", true, Map.of("accountId", "current")))));
        NativeChannelRuntimeProvider runtime = new NativeChannelRuntimeProvider(
                List.of(new WebhookChannel(json)), json, store, null);

        runtime.restoreEnabledAccounts();

        assertThat(runtime.accounts("wechat-official")).isEmpty();
        assertThat(runtime.accounts("webhook")).hasSize(1);
        assertThat(output).contains("channel implementation is not loaded");
        assertThat(output).doesNotContain("Unknown native channel", "IllegalArgumentException");
    }
}
