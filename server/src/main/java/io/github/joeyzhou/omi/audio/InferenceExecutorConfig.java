package io.github.joeyzhou.omi.audio;

import io.github.joeyzhou.omi.config.OmiProperties;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Isolates ONNX Runtime / JNI audio inference onto a bounded platform thread pool
 * so native calls never pin virtual threads handling WebSocket IO.
 */
@Configuration
public class InferenceExecutorConfig {

    public static final String ONNX_INFERENCE_EXECUTOR = "onnxInferenceExecutor";

    @Bean(name = ONNX_INFERENCE_EXECUTOR, destroyMethod = "shutdown")
    public ExecutorService onnxInferenceExecutor(OmiProperties properties) {
        int threads = Math.max(1, properties.getAudio().getInferenceThreads());
        int queueCapacity = Math.max(8, properties.getAudio().getInferenceQueueCapacity());
        ThreadFactory factory = Thread.ofPlatform()
                .name("omi-onnx-", 0)
                .daemon(true)
                .factory();
        return new ThreadPoolExecutor(
                threads,
                threads,
                0L,
                TimeUnit.MILLISECONDS,
                new ArrayBlockingQueue<>(queueCapacity),
                factory,
                new ThreadPoolExecutor.CallerRunsPolicy());
    }
}
