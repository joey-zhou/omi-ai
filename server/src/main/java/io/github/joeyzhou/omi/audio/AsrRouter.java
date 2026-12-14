package io.github.joeyzhou.omi.audio;

import io.github.joeyzhou.omi.config.OmiProperties;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Service;

/**
 * Routes speech utterances to either local Sherpa-ONNX (isolated on the platform inference pool)
 * or an OpenAI-compatible remote ASR endpoint.
 */
@Service
public class AsrRouter {

    private static final Logger log = LoggerFactory.getLogger(AsrRouter.class);

    private final OmiProperties properties;
    private final LocalSherpaAsrProvider localProvider;
    private final OpenAiCompatibleAsrProvider cloudProvider;
    private final ExecutorService inferenceExecutor;

    public AsrRouter(
            OmiProperties properties,
            LocalSherpaAsrProvider localProvider,
            OpenAiCompatibleAsrProvider cloudProvider,
            @Qualifier(InferenceExecutorConfig.ONNX_INFERENCE_EXECUTOR) ExecutorService inferenceExecutor) {
        this.properties = properties;
        this.localProvider = localProvider;
        this.cloudProvider = cloudProvider;
        this.inferenceExecutor = inferenceExecutor;
    }

    public String transcribe(byte[] pcm16kMono, String language) {
        String provider = properties.getAsr().getProvider();
        boolean useCloud = provider != null
                && !LocalSherpaAsrProvider.PROVIDER_ID.equalsIgnoreCase(provider)
                && properties.getAsr().getApiKey() != null
                && !properties.getAsr().getApiKey().isBlank();
        if (useCloud) {
            try {
                return cloudProvider.transcribe(pcm16kMono, language);
            } catch (RuntimeException ex) {
                log.warn("Cloud ASR provider '{}' failed; falling back to local ASR", provider, ex);
            }
        }
        try {
            return inferenceExecutor.submit(() -> localProvider.transcribe(pcm16kMono, language)).get();
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            return "";
        } catch (ExecutionException ex) {
            log.warn("Local ASR execution failed", ex.getCause());
            return "";
        }
    }
}
