package et.yegnabirr;

/** Sliding-window consensus tracker with switch hysteresis for fast, stable model-only reads. */
final class VoteTracker {
    private static final int WINDOW = 5;
    private static final long ENTRY_TTL_MS = 1400L;
    private static final long ABSENT_RESET_MS = 700L;

    static final int CONFIRM_VOTES = 2;
    static final int SWITCH_VOTES = 3;
    private static final float SWITCH_MIN_SCORE = 0.70f;
    private static final float SWITCH_MIN_MARGIN = 0.18f;

    private final String[] labels = new String[WINDOW];
    private final long[] times = new long[WINDOW];
    private int head;
    private long lastCandidateAt;

    void reset() {
        for (int i = 0; i < WINDOW; i++) {
            labels[i] = null;
            times[i] = 0L;
        }
        head = 0;
        lastCandidateAt = 0L;
    }

    void onMissing(long now) {
        if (lastCandidateAt > 0 && now - lastCandidateAt > ABSENT_RESET_MS) {
            reset();
        }
    }

    /** Records a strong, sharp model frame and returns the locked denomination once consensus is reached. */
    String vote(String label, float score, float margin, String current, long now) {
        expireOld(now);
        labels[head] = label;
        times[head] = now;
        head = (head + 1) % WINDOW;
        lastCandidateAt = now;

        int count = countVotes(label, now);
        boolean switching = !current.isEmpty() && !current.equals(label);
        if (switching) {
            return (count >= SWITCH_VOTES && score >= SWITCH_MIN_SCORE && margin >= SWITCH_MIN_MARGIN)
                    ? label : null;
        }
        return count >= CONFIRM_VOTES ? label : null;
    }

    int countFor(String label, long now) {
        expireOld(now);
        return countVotes(label, now);
    }

    private void expireOld(long now) {
        for (int i = 0; i < WINDOW; i++) {
            if (labels[i] != null && now - times[i] > ENTRY_TTL_MS) {
                labels[i] = null;
                times[i] = 0L;
            }
        }
    }

    private int countVotes(String label, long now) {
        int count = 0;
        for (int i = 0; i < WINDOW; i++) {
            if (label.equals(labels[i]) && now - times[i] <= ENTRY_TTL_MS) count++;
        }
        return count;
    }
}
