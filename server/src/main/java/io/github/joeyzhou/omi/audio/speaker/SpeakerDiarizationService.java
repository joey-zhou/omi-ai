package io.github.joeyzhou.omi.audio.speaker;

import io.github.joeyzhou.omi.config.OmiProperties;
import io.github.joeyzhou.omi.memory.QdrantVectorClient;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

/**
 * Online speaker identification and clustering service supporting:
 * 1) matching utterances against enrolled user voiceprints via Whiten + AS-Norm scoring,
 * 2) clustering unknown voices into anonymous labels ({@code Speaker A}, {@code Speaker B}, ...),
 * 3) one-click rename that enrolls the voiceprint and retroactively relabels current + historical segments.
 */
@Service
public class SpeakerDiarizationService {

    private static final Logger log = LoggerFactory.getLogger(SpeakerDiarizationService.class);

    private final SpeakerEmbeddingExtractor extractor;
    private final SpeakerProfileRepository profileRepository;
    private final QdrantVectorClient qdrantClient;
    private final OmiProperties properties;

    public SpeakerDiarizationService(
            SpeakerEmbeddingExtractor extractor,
            SpeakerProfileRepository profileRepository,
            QdrantVectorClient qdrantClient,
            OmiProperties properties) {
        this.extractor = extractor;
        this.profileRepository = profileRepository;
        this.qdrantClient = qdrantClient;
        this.properties = properties;
    }

    public DiarizationSession newSession(long userId) {
        List<SpeakerProfileRepository.SpeakerProfile> known = profileRepository.findKnownByUser(userId);
        return new DiarizationSession(
                known,
                properties.getAudio().getSpeakerMatchThreshold(),
                properties.getAudio().getSpeakerClusterThreshold(),
                properties.getAudio().getSpeakerAsnormTopk(),
                properties.getAudio().getDoaFusionWeight(),
                properties.getAudio().getDoaSigmaDeg(),
                extractor);
    }

    public List<SpeakerSummary> listKnownSpeakers(long userId) {
        return profileRepository.findKnownByUser(userId).stream()
                .map(p -> new SpeakerSummary(p.id(), p.name(), p.sampleCount()))
                .toList();
    }

    /**
     * Renames a speaker label inside a conversation, enrolls/merges the speaker's centroid voiceprint,
     * and optionally sweeps historical anonymous segments matching that voiceprint.
     */
    public RenameResult renameSpeaker(
            long userId,
            long conversationId,
            String oldLabel,
            String rawNewName,
            boolean applyRetroactively) {
        String newName = rawNewName == null ? "" : rawNewName.trim();
        if (newName.isBlank()) {
            throw new IllegalArgumentException("New speaker name must not be blank");
        }
        List<SpeakerProfileRepository.SegmentEmbeddingRow> currentSegments =
                profileRepository.findConversationSegmentsByLabel(userId, conversationId, oldLabel);
        if (currentSegments.isEmpty()) {
            return new RenameResult(0L, newName, 0, 0);
        }

        float[] sessionCentroid = computeAverageEmbedding(currentSegments);
        Optional<SpeakerProfileRepository.SpeakerProfile> existing =
                profileRepository.findByUserAndName(userId, newName);

        SpeakerProfileRepository.SpeakerProfile targetProfile;
        if (existing.isPresent()) {
            SpeakerProfileRepository.SpeakerProfile cur = existing.get();
            float[] merged = sessionCentroid.length > 0
                    ? SpeakerScorer.mergeCentroid(cur.embedding(), cur.sampleCount(), sessionCentroid)
                    : cur.embedding();
            int nextSamples = cur.sampleCount() + currentSegments.size();
            profileRepository.updateProfileCentroid(cur.id(), merged, nextSamples);
            targetProfile = new SpeakerProfileRepository.SpeakerProfile(
                    cur.id(), userId, newName, merged, nextSamples, false);
        } else {
            targetProfile = profileRepository.createProfile(userId, newName, sessionCentroid, currentSegments.size());
        }

        List<Long> currentIds = currentSegments.stream().map(SpeakerProfileRepository.SegmentEmbeddingRow::segmentId).toList();
        int updatedCurrent = profileRepository.updateSegmentsSpeaker(userId, currentIds, targetProfile.id(), newName);
        syncQdrantLabels(userId, currentSegments, targetProfile.id(), newName);

        int updatedHistorical = 0;
        if (applyRetroactively && targetProfile.embedding().length > 0) {
            List<SpeakerProfileRepository.SpeakerProfile> known = profileRepository.findKnownByUser(userId);
            List<float[]> cohort = SpeakerProfileRepository.extractVectors(known);
            List<SpeakerProfileRepository.SegmentEmbeddingRow> historical =
                    profileRepository.findUnboundHistoricalSegments(userId, conversationId);

            double threshold = properties.getAudio().getSpeakerMatchThreshold();
            int topK = properties.getAudio().getSpeakerAsnormTopk();
            List<SpeakerProfileRepository.SegmentEmbeddingRow> matched = new ArrayList<>();
            for (SpeakerProfileRepository.SegmentEmbeddingRow row : historical) {
                if (row.embedding().length != targetProfile.embedding().length) {
                    continue;
                }
                SpeakerScorer.ScoreResult score = SpeakerScorer.scoreWithAsNorm(
                        targetProfile.embedding(), row.embedding(), cohort, topK);
                if (score.calibratedScore() >= threshold) {
                    matched.add(row);
                }
            }
            if (!matched.isEmpty()) {
                List<Long> histIds = matched.stream().map(SpeakerProfileRepository.SegmentEmbeddingRow::segmentId).toList();
                updatedHistorical = profileRepository.updateSegmentsSpeaker(userId, histIds, targetProfile.id(), newName);
                syncQdrantLabels(userId, matched, targetProfile.id(), newName);
            }
        }

        log.info("Renamed speaker '{}' -> '{}' (profileId={}) on conv={}: current={}, historical={}",
                oldLabel, newName, targetProfile.id(), conversationId, updatedCurrent, updatedHistorical);
        return new RenameResult(targetProfile.id(), newName, updatedCurrent, updatedHistorical);
    }

