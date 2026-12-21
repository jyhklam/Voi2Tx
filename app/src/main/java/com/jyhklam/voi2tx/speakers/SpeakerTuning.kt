package com.jyhklam.voi2tx.speakers

/**
 * Speaker thresholds, set from tools/speakers/tune.py on three AMI meeting
 * recordings (EN2002b, TS3003a, ES2004c; first two 10-minute windows each).
 *
 * - Clustering 1.0 got the number of people who spoke for 20 s or more
 *   closest to the reference (total miss 4 over six windows; 0.9 → 5, 1.1 → 6).
 * - 60-s voice profiles: the same person scored 0.90 or more across windows;
 *   different people scored at most 0.56 (median 0.30). Linking and matching
 *   sit at 0.65, above every different-people score; a match is "sure" (and
 *   is learned from) at 0.80.
 */
object SpeakerTuning {
    const val CLUSTER_THRESHOLD = 1.0f
    const val LINK_THRESHOLD = 0.65f
    const val MATCH_THRESHOLD = 0.65f
    const val SURE_THRESHOLD = 0.8f
    const val WINDOW_SECONDS = 600
    const val PROFILE_SPEECH_SECONDS = 60
}
