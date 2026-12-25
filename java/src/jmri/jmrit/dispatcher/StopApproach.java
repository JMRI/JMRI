package jmri.jmrit.dispatcher;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

import javax.annotation.CheckForNull;
import javax.annotation.Nonnull;

import jmri.jmrit.roster.RosterSpeedProfile.SpeedLeg;

/**
 * The speeds a train keeps as it comes up to a place it must stop at: the
 * speed it may run at until it must slow, a caution speed, then a crawl, then
 * the stop.
 * <p>
 * Where a train is when it is told to stop is known from its last fix: its
 * head entering a Block, or its tail leaving one. A fix is reported late by
 * its detector's delay, and the train has run on at its speed for that time,
 * so the slower the train is at its last fix, the nearer to its stopping
 * point it stops. The speeds are placed by the fixes expected on the way,
 * worked back from the stop:
 * <ul>
 * <li>the crawl is reached {@link #SETTLE_SECONDS} before the last fix, if
 * that fix is no more than {@link #CRAWL_MAX_SECONDS} of crawl from the stop,
 * so that it is taken at the crawl; otherwise the train crawls only for the
 * last {@link #MIN_RUN_SECONDS};</li>
 * <li>the caution speed is reached {@link #SETTLE_SECONDS} before the fix
 * before that, the last one that leaves room to slow to the crawl, if the
 * train then runs no more than {@link #CAUTION_MAX_SECONDS} at caution.
 * Where that fix is further out, the train is instead brought down, by then,
 * to the lowest speed that takes it on from the fix in that time: faster
 * than caution, but still slower at the fix than it would have been. With no
 * such fix it runs at caution for {@link #MIN_RUN_SECONDS};</li>
 * <li>until it must slow to be at caution by then, the train keeps its
 * speed.</li>
 * </ul>
 * Where there isn't room for that, the train slows over the room there is.
 * A train is never taken faster than it is going, except that one below its
 * crawl, as when it starts from a stand, is brought up to its crawl, or to
 * the caution speed where it can keep that for {@link #MIN_RUN_SECONDS}.
 * <p>
 * A fix can be late, never early, so the approach is planned again at each
 * fix to lose speed sooner, never later:
 * <ul>
 * <li>a train that a fix shows to be further on, without the room to slow as
 * it usually does and be at a speed before the fix it is to take at that
 * speed, slows harder, as far as its decoder allows, where that has it at
 * the speed by the fix;</li>
 * <li>a train above its caution speed begins to slow for its stop no later
 * than the plan before had it, and one that has begun goes on slowing,
 * though a fix shows it to have more room than it was taken to have: it
 * runs that room at the speed it slows to, not at the speed it is at.</li>
 * </ul>
 * <p>
 * All distances are along the track, in mm, and are given as the distance
 * still to go to the stopping point; speeds are in mm/s.
 *
 * @since 5.19.4
 */
final class StopApproach {

    /** The time a train is at its caution speed or its crawl before a fix it is to take at that speed, in seconds. */
    static final float SETTLE_SECONDS = 1.0f;
    /** The least time a train runs at its caution speed, and at its crawl, in seconds. */
    static final float MIN_RUN_SECONDS = 2.0f;
    /** The longest a train crawls so as to take its last fix at the crawl, in seconds. */
    static final float CRAWL_MAX_SECONDS = 10.0f;
    /**
     * The longest a train runs at caution, or above it, from the fix it is
     * brought down for, in seconds.
     */
    static final float CAUTION_MAX_SECONDS = 15.0f;
    /** Speeds this near each other are one speed, as a fraction. */
    private static final float SAME_SPEED = 0.05f;

    /**
     * How far a train runs while it slows.
     */
    interface Slowing {

        /**
         * @param fromMms the speed it is at, mm/s
         * @param toMms   the lower speed it slows to, mm/s
         * @return the distance, mm; 0 where it need not slow
         */
        float distance(float fromMms, float toMms);