    private void syncQdrantLabels(
            long userId,
            List<SpeakerProfileRepository.SegmentEmbeddingRow> rows,
            long speakerId,
            String speakerLabel) {
        if (rows.isEmpty()) {
            return;
        }
        List<String> pointIds = rows.stream()
                .map(r -> QdrantVectorClient.deterministicPointId(userId, r.conversationId(), "seg-" + r.seqNo()))
                .toList();
        try {
            qdrantClient.updatePayload(pointIds, Map.of(
                    "speakerId", speakerId,
                    "speakerLabel", speakerLabel));
        } catch (RuntimeException ex) {
            log.warn("Failed to sync renamed speaker label to Qdrant for {} points", pointIds.size(), ex);
        }
    }

    private float[] computeAverageEmbedding(List<SpeakerProfileRepository.SegmentEmbeddingRow> rows) {
        float[] sum = null;
        int count = 0;
        for (SpeakerProfileRepository.SegmentEmbeddingRow row : rows) {
            float[] vec = row.embedding();
            if (vec == null || vec.length == 0) {
                continue;
            }
            if (sum == null) {
                sum = new float[vec.length];
            }
            if (vec.length == sum.length) {
                for (int i = 0; i < vec.length; i++) {
                    sum[i] += vec[i];
                }
                count++;
            }
        }
        return (sum == null || count == 0) ? new float[0] : SpeakerScorer.l2Normalize(sum);
    }

    /**
     * Stateful per-conversation diarizer matching enrolled speakers and clustering anonymous speakers into Speaker A/B/C.
     */
    public static final class DiarizationSession {

        private final List<SpeakerProfileRepository.SpeakerProfile> knownProfiles;
        private final List<float[]> cohort;
        private final double matchThreshold;
        private final double clusterThreshold;
        private final int asNormTopK;
        private final double doaFusionWeight;
        private final double doaSigmaDeg;
        private final SpeakerEmbeddingExtractor extractor;
        private final List<AnonymousCluster> anonymousClusters = new ArrayList<>();

        public DiarizationSession(
                List<SpeakerProfileRepository.SpeakerProfile> knownProfiles,
                double matchThreshold,
                double clusterThreshold,
                int asNormTopK,
                SpeakerEmbeddingExtractor extractor) {
            this(knownProfiles, matchThreshold, clusterThreshold, asNormTopK, 0.35, 26.0, extractor);
        }

        public DiarizationSession(
                List<SpeakerProfileRepository.SpeakerProfile> knownProfiles,
                double matchThreshold,
                double clusterThreshold,
                int asNormTopK,
                double doaFusionWeight,
                double doaSigmaDeg,
                SpeakerEmbeddingExtractor extractor) {
            this.knownProfiles = knownProfiles == null ? List.of() : List.copyOf(knownProfiles);
            this.cohort = SpeakerProfileRepository.extractVectors(this.knownProfiles);
            this.matchThreshold = matchThreshold;
            this.clusterThreshold = clusterThreshold;
            this.asNormTopK = asNormTopK;
            this.doaFusionWeight = doaFusionWeight;
            this.doaSigmaDeg = doaSigmaDeg;
            this.extractor = extractor;
        }

