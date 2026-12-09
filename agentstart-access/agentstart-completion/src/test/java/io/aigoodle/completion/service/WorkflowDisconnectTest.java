package io.aigoodle.completion.service;

import static org.assertj.core.api.Assertions.*;

import io.aigoodle.completion.common.SseBridge;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import org.junit.jupiter.api.Test;

class WorkflowDisconnectTest {
    @Test
    void disconnectDoesNotInterruptTheBackendProducer() throws Exception {
        var started = new CountDownLatch(1);
        var finish = new CountDownLatch(1);
        var done = new CountDownLatch(1);
        var interrupted = new AtomicBoolean();
        var subscription = SseBridge.stream(emitter -> {
                    started.countDown();
                    try {
                        finish.await(5, TimeUnit.SECONDS);
                    } catch (InterruptedException failure) {
                        interrupted.set(true);
                    }
                    assertThat(emitter.isCancelled()).isTrue();
                    done.countDown();
                })
                .subscribe();
        assertThat(started.await(3, TimeUnit.SECONDS)).isTrue();
        subscription.dispose();
        finish.countDown();
        assertThat(done.await(3, TimeUnit.SECONDS)).isTrue();
        assertThat(interrupted).isFalse();
    }
}