        /**
         * @param fromMms the speed it is at, mm/s
         * @param toMms   the lower speed it slows to, mm/s
         * @return the least distance it can slow in, mm, slowing as hard as
         *         its decoder allows; as {@link #distance(float, float)}
         *         where it cannot slow harder than it usually does
         */
        default float least(float fromMms, float toMms) {
            return distance(fromMms, toMms);
        }
    }

    private final List<SpeedLeg> legs = new ArrayList<>();
    private final float startMms;
    private final float cautionMms;
    private final float crawlFromMm;
    private final float cautionFromMm;
    private final float slowingBeginsMm;
    private final float secondsToSlowing;

    /**
     * Plan the approach from where the train is.
     *
     * @param distanceMm the distance still to go to the stopping point
     * @param nowMms     the speed the train is at
     * @param lineMms    the speed it may run at, by its signals and
     *                   allocations
     * @param cautionMms the caution speed
     * @param crawlMms   the crawl
     * @param slowing    how far the train runs while it slows
     * @param fixes      the distances still to go at which a fix is
     *                   expected; those not ahead of the train are ignored
     * @param stopRunMm  how far the train runs on after it is told to stop
     *                   from its crawl
     * @param holdCrawl  true to end at the crawl, held, for a stop that
     *                   something else then makes; false to end at the
     *                   stopping point, told to stop
     * @param slowWithinSeconds the time within which a train above its
     *                   caution speed is to begin to slow for its stop: what
     *                   is left of {@link #getSecondsToSlowing()} of the
     *                   plan it is running to, for a plan that follows
     *                   another for the same stop;
     *                   {@link Float#POSITIVE_INFINITY} for a first plan
     */
    StopApproach(float distanceMm, float nowMms, float lineMms, float cautionMms, float crawlMms,
            @Nonnull Slowing slowing, @Nonnull List<Float> fixes, float stopRunMm, boolean holdCrawl,
            float slowWithinSeconds) {
        float crawl = Math.min(crawlMms, lineMms);
        float caution = Math.min(Math.max(cautionMms, crawl), lineMms);
        boolean hasCaution = caution > crawl * (1.0f + SAME_SPEED);
        float endMm = holdCrawl ? 0.0f : Math.max(0.0f, stopRunMm);

        // the crawl: from before the last fix, if that is near enough the stop
        float crawlFrom = endMm + crawl * MIN_RUN_SECONDS;
        Float last = lastFix(fixes, endMm, distanceMm);
        Float crawlFix = null;
        if (last != null && last + crawl * SETTLE_SECONDS <= endMm + crawl * CRAWL_MAX_SECONDS
                && last + crawl * SETTLE_SECONDS >= crawlFrom) {
            crawlFrom = last + crawl * SETTLE_SECONDS;
            crawlFix = last;
        }
        // caution: from before the last fix that leaves room to slow to the crawl
        float slowToCrawlFrom = crawlFrom;
        float cautionFrom = crawlFrom;
        Float cautionFix = null;
        if (hasCaution) {
            slowToCrawlFrom = crawlFrom + slowing.distance(caution, crawl);
            Float before = lastFix(fixes, slowToCrawlFrom, distanceMm);
            if (before != null
                    && before + caution * SETTLE_SECONDS > slowToCrawlFrom + caution * CAUTION_MAX_SECONDS) {
                // too far out to run at caution from: the lowest speed that takes the train on from it in that
                // time, which depends a little on how far it then runs while it slows for the crawl
                float faster = caution;
                for (int i = 0; i < 3; i++) {
                    faster = (before - crawlFrom - slowing.distance(faster, crawl))
                            / (CAUTION_MAX_SECONDS - SETTLE_SECONDS);
                }
                if (faster > caution && faster < lineMms * (1.0f - SAME_SPEED)) {
                    caution = faster;
                    slowToCrawlFrom = crawlFrom + slowing.distance(caution, crawl);
                } else {
                    // it would be at the speed it may run at anyway
                    before = null;
                }
            }
            cautionFrom = slowToCrawlFrom + caution * MIN_RUN_SECONDS;
            if (before != null && before + caution * SETTLE_SECONDS >= cautionFrom) {
                cautionFrom = before + caution * SETTLE_SECONDS;
                cautionFix = before;
            }
        }
        this.cautionMms = caution;
        crawlFromMm = crawlFrom;
        cautionFromMm = cautionFrom;
        if (hasCaution && lineMms > caution * (1.0f + SAME_SPEED)) {
            slowingBeginsMm = cautionFrom + slowing.distance(lineMms, caution);
        } else if (lineMms > crawl * (1.0f + SAME_SPEED)) {
            slowingBeginsMm = crawlFrom + slowing.distance(lineMms, crawl);
        } else {
            slowingBeginsMm = crawlFrom;
        }

        // a train is never taken faster than it is going, but one below its crawl, as when it starts from a
        // stand, is brought up to its crawl, or to caution if it can then keep that for a while
        float v = nowMms;
        if (v < crawl) {
            v = (hasCaution && distanceMm >= slowToCrawlFrom + caution * MIN_RUN_SECONDS) ? caution : crawl;
        }
        startMms = v;
        float d = distanceMm;
        if (d <= endMm) {
            secondsToSlowing = Float.POSITIVE_INFINITY;
            return;
        }
        // the speeds to come down to, each with where the train is to be at it by, the fix it is to take at it,
        // if that is what places it, and where it must be at it
        float[] speeds = hasCaution ? new float[]{lineMms, caution, crawl} : new float[]{lineMms, crawl};
        float[] by = hasCaution ? new float[]{d, cautionFrom, crawlFrom} : new float[]{d, crawlFrom};
        Float[] forFix = hasCaution ? new Float[]{null, cautionFix, crawlFix} : new Float[]{null, crawlFix};
        // the time it has left before it is to begin to slow for its stop
        float within = Math.max(0.0f, slowWithinSeconds);
        for (int i = 0; i < speeds.length; i++) {
            float speed = speeds[i];
            if (v <= speed * (1.0f + SAME_SPEED) && !(i == speeds.length - 1 && v > speed)) {
                continue;
            }
            float need = slowing.distance(v, speed);
            float least = Math.min(need, slowing.least(v, speed));
            boolean lastSpeed = i == speeds.length - 1;
            float atLatestBy = lastSpeed ? endMm + speed * SETTLE_SECONDS
                    : by[i + 1] + slowing.distance(speed, speeds[i + 1]);
            if (d >= by[i] + need) {
                // keeps its speed, then slows to be at this one where it is wanted. Above its caution speed it
                // keeps its speed no longer than it has left to, and runs the rest of the room at this one.
                float room = d - by[i] - need;
                float runOn = v > caution * (1.0f + SAME_SPEED) ? Math.min(room, v * within) : room;
                hold(v, runOn);
                slow(speed, need);
                hold(speed, room - runOn);
                d = by[i];
            } else if (forFix[i] != null && d - by[i] >= least) {
                // late for that, slowing as it usually does, and a fix is to be taken at this speed: slows
                // harder, over the room there is
                slow(speed, d - by[i]);
                d = by[i];
            } else if (forFix[i] != null && least < need && d - least >= Math.max(forFix[i], atLatestBy)) {
                // as hard as it can: at this speed by the fix, if not for long before it
                slow(speed, least);
                d -= least;
            } else if (d - need >= atLatestBy) {
                // late for that: slows at once, and is at it before it must slow again
                slow(speed, need);
                d -= need;
            } else if (lastSpeed) {
                // no room to slow as it usually does: over what room there is
                float over = Math.max(d - atLatestBy, (d - endMm) / 2.0f);
                slow(speed, over);
                d -= over;
            } else {
                // no room for this speed: slows straight for the next
                continue;
            }
            if (i == 0) {
                // slowing to the speed it may run at takes some of that time
                within = Math.max(0.0f, within - 2.0f * need / (v + speed));
            }
            v = speed;
        }
        hold(v, d - endMm);
        secondsToSlowing = timeToSlowing(lineMms);
    }