        public synchronized SpeakerAssignment assignFromAudio(byte[] pcm16kMono) {
            return assignFromAudio(pcm16kMono, null);
        }

        public synchronized SpeakerAssignment assignFromAudio(byte[] pcm16kMono, Integer doaAngleDeg) {
            float[] embedding = extractor == null ? new float[0] : extractor.extract(pcm16kMono);
            return assignEmbedding(embedding, doaAngleDeg);
        }

        public synchronized SpeakerAssignment assignEmbedding(float[] rawEmbedding) {
            return assignEmbedding(rawEmbedding, null);
        }

        public synchronized SpeakerAssignment assignEmbedding(float[] rawEmbedding, Integer rawDoaAngleDeg) {
            if (rawEmbedding == null || rawEmbedding.length == 0) {
                return new SpeakerAssignment(null, "Speaker A", new float[0], 0.0);
            }
            Integer doaAngle = rawDoaAngleDeg == null ? null : SpatialSpeakerFusion.normalizeAngle(rawDoaAngleDeg);
            float[] embedding = SpeakerScorer.l2Normalize(rawEmbedding);

            SpeakerProfileRepository.SpeakerProfile bestKnown = null;
            double bestKnownScore = -1.0;
            for (SpeakerProfileRepository.SpeakerProfile profile : knownProfiles) {
                if (profile.embedding().length != embedding.length) {
                    continue;
                }
                SpeakerScorer.ScoreResult result = SpeakerScorer.scoreWithAsNorm(
                        profile.embedding(), embedding, cohort, asNormTopK);
                if (result.calibratedScore() > bestKnownScore) {
                    bestKnownScore = result.calibratedScore();
                    bestKnown = profile;
                }
            }
            if (bestKnown != null && bestKnownScore >= matchThreshold) {
                return new SpeakerAssignment(bestKnown.id(), bestKnown.name(), embedding, bestKnownScore);
            }

            AnonymousCluster bestCluster = null;
            double bestClusterScore = -1.0;
            for (AnonymousCluster cluster : anonymousClusters) {
                double voiceScore = SpeakerScorer.cosineSimilarity(cluster.centroid, embedding);
                double fused = SpatialSpeakerFusion.fuseVoiceAndDoa(
                        voiceScore, cluster.meanAngleDeg(), doaAngle, doaFusionWeight, doaSigmaDeg);
                if (fused > bestClusterScore) {
                    bestClusterScore = fused;
                    bestCluster = cluster;
                }
            }
            if (bestCluster != null && bestClusterScore >= clusterThreshold) {
                bestCluster.centroid = SpeakerScorer.mergeCentroid(
                        bestCluster.centroid, bestCluster.sampleCount, embedding);
                bestCluster.sampleCount++;
                if (doaAngle != null) {
                    bestCluster.addAngle(doaAngle);
                }
                return new SpeakerAssignment(null, bestCluster.label, embedding, bestClusterScore);
            }

            String label = nextAnonymousLabel(anonymousClusters.size());
            anonymousClusters.add(new AnonymousCluster(label, embedding, doaAngle));
            return new SpeakerAssignment(null, label, embedding, 1.0);
        }

        private static String nextAnonymousLabel(int index) {
            if (index < 26) {
                return "Speaker " + (char) ('A' + index);
            }
            return "Speaker " + (index + 1);
        }

        private static final class AnonymousCluster {
            final String label;
            float[] centroid;
            int sampleCount = 1;
            double sinSum = 0.0;
            double cosSum = 0.0;
            int angleCount = 0;

            AnonymousCluster(String label, float[] initial, Integer initialAngleDeg) {
                this.label = label;
                this.centroid = initial;
                if (initialAngleDeg != null) {
                    addAngle(initialAngleDeg);
                }
            }

            void addAngle(int deg) {
                double rad = Math.toRadians(deg);
                sinSum += Math.sin(rad);
                cosSum += Math.cos(rad);
                angleCount++;
            }

            Double meanAngleDeg() {
                if (angleCount == 0) {
                    return null;
                }
                double deg = Math.toDegrees(Math.atan2(sinSum, cosSum));
                return deg < 0 ? deg + 360.0 : deg;
            }
        }
    }

    public record SpeakerAssignment(Long speakerId, String speakerLabel, float[] embedding, double score) {
    }

    public record SpeakerSummary(long id, String name, int sampleCount) {
    }

    public record RenameResult(long speakerId, String name, int updatedCurrentSegments, int updatedHistoricalSegments) {
    }
}
