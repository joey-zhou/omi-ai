package io.github.joeyzhou.omi.audio.speaker;

/**
 * Spatial-acoustic fusion helper combining 360-degree Direction-of-Arrival (DOA) azimuth metadata
 * from USB circular microphone arrays (e.g. ReSpeaker XVF3800) with local CPU voiceprint similarity.
 */
public final class SpatialSpeakerFusion {

    private SpatialSpeakerFusion() {
    }

    /**
     * Normalizes any raw degree value into {@code [0, 360)}.
     */
    public static int normalizeAngle(int rawDeg) {
        int mod = rawDeg % 360;
        return mod < 0 ? mod + 360 : mod;
    }

    /**
     * Shortest circular angular distance in degrees on {@code [0, 180]}, handling 355 vs 5 wrap-around.
     */
    public static double circularAngleDiffDeg(double angleA, double angleB) {
        double diff = Math.abs((angleA - angleB) % 360.0);
        return diff > 180.0 ? 360.0 - diff : diff;
    }

    /**
     * Gaussian spatial affinity in {@code (0, 1]} for two DOA azimuth angles.
     */
    public static double angularAffinity(double angleA, double angleB, double sigmaDeg) {
        double sigma = Math.max(5.0, sigmaDeg);
        double diff = circularAngleDiffDeg(angleA, angleB);
        return Math.exp(-0.5 * (diff / sigma) * (diff / sigma));
    }

    /**
     * Fuses normalized voiceprint cosine score with spatial DOA affinity when both speakers carry azimuths.
     */
    public static double fuseVoiceAndDoa(
            double voiceSimilarity,
            Double clusterAngleDeg,
            Integer segmentAngleDeg,
            double doaWeight,
            double sigmaDeg) {
        if (clusterAngleDeg == null || segmentAngleDeg == null || doaWeight <= 0.0) {
            return voiceSimilarity;
        }
        double clampedWeight = Math.max(0.0, Math.min(0.6, doaWeight));
        double spatial = angularAffinity(clusterAngleDeg, normalizeAngle(segmentAngleDeg), sigmaDeg);
        return (1.0 - clampedWeight) * voiceSimilarity + clampedWeight * spatial;
    }
}