    /**
     * @return the time from the start of the run until the train first slows
     *         below the speed it may run at, in seconds; infinite if it does
     *         not
     */
    private float timeToSlowing(float lineMms) {
        float seconds = 0.0f;
        float from = startMms;
        for (SpeedLeg leg : legs) {
            float to = leg.getEndSpeed();
            if (to < from && to < lineMms * (1.0f - SAME_SPEED)) {
                return seconds;
            }
            seconds += to < from ? 2.0f * leg.getDistance() / (from + to) : leg.getDistance() / to;
            from = to;
        }
        return Float.POSITIVE_INFINITY;
    }

    /**
     * @return the last fix the train comes to that is no nearer the stop
     *         than a distance, as its distance still to go; null if none
     */
    @CheckForNull
    private static Float lastFix(List<Float> fixes, float atLeastMm, float aheadOfMm) {
        Float found = null;
        for (Float f : fixes) {
            if (f >= atLeastMm && f < aheadOfMm && (found == null || f < found)) {
                found = f;
            }
        }
        return found;
    }

    private void hold(float speedMms, float distanceMm) {
        if (distanceMm <= 0.0f) {
            return;
        }
        if (!legs.isEmpty() && Float.compare(legs.get(legs.size() - 1).getEndSpeed(), speedMms) == 0
                && isHold(legs.size() - 1)) {
            SpeedLeg before = legs.remove(legs.size() - 1);
            legs.add(new SpeedLeg(speedMms, before.getDistance() + distanceMm));
        } else {
            legs.add(new SpeedLeg(speedMms, distanceMm));
        }
    }

