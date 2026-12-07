package com.powerpost.realtime;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.web.socket.WebSocketSession;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

/** Unit test of the multi-tab rule, without Spring or a database. */
class RealtimeSessionRegistryTest {

    private final RealtimeSessionRegistry registry = new RealtimeSessionRegistry(new ObjectMapper());

    @Test
    void onlyFirstAddAndLastRemoveChangeOnlineState() {
        WebSocketSession tab1 = mock(WebSocketSession.class);
        WebSocketSession tab2 = mock(WebSocketSession.class);

        assertThat(registry.add(1L, tab1)).isTrue();       // came online
        assertThat(registry.add(1L, tab2)).isFalse();      // already online
        assertThat(registry.sessionCount(1L)).isEqualTo(2);

        assertThat(registry.remove(1L, tab1)).isFalse();   // still has tab2
        assertThat(registry.isOnline(1L)).isTrue();
        assertThat(registry.remove(1L, tab2)).isTrue();    // last tab gone
        assertThat(registry.isOnline(1L)).isFalse();

        assertThat(registry.remove(1L, tab2)).isFalse();   // removing twice is harmless
    }

    /**
     * 50 threads each open and close one tab of the same user, all at once. However the threads
     * interleave, exactly as many "came online" as "went offline" transitions must be reported and the
     * user must end offline; a non-atomic check-then-act would break this.
     */
    @Test
    void concurrentOpenCloseKeepsCountsConsistent() throws Exception {
        int threads = 50;
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        CountDownLatch start = new CountDownLatch(1);
        AtomicInteger online = new AtomicInteger();
        AtomicInteger offline = new AtomicInteger();
        List<WebSocketSession> tabs = new ArrayList<>();
        for (int i = 0; i < threads; i++) {
            tabs.add(mock(WebSocketSession.class));
        }

        for (WebSocketSession tab : tabs) {
            pool.execute(() -> {
                try {
                    start.await();
                    if (registry.add(7L, tab)) {
                        online.incrementAndGet();
                    }
                    if (registry.remove(7L, tab)) {
                        offline.incrementAndGet();
                    }
                } catch (InterruptedException exception) {
                    Thread.currentThread().interrupt();
                }
            });
        }
        start.countDown();
        pool.shutdown();
        assertThat(pool.awaitTermination(10, TimeUnit.SECONDS)).isTrue();

        assertThat(online.get()).isEqualTo(offline.get()).isPositive();
        assertThat(registry.isOnline(7L)).isFalse();
    }
}
