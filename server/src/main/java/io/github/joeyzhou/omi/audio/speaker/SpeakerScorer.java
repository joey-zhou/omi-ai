package io.github.joeyzhou.omi.audio.speaker;

import java.util.Arrays;
import java.util.List;

/**
 * Pure-algorithm speaker embedding scoring engine implementing L2 normalization,
 * centering/whitening, and symmetric Top-K Adaptive Score Normalization (AS-Norm).
 */
public final class SpeakerScorer {

    private static final double EPS = 1e-8;

    private SpeakerScorer() {
    }

    public static float[] l2Normalize(float[] raw) {
        if (raw == null || raw.length == 0) {
            return new float[0];
        }
        double normSq = 0.0;
        for (float v : raw) {
            normSq += (double) v * v;
        }
        float[] out = new float[raw.length];
        if (normSq <= EPS) {
            return out;
        }
        float inv = (float) (1.0 / Math.sqrt(normSq));
        for (int i = 0; i < raw.length; i++) {
            out[i] = raw[i] * inv;
        }
        return out;
    }

    /**
     * Applies diagonal whitening {@code (x - mean) * invStd} followed by L2 normalization
     * to suppress channel/device bias prior to cosine scoring.
     */
    public static float[] whiten(float[] vector, float[] mean, float[] invStd) {
        if (vector == null || vector.length == 0) {
            return new float[0];
        }
        float[] centered = new float[vector.length];
        for (int i = 0; i < vector.length; i++) {
            float m = (mean != null && i < mean.length) ? mean[i] : 0.0f;
            float s = (invStd != null && i < invStd.length) ? invStd[i] : 1.0f;
            centered[i] = (vector[i] - m) * s;
        }
        return l2Normalize(centered);
    }

    public static double cosineSimilarity(float[] a, float[] b) {
        if (a == null || b == null || a.length == 0 || a.length != b.length) {
            return 0.0;
        }
        double dot = 0.0;
        double normA = 0.0;
        double normB = 0.0;
        for (int i = 0; i < a.length; i++) {
            dot += (double) a[i] * b[i];
            normA += (double) a[i] * a[i];
            normB += (double) b[i] * b[i];
        }
        double denom = Math.sqrt(normA) * Math.sqrt(normB);
        if (denom <= EPS) {
            return 0.0;
        }
        return Math.max(-1.0, Math.min(1.0, dot / denom));
    }

    /**
     * Computes symmetric Top-K Adaptive S-Norm (AS-Norm) score against an impostor cohort.
     * Falls back cleanly to raw cosine when fewer than 2 valid cohort vectors are available.
     */
    public static ScoreResult scoreWithAsNorm(
            float[] enroll,
            float[] test,
            List<float[]> cohort,
            int topK) {
        double rawCosine = cosineSimilarity(enroll, test);
        if (cohort == null || cohort.size() < 2) {
            return new ScoreResult(rawCosine, rawCosine, 0.0);
        }
        int k = Math.max(2, Math.min(topK, cohort.size()));
        double[] enrollCohort = topKScores(enroll, cohort, k);
        double[] testCohort = topKScores(test, cohort, k);
        if (enrollCohort.length < 2 || testCohort.length < 2) {
            return new ScoreResult(rawCosine, rawCosine, 0.0);
        }

        Stats eStats = computeStats(enrollCohort);
        Stats tStats = computeStats(testCohort);
        double zEnroll = (rawCosine - eStats.mean()) / Math.max(0.05, eStats.std());
        double zTest = (rawCosine - tStats.mean()) / Math.max(0.05, tStats.std());
        double asNormZ = 0.5 * (zEnroll + zTest);

        // Map calibrated Z-score into [0, 1] while keeping strong positive cosine alignment monotonic.
        double calibrated = 1.0 / (1.0 + Math.exp(-(asNormZ - 1.5)));
        double blended = 0.6 * rawCosine + 0.4 * calibrated;
        return new ScoreResult(rawCosine, blended, asNormZ);
    }

    public static float[] mergeCentroid(float[] current, int currentCount, float[] added) {
        if (current == null || current.length == 0 || currentCount <= 0) {
            return l2Normalize(added);
        }
        if (added == null || added.length != current.length) {
            return l2Normalize(current);
        }
        float[] merged = new float[current.length];
        double total = currentCount + 1.0;
        for (int i = 0; i < current.length; i++) {
            merged[i] = (float) ((current[i] * currentCount + added[i]) / total);
        }
        return l2Normalize(merged);
    }

    private static double[] topKScores(float[] probe, List<float[]> cohort, int k) {
        double[] all = new double[cohort.size()];
        int valid = 0;
        for (float[] c : cohort) {
            if (c != null && c.length == probe.length) {
                all[valid++] = cosineSimilarity(probe, c);
            }
        }
        if (valid == 0) {
            return new double[0];
        }
        double[] trimmed = Arrays.copyOf(all, valid);
        Arrays.sort(trimmed);
        int take = Math.min(k, valid);
        double[] top = new double[take];
        for (int i = 0; i < take; i++) {
            top[i] = trimmed[valid - 1 - i];
        }
        return top;
    }

    private static Stats computeStats(double[] values) {
        double sum = 0.0;
        for (double v : values) {
            sum += v;
        }
        double mean = sum / values.length;
        double varSum = 0.0;
        for (double v : values) {
            double d = v - mean;
            varSum += d * d;
        }
        double std = Math.sqrt(varSum / values.length);
        return new Stats(mean, std);
    }

    private record Stats(double mean, double std) {
    }

    public record ScoreResult(double rawCosine, double calibratedScore, double asNormZ) {
    }
}