    private void slow(float toMms, float distanceMm) {
        // a train that need not run on to slow still has to be told its new speed
        legs.add(new SpeedLeg(toMms, Math.max(0.0f, distanceMm)));
    }

    /**
     * @param index the index of a leg
     * @return true if the train holds its speed over the leg; false if it
     *         slows
     */
    boolean isHold(int index) {
        float before = index == 0 ? startMms : legs.get(index - 1).getEndSpeed();
        return legs.get(index).getEndSpeed() >= before;
    }

    /**
     * @return the legs of the run, in order: over each the speed changes
     *         evenly from the speed before it to its end speed, or is held
     *         where the two are the same; none where the train is at its
     *         stopping point already
     */
    @Nonnull
    List<SpeedLeg> getLegs() {
        return Collections.unmodifiableList(legs);
    }

    /**
     * @return the speed the train starts the run at, mm/s: the speed it is
     *         at, or the speed a train below its crawl is brought up to
     */
    float getStartMms() {
        return startMms;
    }

    /**
     * @return the time from the start of the run until the train begins to
     *         slow for its stop, below the speed it may run at, in seconds;
     *         0 for a train that slows at once; infinite for one that does
     *         not slow before it is stopped
     */
    float getSecondsToSlowing() {
        return secondsToSlowing;
    }

    /**
     * @return the distance still to go at which the train is to be at its
     *         crawl, where there is room
     */
    float getCrawlFromMm() {
        return crawlFromMm;
    }

    /**
     * @return the speed the train is brought down to before its crawl, mm/s:
     *         the caution speed, or above it where the fix it is brought
     *         down for is too far out to run at caution from; the crawl
     *         where the two are one speed
     */
    float getCautionMms() {
        return cautionMms;
    }

    /**
     * @return the distance still to go at which the train is to be at that
     *         speed, where there is room; as for the crawl where the two are
     *         one speed
     */
    float getCautionFromMm() {
        return cautionFromMm;
    }

    /**
     * @return the distance still to go at which a train running at the
     *         speed it may run at must begin to slow
     */
    float getSlowingBeginsMm() {
        return slowingBeginsMm;
    }

    @Override
    public String toString() {
        return "from " + Math.round(startMms) + "mm/s: " + legs;
    }
}
