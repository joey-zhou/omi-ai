package io.github.joeyzhou.omi.memory;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import org.springframework.stereotype.Component;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

/**
 * In-memory SSE pub/sub hub with bounded replay buffer so subscribers connecting right after
 * recording stops still receive early summary deltas without race conditions.
 */
@Component
public class SummaryStreamHub {

    private static final int MAX_BUFFERED_CONVERSATIONS = 128;
    private static final int MAX_EVENTS_PER_CONVERSATION = 256;
    private static final long SSE_TIMEOUT_MS = 60_000L;

    private final Map<Long, StreamChannel> channels = new ConcurrentHashMap<>();

    public void publish(SummaryStreamEvent event) {
        if (event == null || event.conversationId() == null) {
            return;
        }
        long convId = event.conversationId();
        evictIfOversized();
        StreamChannel channel = channels.computeIfAbsent(convId, ignored -> new StreamChannel());
        List<SseEmitter> toNotify;
        synchronized (channel) {
            if (channel.events.size() < MAX_EVENTS_PER_CONVERSATION) {
                channel.events.add(event);
            }
            if ("summary_done".equals(event.type()) || "error".equals(event.type())) {
                channel.completed = true;
            }
            toNotify = List.copyOf(channel.emitters);
        }
        for (SseEmitter emitter : toNotify) {
            try {
                emitter.send(SseEmitter.event().name(event.type()).data(event));
                if ("summary_done".equals(event.type()) || "error".equals(event.type())) {
                    emitter.complete();
                    channel.emitters.remove(emitter);
                }
            } catch (IOException | RuntimeException ex) {
                channel.emitters.remove(emitter);
                emitter.complete();
            }
        }
    }

    /**
     * Subscribes to an active or recently completed summary stream. Returns {@code null} if no buffered
     * stream exists for the conversation (caller can emit stored DB summary directly).
     */
    public SseEmitter subscribeIfPresent(long conversationId) {
        StreamChannel channel = channels.get(conversationId);
        if (channel == null) {
            return null;
        }
        SseEmitter emitter = new SseEmitter(SSE_TIMEOUT_MS);
        List<SummaryStreamEvent> replay;
        boolean alreadyDone;
        synchronized (channel) {
            replay = new ArrayList<>(channel.events);
            alreadyDone = channel.completed;
            if (!alreadyDone) {
                channel.emitters.add(emitter);
            }
        }
        emitter.onCompletion(() -> channel.emitters.remove(emitter));
        emitter.onTimeout(() -> channel.emitters.remove(emitter));
        emitter.onError(ex -> channel.emitters.remove(emitter));

        try {
            for (SummaryStreamEvent evt : replay) {
                emitter.send(SseEmitter.event().name(evt.type()).data(evt));
            }
            if (alreadyDone) {
                emitter.complete();
            }
        } catch (IOException | RuntimeException ex) {
            channel.emitters.remove(emitter);
            emitter.complete();
        }
        return emitter;
    }

    private void evictIfOversized() {
        if (channels.size() < MAX_BUFFERED_CONVERSATIONS) {
            return;
        }
        channels.entrySet().removeIf(entry -> entry.getValue().completed && entry.getValue().emitters.isEmpty());
    }

    private static final class StreamChannel {
        final List<SummaryStreamEvent> events = new ArrayList<>();
        final CopyOnWriteArrayList<SseEmitter> emitters = new CopyOnWriteArrayList<>();
        volatile boolean completed = false;
    }
}
