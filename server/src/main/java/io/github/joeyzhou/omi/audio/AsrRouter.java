package io.github.joeyzhou.omi.audio;

import io.github.joeyzhou.omi.config.OmiProperties;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Service;

/**
 * Routes speech utterances to either local pure-CPU Sherpa-ONNX (isolated on the platform inference pool)
 * or an OpenAI-compatible remote/sidecar ASR endpoint. Never fabricates placeholder transcripts.
 */
@Service
public class AsrRouter {

    private static final Logger log = LoggerFactory.getLogger(AsrRouter.class);

    private final OmiProperties properties;
    private final LocalSherpaAsrProvider localProvider;
    private final OpenAiCompatibleAsrProvider remoteProvider;
    private final ExecutorService inferenceExecutor;

    public AsrRouter(
            OmiProperties properties,
            LocalSherpaAsrProvider localProvider,
            OpenAiCompatibleAsrProvider remoteProvider,
            @Qualifier(InferenceExecutorConfig.ONNX_INFERENCE_EXECUTOR) ExecutorService inferenceExecutor) {
        this.properties = properties;
        this.localProvider = localProvider;
        this.remoteProvider = remoteProvider;
        this.inferenceExecutor = inferenceExecutor;
    }

    public String transcribe(byte[] pcm16kMono, String language) {
        OmiProperties.Asr asr = properties.getAsr();
        if (OpenAiCompatibleAsrProvider.isConfigured(asr)) {
            try {
                return remoteProvider.transcribe(pcm16kMono, language);
            } catch (RuntimeException ex) {
                log.warn("ASR provider '{}' failed; falling back to local Sherpa-ONNX if ready", asr.getProvider(), ex);
            }
        }
        if (!localProvider.isModelReady()) {
            return "";
        }
        try {
            return inferenceExecutor.submit(() -> localProvider.transcribe(pcm16kMono, language)).get();
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            return "";
        } catch (ExecutionException ex) {
            log.warn("Local Sherpa-ONNX ASR execution failed", ex.getCause());
            return "";
        }
    }

    public AsrStatus inspectStatus() {
        OmiProperties.Asr asr = properties.getAsr();
        String provider = asr.getProvider() == null || asr.getProvider().isBlank()
                ? LocalSherpaAsrProvider.PROVIDER_ID
                : asr.getProvider().trim();
        if (OpenAiCompatibleAsrProvider.isConfigured(asr)) {
            String mode = OpenAiCompatibleAsrProvider.isLocalSidecar(asr) ? "LOCAL_SIDECAR" : "CLOUD_API";
            String msg = "LOCAL_SIDECAR".equals(mode)
                    ? "已连接本地 OpenAI 兼容 ASR 侧车：" + asr.getBaseUrl()
                    : "已启用云端兼容 ASR：" + provider;
            return new AsrStatus(true, provider, mode, msg);
        }
        if (localProvider.isModelReady()) {
            return new AsrStatus(
                    true,
                    LocalSherpaAsrProvider.PROVIDER_ID,
                    "LOCAL_SHERPA_" + localProvider.detectedKind(),
                    "已加载纯 CPU 本地 Sherpa-ONNX 模型（" + localProvider.detectedKind() + "）");
        }
        return new AsrStatus(
                false,
                provider,
                "UNCONFIGURED",
                "未挂载本地 ASR 权重且未配置服务 Key（绝不生成模拟文本），请运行 scripts/download_clean_models.py 或配置 ASR Key / 本地侧车。");
    }

    public record AsrStatus(boolean ready, String provider, String mode, String message) {
    }
}
