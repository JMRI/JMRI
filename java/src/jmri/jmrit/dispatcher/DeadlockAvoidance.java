package jmri.jmrit.dispatcher;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;

import javax.annotation.CheckForNull;
import javax.annotation.Nonnull;

import jmri.Block;
import jmri.InstanceManager;
import jmri.Section;
import jmri.SectionManager;
import jmri.TrainRecord;
import jmri.Transit;
import jmri.TransitManager;
import jmri.TransitSection;
import jmri.jmrit.dispatcher.DeadlockCheck.ArrangementCache;
import jmri.jmrit.dispatcher.DeadlockCheck.Move;
import jmri.jmrit.dispatcher.DeadlockCheck.Option;
import jmri.jmrit.dispatcher.DeadlockCheck.Position;
import jmri.jmrit.dispatcher.DeadlockCheck.Result;
import jmri.jmrit.dispatcher.DeadlockCheck.Route;
import jmri.jmrit.dispatcher.DrivenTrains.Driven;
import jmri.util.ThreadingUtil;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Decides, for {@link AutoAllocate}, whether a train may be given a Section
 * without the trains being able to end up waiting for each other for good.
 * <p>
 * A train is given track from one standing place on its Transit to the next,
 * all or nothing. A standing place is the end of its Transit and the place it
 * turns back; for a train allocated by Safe Sections, a Section marked safe in
 * its Transit; and for any other, a Section it can stop in
 * ({@link AutoActiveTrain#canStopIn}). A train driven by hand can stop
 * anywhere. The first Section of the run is allocated at once and the rest
 * are reserved for the train, and allocated as it asks for them.
 * <p>
 * A run is given only if, with it given, {@link DeadlockCheck} finds a way for
 * every Active Train to keep running. Sections occupied by anything that isn't
 * an Active Train must be clear of the run, but are taken to be cleared later,
 * so they don't count against the future. But a train being driven that isn't
 * an Active Train, as by hand, must be left a way out of where it is, or be
 * given one again by moves of the Active Trains ({@link DrivenTrains}).
 * <p>
 * Used only by the allocator thread, so nothing changes between the check and
 * the allocation.
 *
 * @author Keith Bruce Copyright (C) 2026
 */
class DeadlockAvoidance {

    private final DispatcherFrame dispatcher;
    private final Map<String, String> reservedSections;
    private final int budget;

    // the Sections of each train's run still to be allocated, in order, and where the run ends
    private final Map<ActiveTrain, List<Section>> runs = new HashMap<>();
    private final Map<ActiveTrain, Position> runEnds = new HashMap<>();
    // what has been reported, so each reason is logged once until it changes
    private final Map<ActiveTrain, String> reported = new HashMap<>();
    // for each train refused, what the layout was then, so the same question isn't searched again
    private final Map<ActiveTrain, List<Object>> refusedAt = new HashMap<>();
    // trains reported as able to stop nowhere on their route
    private final Set<String> noPlaceReported = new HashSet<>();
    // when each train was first refused, since its last run
    private final Map<ActiveTrain, Long> waitingSince = new HashMap<>();
    // when each train on its way back to its start, to turn round there, was first seen to stand
    private final Map<ActiveTrain, Long> standingSince = new HashMap<>();
    // whether the requests are to be looked at again for a train on its way back
    private final AtomicBoolean lookAgainQueued = new AtomicBoolean();
    // trains last refused because their run would leave trains waiting for each other
    private final Set<ActiveTrain> refusedUnsafe = new HashSet<>();
    // the Sections each waiting train last asked to run through
    private final Map<ActiveTrain, List<Section>> wantedBy = new HashMap<>();
    // a train kept waiting too long, which the others now make way for, the Sections of its next run, and since when
    private ActiveTrain protectedFor = null;
    private final Set<Section> protectedSections = new HashSet<>();
    private long protectedAt = 0;
    private long starvedMs = STARVED_MS;

    // what checks have found, for each set of trains and routes: the same arrangements come round
    // again and again, and each check builds on the ones before. A few sets are kept, for trains
    // starting and stopping.
    private final Map<List<Object>, ArrangementCache> caches =
            new LinkedHashMap<List<Object>, ArrangementCache>(8, 0.75f, true) {
        @Override
        protected boolean removeEldestEntry(Map.Entry<List<Object>, ArrangementCache> eldest) {
            return size() > CACHES_KEPT;
        }
    };
    static final int CACHES_KEPT = 4;

    static final long STARVED_MS = 30000;      // waiting this long gets a train a turn
    static final int LOOK_AGAIN_MARGIN_MS = 100; // looking again this much late, so not just too early
    static final long PROTECT_MS = 120000;     // for at most this long, then another may have a turn
    static final int DRIVEN_LIMIT = 2000;      // the most arrangements searched for a way out for a train being driven
    static final long LOOK_AGAIN_FOR_DRIVEN_MS = 60000; // looking again this often while it is left one
    static final int WAY_LIMIT = 500;          // the most arrangements searched for how it gets its turn
    static final long WAY_LIMIT_MS = 200;      // the longest it is looked for
    static final int WAY_CHECK_BUDGET = 5000;  // and the most each check of one of them may search

    /**
     * @param dispatcher       the Dispatcher
     * @param reservedSections AutoAllocate's reservations, Section system name to train name, which
     *                         its choice of next Section and its checks already respect
     * @param budget           the most arrangements each check may search
     */
    DeadlockAvoidance(@Nonnull DispatcherFrame dispatcher, @Nonnull Map<String, String> reservedSections, int budget) {
        this.dispatcher = dispatcher;
        this.reservedSections = reservedSections;
        this.budget = budget;
    }

    /**
     * For tests: how long a train waits before the others make way for it.
     *
     * @param ms the time in milliseconds
     */
    void setStarvedTime(long ms) {
        starvedMs = ms;
    }

    /**
     * For tests: whether a train has been given a run that isn't all allocated yet.
     *
     * @param at the train
     * @return true if it has
     */
    boolean hasRun(@Nonnull ActiveTrain at) {
        return runs.containsKey(at);
    }

    /**
     * Decide whether the Section requested may be allocated now. If it starts a
     * run, the rest of the run is reserved for the train.
     *
     * @param ar the request
     * @return true to allocate the Section now
     */
    boolean mayAllocate(@Nonnull AllocationRequest ar) {
        ActiveTrain at = ar.getActiveTrain();
        Section s = ar.getSection();
        List<Section> run = runs.get(at);
        if (run != null && !run.isEmpty()) {
            // part of a run already given: allocate in order
            return run.get(0) == s;
        }
        if (aheadLimitReached(at)) {
            log.trace("{}: [{}] waits, as far ahead as its allocation setting allows", at.getTrainName(),
                    s.getDisplayName());
            return false;
        }
        long now = System.currentTimeMillis();
        if (hasToTurnRoundFirst(at, now)) {
            log.trace("{}: [{}] waits until the train has come in and turned round", at.getTrainName(),
                    s.getDisplayName());
            return false;
        }
        Map<Route, Position> state = new LinkedHashMap<>();
        Map<ActiveTrain, Route> routes = new HashMap<>();
        for (ActiveTrain t : activeTrains()) {
            Route r = routeOf(t);
            if (r != null) {
                routes.put(t, r);
                state.put(r, positionOf(t, r));
            }
        }
        Route route = routes.get(at);
        if (route == null) {
            return true;    // nothing known to check against: allocate as before
        }
        // what stands in the way now, Active Train or not, decides the move; the trains
        // without an Active Train are taken to move on, so only Active Trains decide the future
        Set<Block> inTheWay = obstacles(state);
        if (protectedFor != null && (now - protectedAt > PROTECT_MS || !routes.containsKey(protectedFor))) {
            log.debug("{}: no longer kept clear for", protectedFor.getTrainName());
            waitingSince.remove(protectedFor);
            wantedBy.remove(protectedFor);
            protectedFor = null;
            protectedSections.clear();
        }
        Set<Section> heldFromIt = heldFrom(at);
        List<Driven> driven = drivenTrains();
        List<Object> layout = snapshot(s, state, inTheWay);
        driven.forEach(d -> {
            layout.add(d.getName());
            layout.add(d.getBlocks());
        });
        layout.add(heldFromIt);
        layout.add(protectedFor);
        routes.keySet().stream().filter(DeadlockAvoidance::isStanding).map(ActiveTrain::getTrainName).sorted()
                .forEach(layout::add);
        if (layout.equals(refusedAt.get(at))) {
            starved(at, null, now);
            if (!driven.isEmpty()) {
                lookAgainIn(LOOK_AGAIN_FOR_DRIVEN_MS);  // once one is parked, nothing else may say so
            }
            return false;   // nothing has changed since it was refused
        }
        DeadlockCheck check = new DeadlockCheck(inTheWay, budget);
        DeadlockCheck future = new DeadlockCheck(Collections.emptyList(), budget);
        Result last = null;
        Driven shutIn = null;
        List<Move> moves = check.moves(route, state.get(route), state);
        log.trace("{}: [{}] requested, at step {} of {}, {} way(s) to its next place", at.getTrainName(),
                s.getDisplayName(), state.get(route).getProgress(), route.size(), moves.size());
        for (Move m : moves) {
            if (m.getPath().get(0) != s || !allFree(m.getPath(), at, check, heldFromIt)) {
                log.trace("{}: run {} is not free now", at.getTrainName(), names(m.getPath()));
                continue;
            }
            Map<Route, Position> arrived = onceArrived(routes, state, false);
            Map<Route, Position> arrivedAfter = new LinkedHashMap<>(arrived);
            arrivedAfter.put(route, m.getTo());
            if (keepsWaiting(at, m, check, routes, arrived, arrivedAfter)) {
                log.trace("{}: run {} is not given, to make way for {}", at.getTrainName(), names(m.getPath()),
                        protectedFor.getTrainName());
                continue;
            }
            // whether the trains can keep running mustn't rest on a train stopping clear of the Section behind it
            Map<Route, Position> after = onceArrived(routes, state, true);
            after.put(route, m.getTo());
            long t0 = System.nanoTime();
            last = future.check(after, cacheFor(after));
            if (log.isDebugEnabled()) {
                log.debug("{}: check of run {} took {} ms: {}", at.getTrainName(), names(m.getPath()),
                        (System.nanoTime() - t0) / 1000000, last);
            }
            if (log.isTraceEnabled()) {
                log.trace("{}: run {} checked {}: {}", at.getTrainName(), names(m.getPath()), last, describe(after));
            }
            if (last == Result.SAFE) {
                shutIn = shutIn(driven, inTheWay, onceArrived(routes, state, true), after);
            }
            if (last == Result.SAFE && shutIn == null) {
                List<Section> rest = new ArrayList<>(m.getPath());
                for (Section x : rest) {
                    reservedSections.put(x.getSystemName(), at.getTrainName());
                }
                if (dispatcher.isHeldNow(at, rest)) {
                    // something else has taken track in it while this was worked out
                    rest.forEach(x -> reservedSections.remove(x.getSystemName()));
                    return false;
                }
                runs.put(at, rest);
                runEnds.put(at, m.getTo());
                reported.remove(at);
                refusedAt.remove(at);
                waitingSince.remove(at);
                wantedBy.remove(at);
                refusedUnsafe.remove(at);
                if (protectedFor == at) {
                    protectedFor = null;
                    protectedSections.clear();
                }
                log.debug("{}: given {} to its next standing place", at.getTrainName(), names(rest));
                return true;
            }
        }
        refusedAt.put(at, layout);
        // the runs it wants, as if no other train were there, so a train shut out by others counts too
        List<Section> wanted = new ArrayList<>();
        for (Move m : future.moves(route, state.get(route), Collections.singletonMap(route, state.get(route)))) {
            if (m.getPath().get(0) == s) {
                wanted.addAll(m.getPath());
            }
        }
        if (last != null) {
            refusedUnsafe.add(at);
        } else {
            refusedUnsafe.remove(at);
        }
        starved(at, wanted, now);
        if (last == null) {
            log.trace("{}: [{}] waits for its run to be free", at.getTrainName(), s.getDisplayName());
            sayWhatHolds(at, wanted, heldFromIt);
            return false;
        }
        dispatcher.sayNotHeld(at);
        if (shutIn != null) {
            report(at, at.getTrainName() + ": [" + s.getDisplayName() + "] not allocated yet; given now, "
                    + shutIn.getName() + " would have no way out of where it is");
            lookAgainIn(LOOK_AGAIN_FOR_DRIVEN_MS);
            return false;
        }
        report(at, last == Result.GAVE_UP
                ? at.getTrainName() + ": [" + s.getDisplayName() + "] not allocated; the check of every train's"
                        + " route took too long, so it is treated as unsafe"
                : at.getTrainName() + ": [" + s.getDisplayName() + "] not allocated yet; given now, the trains "
                        + names(state.keySet()) + " could end up waiting for each other");
        return false;
    }

    /*
     * The trains being driven that aren't Dispatcher's.
     */
    private List<Driven> drivenTrains() {
        List<Driven> found = new ArrayList<>();
        List<TrainRecord> own = new ArrayList<>();
        activeTrains().forEach(t -> own.add(t.getTrainRecord()));
        dispatcher.onLayoutThread(() -> found.addAll(DrivenTrains.now(own, System.nanoTime())));
        return found;
    }

    /**
     * Whether a run would leave a train being driven with no way out, that has
     * one now.
     *
     * @param driven   the trains being driven that aren't Dispatcher's
     * @param inTheWay what is in the way of Dispatcher's trains, those trains included
     * @param before   where Dispatcher's trains are without the run
     * @param after    where they are with it
     * @return the first such train, or null if there is none
     */
    @CheckForNull
    static Driven shutIn(@Nonnull List<Driven> driven, @Nonnull Set<Block> inTheWay,
            @Nonnull Map<Route, Position> before, @Nonnull Map<Route, Position> after) {
        for (Driven d : driven) {
            // a way with room to get clear; and, where it has none of those, a Block to go into at all
            if (wouldLose(d, d.getWaysOut(), inTheWay, before, after)
                    || wouldLose(d, d.getNextBlocks(), inTheWay, before, after)) {
                return d;
            }
        }
        return null;
    }

    private static boolean wouldLose(Driven d, List<Set<Block>> waysOut, Set<Block> inTheWay,
            Map<Route, Position> before, Map<Route, Position> after) {
        List<Set<Block>> ways = new ArrayList<>(waysOut);
        ways.removeIf(way -> !Collections.disjoint(way, inTheWay));
        if (ways.isEmpty()) {
            return false;
        }
        Set<Block> obstacles = new HashSet<>(inTheWay);
        obstacles.addAll(d.getBlocks());
        DeadlockCheck stays = new DeadlockCheck(obstacles, 1);  // it stays while they move
        return !stays.canComeTo(after, x -> isAWayFree(ways, x), DRIVEN_LIMIT)
                && stays.canComeTo(before, x -> isAWayFree(ways, x), DRIVEN_LIMIT);
    }

    private static boolean isAWayFree(List<Set<Block>> ways, Map<Route, Position> state) {
        Set<Block> held = new HashSet<>();
        state.values().forEach(p -> p.getHeld().forEach(x -> held.addAll(x.getBlockList())));
        return ways.stream().anyMatch(way -> Collections.disjoint(way, held));
    }

    /**
     * Tell this a Section has been allocated to a train.
     *
     * @param at the train
     * @param s  the Section
     */
    void allocated(@Nonnull ActiveTrain at, @Nonnull Section s) {
        List<Section> run = runs.get(at);
        if (run != null && !run.isEmpty() && run.get(0) == s) {
            run.remove(0);
            if (at.getTrainName().equals(reservedSections.get(s.getSystemName()))) {
                reservedSections.remove(s.getSystemName());
            }
            if (run.isEmpty()) {
                runs.remove(at);
                runEnds.remove(at);
            }
        }
    }

    /**
     * Forget a train's runs, as when it terminates or its reservations are
     * removed.
     *
     * @param trainName the train's name
     */
    void forget(@Nonnull String trainName) {
        waitingSince.keySet().removeIf(at -> at.getTrainName().equals(trainName));
        wantedBy.keySet().removeIf(at -> at.getTrainName().equals(trainName));
        standingSince.keySet().removeIf(at -> at.getTrainName().equals(trainName));
        refusedUnsafe.removeIf(at -> at.getTrainName().equals(trainName));
        if (protectedFor != null && protectedFor.getTrainName().equals(trainName)) {
            protectedFor = null;
            protectedSections.clear();
        }
        runs.keySet().removeIf(at -> at.getTrainName().equals(trainName));
        runEnds.keySet().removeIf(at -> at.getTrainName().equals(trainName));
        reported.keySet().removeIf(at -> at.getTrainName().equals(trainName));
        refusedAt.keySet().removeIf(at -> at.getTrainName().equals(trainName));
    }

    /*
     * What earlier checks found for these trains on these routes.
     */
    private ArrangementCache cacheFor(Map<Route, Position> state) {
        List<Object> k = new ArrayList<>();
        for (Route r : state.keySet()) {
            k.add(r.signature());
        }
        return caches.computeIfAbsent(k, x -> new ArrangementCache());
    }

    /*
     * Note a train refused: once it has been kept waiting too long while
     * others run, the others make way for it until it can go.
     */
    private void starved(ActiveTrain at, List<Section> wanted, long now) {
        Long since = waitingSince.putIfAbsent(at, now);
        if (wanted != null) {
            wantedBy.put(at, wanted);
        }
        List<Section> runWanted = wantedBy.get(at);
        if (since == null || now - since < starvedMs || protectedFor != null || runWanted == null
                || runWanted.isEmpty()) {
            return;
        }
        protectedFor = at;
        protectedAt = now;
        protectedSections.addAll(runWanted);
        log.info("{} has waited {} s for {}; until it can go, other trains are given only track that doesn't"
                + " make it wait longer", at.getTrainName(), (now - since) / 1000, names(protectedSections));
    }

    /*
     * Whether a run would make another train that has been kept waiting too long
     * wait longer: with it given, more moves of the other trains are needed
     * before that train can go. A run that brings its turn nearer, or makes no
     * difference to it, is given. Keeping only the Sections it wants clear isn't
     * enough: a train coming the other way has to be held at a place where the
     * waiting train can get past it.
     */
    private boolean keepsWaiting(ActiveTrain at, Move move, DeadlockCheck check, Map<ActiveTrain, Route> routes,
            Map<Route, Position> before, Map<Route, Position> after) {
        if (protectedFor == null || protectedFor == at) {
            return false;
        }
        Route waiting = routes.get(protectedFor);
        DeadlockCheck way = new DeadlockCheck(Collections.emptyList(), WAY_CHECK_BUDGET);
        int now = way.movesUntilItCanGo(waiting, before, cacheFor(before), Integer.MAX_VALUE, WAY_LIMIT,
                WAY_LIMIT_MS);
        if (now >= 0) {
            int then = way.movesUntilItCanGo(waiting, after, cacheFor(after), now, WAY_LIMIT, WAY_LIMIT_MS);
            log.trace("{}: {} can go after {} moves of the others now, {} (-1: more, -2: not known) with {} given",
                    at.getTrainName(), protectedFor.getTrainName(), now, then, names(move.getPath()));
            if (then != DeadlockCheck.NOT_KNOWN) {
                return then == DeadlockCheck.NO_WAY;    // not within as few moves as now
            }
        }
        // whether this run keeps it waiting isn't known. If its run was refused as unsafe it is waiting for other
        // trains to move, so let them; if not, keep the track it wants clear, but let others pass through it
        if (refusedUnsafe.contains(protectedFor)) {
            return false;
        }
        for (Section x : move.getTo().getHeld()) {
            for (Section p : protectedSections) {
                if (check.conflicts(x, p)) {
                    return true;
                }
            }
        }
        return false;
    }

    /*
     * What a decision depends on: the Section asked for, where every train is,
     * what each holds, and what else is in the way, with Section states.
     */
    private static List<Object> snapshot(Section asked, Map<Route, Position> state, Set<Block> inTheWay) {
        List<Object> k = new ArrayList<>();
        k.add(asked);
        for (Map.Entry<Route, Position> e : state.entrySet()) {
            k.add(e.getKey().getName());
            k.add(e.getKey().size());
            k.add(e.getValue().getProgress());
            k.add(e.getValue().getHeld());
        }
        k.add(new HashSet<>(inTheWay));
        return k;
    }

    /**
     * Check that the trains as they are now can all keep running, as when a
     * train is started, and log a warning naming them if they can't, or if
     * the check gives up before it knows.
     *
     * @param at the train just started
     * @return the result
     */
    Result checkNow(@Nonnull ActiveTrain at) {
        Map<Route, Position> state = new LinkedHashMap<>();
        for (ActiveTrain t : activeTrains()) {
            Route r = routeOf(t);
            if (r != null) {
                state.put(r, positionOf(t, r));
            }
        }
        Result result = new DeadlockCheck(Collections.emptyList(), budget).check(state, cacheFor(state));
        if (result != Result.SAFE) {
            log.debug("{}: start checked {}: {}", at.getTrainName(), result, describe(state));
        }
        if (result == Result.UNSAFE) {
            log.warn("With {} started, the trains {} can't all run their Transits: they would end up waiting"
                    + " for each other. Terminate one of them, or change its Transit.",
                    at.getTrainName(), names(state.keySet()));
        } else if (result == Result.GAVE_UP) {
            // the search ran out: whether they can all run isn't known, and saying they can't would be wrong
            log.warn("With {} started, Prevent Deadlock can't check whether the trains {} can all run their"
                    + " Transits: there are too many ways they can be arranged. It doesn't allocate track for a"
                    + " move it can't check, so these trains may wait. Terminate one of them, or turn off"
                    + " Prevent Deadlock.",
                    at.getTrainName(), names(state.keySet()));
        }
        return result;
    }

    /**
     * Search the arrangements of the trains left after one terminates, so the
     * first request after it doesn't wait for the search.
     *
     * @param trainName the train's name
     */
    void prepare(@Nonnull String trainName) {
        Map<Route, Position> state = new LinkedHashMap<>();
        for (ActiveTrain t : activeTrains()) {
            if (!t.getTrainName().equals(trainName)) {
                Route r = routeOf(t);
                if (r != null) {
                    state.put(r, positionOf(t, r));
                }
            }
        }
        if (!state.isEmpty()) {
            new DeadlockCheck(Collections.emptyList(), budget).check(state, cacheFor(state));
        }
    }

    /*
     * Whether a train that reverses at its end and is reset when done has still
     * to come in and turn round before it is given its way out again. It asks as
     * soon as it has all the track of its way back, and given it then, while it
     * still holds that track, it would leave again ahead of a train that has
     * waited for it to come in. At the other end its allocation is held until it
     * has turned round.
     *
     * One that doesn't fit where it turns doesn't wait: its tail is in the way
     * of the others there in any case, and it may be stopped on its way back
     * until it is given more track. Nor is any train kept back for good: one
     * that stands that long without turning round is given track as others are.
     * A train driven by hand isn't seen to turn round. Not private, for tests.
     */
    boolean hasToTurnRoundFirst(ActiveTrain at, long now) {
        boolean comingBack = isDrivenAutomatically(at) && at.isTransitReversed() && !at.isAllocationReversed()
                && fits(at, sectionHolding(at, Math.max(1, at.getStartBlockSectionSequenceNumber())))
                && fits(at, at.getEndBlockSection());
        if (!comingBack || !isStanding(at)) {
            standingSince.remove(at);
            if (comingBack) {
                lookAgainIn(starvedMs);     // should it stop on the way, nothing else may say so
            }
            return comingBack;
        }
        standingSince.putIfAbsent(at, now);
        long left = starvedMs - (now - standingSince.get(at));
        if (left > 0) {
            lookAgainIn(left);
        }
        return left > 0;
    }

    /*
     * Look at the requests again after a time, once, for a train made to wait:
     * with every train waiting and the fast clock stopped, nothing else would.
     * If it is still made to wait then, that queues the next look.
     */
    private void lookAgainIn(long ms) {
        if (!lookAgainQueued.getAndSet(true)) {
            ThreadingUtil.runOnLayoutDelayed(() -> {
                lookAgainQueued.set(false);
                dispatcher.queueScanOfAllocationRequests();
            }, (int) ms + LOOK_AGAIN_MARGIN_MS);
        }
    }

    private static boolean fits(ActiveTrain at, Section s) {
        long length = at.getMaxTrainLengthMM();
        return s != null && length > 0 && length <= s.getActualLength();
    }

    /*
     * Whether the train already has as much allocated ahead of it as its
     * allocation setting allows: a number of Sections, one run at a time for
     * safe Sections, or no limit.
     */
    private boolean aheadLimitReached(ActiveTrain at) {
        int method = at.getAllocateMethod();
        if (method == ActiveTrain.ALLOCATE_AS_FAR_AS_IT_CAN) {
            return false;
        }
        int ahead = 0;
        for (AllocatedSection as : at.getAllocatedSectionList()) {
            if (as.getSection().getOccupancy() != Section.OCCUPIED && !as.getExited()) {
                ahead++;
            }
        }
        if (method == ActiveTrain.ALLOCATE_BY_SAFE_SECTIONS) {
            return ahead > 0;
        }
        return ahead >= method;
    }

    /*
     * The Sections of a train's Transit in which something Dispatcher keeps
     * off, such as a manual train or a Warrant, holds track.
     */
    private Set<Section> heldFrom(ActiveTrain at) {
        Set<Section> held = new HashSet<>();
        if (at.getTransit() != null) {
            for (TransitSection ts : at.getTransit().getTransitSectionList()) {
                if (dispatcher.heldFrom(at, ts.getSection()) != null) {
                    held.add(ts.getSection());
                }
            }
        }
        return held;
    }

    /*
     * Say what a train waits for when something Dispatcher keeps off holds
     * track in the runs it wants; and no longer say it when nothing does.
     */
    private void sayWhatHolds(ActiveTrain at, List<Section> wanted, Set<Section> heldFromIt) {
        for (Section s : wanted) {
            jmri.BlockHolders.Holding other = heldFromIt.contains(s) ? dispatcher.heldFrom(at, s) : null;
            if (other != null) {
                dispatcher.sayHeld(at, s, other);
                return;
            }
        }
        dispatcher.sayNotHeld(at);
    }

    /*
     * Whether every Section of a run is free now: not allocated or reserved to
     * another train, sharing no Block with one that is, not held by anything
     * else Dispatcher keeps off, and not occupied, or else still allocated to
     * this train behind it.
     */
    private boolean allFree(List<Section> path, ActiveTrain at, DeadlockCheck check, Set<Section> heldFromIt) {
        List<Section> others = new ArrayList<>();
        for (ActiveTrain t : activeTrains()) {
            if (t != at) {
                for (AllocatedSection as : t.getAllocatedSectionList()) {
                    others.add(as.getSection());
                }
                List<Section> run = runs.get(t);
                if (run != null) {
                    others.addAll(run);
                }
            }
        }
        List<Section> own = new ArrayList<>();
        for (AllocatedSection as : at.getAllocatedSectionList()) {
            own.add(as.getSection());
        }
        for (Section x : path) {
            // the train's own Sections behind it, still to be released, will be free when it gets there
            if (!own.contains(x) && (x.getState() != Section.FREE || x.getOccupancy() == Section.OCCUPIED
                    || heldFromIt.contains(x))) {
                return false;
            }
            String holder = reservedSections.get(x.getSystemName());
            if (holder != null && !holder.equals(at.getTrainName())) {
                return false;
            }
            for (Section o : others) {
                if (check.conflicts(x, o)) {
                    return false;
                }
            }
        }
        return true;
    }

    /*
     * Blocks occupied by something other than an Active Train: occupied, and in
     * none of the Sections held in the check or allocated or reserved to any
     * train. Blocks, not Sections: a Section that overlaps a train's (as Signal
     * Mast Logic's own Sections do) is occupied by that train, not by something
     * else, and its other Blocks may be free.
     */
    private Set<Block> obstacles(Map<Route, Position> state) {
        Set<Section> held = new HashSet<>();
        for (Position p : state.values()) {
            held.addAll(p.getHeld());
        }
        for (ActiveTrain t : activeTrains()) {
            for (AllocatedSection as : t.getAllocatedSectionList()) {
                held.add(as.getSection());
            }
        }
        for (List<Section> run : runs.values()) {
            held.addAll(run);
        }
        Set<Block> trains = new HashSet<>();
        for (Section x : held) {
            trains.addAll(x.getBlockList());
        }
        Set<Block> found = new HashSet<>();
        for (Section x : InstanceManager.getDefault(SectionManager.class).getNamedBeanSet()) {
            for (Block b : x.getBlockList()) {
                if (b.getState() == Block.OCCUPIED && !trains.contains(b)) {
                    found.add(b);
                }
            }
        }
        return found;
    }

    /**
     * The route a train follows: its Transit's Sections from the first to its
     * end, back again if it reverses at the end, and round again if it is reset
     * when done; then, for a train that isn't reset, on through the Transits of
     * the trains that follow it (see {@link #followChain}).
     *
     * @param at the train
     * @return the route, or null if it has no Transit
     */
    Route routeOf(@Nonnull ActiveTrain at) {
        Transit transit = at.getTransit();
        if (transit == null) {
            return null;
        }
        int end = at.getEndBlockSectionSequenceNumber();
        if (end < 1) {
            end = transit.getMaxSequence();
        }
        boolean reverses = at.getReverseAtEnd();
        boolean resets = at.getResetWhenDone();
        List<List<Option>> steps = new ArrayList<>();
        int first = firstSequence(at);
        for (int seq = first; seq <= end; seq++) {
            // where it stops at the end, and where a train that runs back and forth turns
            boolean turn = (seq == end && (reverses || !resets)) || (seq == first && reverses && resets);
            steps.add(options(at, transit, seq, false, turn));
        }
        boolean looping = resets;
        if (reverses) {
            int last = resets ? first + 1 : first;
            for (int seq = end - 1; seq >= last; seq--) {
                steps.add(options(at, transit, seq, true, seq == first));
            }
        } else if (resets) {
            // a Transit that is run again starts again with its second Section, its
            // first and last being the same Section
            if (!sameSections(transit, 1, end)) {
                looping = false;
            } else {
                steps.remove(steps.size() - 1);
            }
        }
        if (!resets) {
            looping = followChain(at, transit, steps);
        }
        if (!bySafeSections(at) && !hasPlace(steps, looping)) {
            // a train that can stop nowhere on its route has nowhere better: every Section counts
            List<List<Option>> all = new ArrayList<>();
            for (List<Option> step : steps) {
                List<Option> list = new ArrayList<>();
                for (Option o : step) {
                    list.add(new Option(o.getSection(), o.getDirection(), true));
                }
                all.add(list);
            }
            steps = all;
            if (!noPlaceReported.contains(at.getTrainName())) {
                noPlaceReported.add(at.getTrainName());
                log.info("{} can't stop in any Section of its Transit, as each is shorter than the train and"
                        + " has no stopping sensor for it, so it is given track a Section at a time",
                        at.getTrainName());
            }
        }
        if (looping && !reverses && bySafeSections(at)) {
            // it is given track only as far as the end of its Transit, which is its first Section again, before
            // its next lap is looked at
            List<Option> lapEnd = new ArrayList<>();
            for (Option o : steps.get(0)) {
                lapEnd.add(new Option(o.getSection(), o.getDirection(), true));
            }
            steps.set(0, lapEnd);
        }
        long length = at.getMaxTrainLengthMM();
        return new Route(at.getTrainName(), steps, looping, length);
    }

    /*
     * The sequence number of the first step of a train's route: a train that
     * reverses at the end comes back only to where it started.
     */
    private static int firstSequence(ActiveTrain at) {
        return at.getReverseAtEnd() ? at.getSequenceNumberComesBackTo() : 1;
    }

    /*
     * The Train Infos read for the trains that follow others, by file name,
     * read once: null for one that couldn't be read.
     */
    private final Map<String, TrainInfo> trainInfos = new HashMap<>();

    /**
     * When a train that isn't reset when done finishes, Dispatcher runs the
     * train its Train Info names next, on the same loco, from where it ended.
     * Its route goes on through that train's Transit, and the next one's, for
     * as long as each next train starts by itself. A next train that waits
     * for a start sensor or a start time may wait for good, so the route ends
     * before it: the train stands where the last one ended, as any train at
     * its end does. Places along the way are judged as for this train.
     *
     * @param at    the train
     * @param own   its Transit
     * @param steps its route so far, its own Transit's steps; the following
     *              Transits' steps are added
     * @return true if the chain comes back to the train's own Transit with no
     *         wait, so that the route is a loop through all of them
     */
    private boolean followChain(ActiveTrain at, Transit own, List<List<Option>> steps) {
        String next = at.getNextTrain();
        Set<String> seen = new HashSet<>();
        while (next != null && !next.isEmpty() && !"None".equals(next) && seen.add(next)) {
            TrainInfo info = trainInfo(next);
            if (info == null || info.getDelayedStart() != ActiveTrain.NODELAY) {
                return false;   // waits for something that may never come, or can't be read: it stands at its end
            }
            Transit transit = InstanceManager.getDefault(TransitManager.class).getTransit(info.getTransitName());
            if (transit == null) {
                return false;
            }
            int start = Math.max(1, info.getStartBlockSeq());
            int end = info.getDestinationBlockSeq() < 1 ? transit.getMaxSequence() : info.getDestinationBlockSeq();
            if (transit == own && start == firstSequence(at) && !steps.isEmpty() && sharesSection(steps.get(0), steps.get(steps.size() - 1))) {
                // back round to where the train set out: the route is one lap of the chain
                steps.remove(steps.size() - 1);
                return true;
            }
            boolean reverses = info.getReverseAtEnd();
            for (int seq = start; seq <= end; seq++) {
                List<Option> step = options(at, transit, seq, false, seq == end);
                if (seq == start && !steps.isEmpty() && sharesSection(steps.get(steps.size() - 1), step)) {
                    continue;   // it sets out from the Section the train before ended in
                }
                steps.add(step);
            }
            if (reverses) {
                for (int seq = end - 1; seq >= start; seq--) {
                    steps.add(options(at, transit, seq, true, seq == start));
                }
            }
            if (info.getResetWhenDone()) {
                // it then runs this Transit round and round: taken to stand at its end, which grants no more
                return false;
            }
            next = info.getNextTrain();
        }
        return false;
    }

    private TrainInfo trainInfo(String file) {
        if (!trainInfos.containsKey(file)) {
            TrainInfo info = null;
            try {
                info = new TrainInfoFile().readTrainInfo(file);
            } catch (org.jdom2.JDOMException | java.io.IOException e) {
                log.debug("Train Info {} not read for the deadlock check: {}", file, e.getMessage());
            }
            trainInfos.put(file, info);
        }
        return trainInfos.get(file);
    }

    private static boolean sharesSection(List<Option> a, List<Option> b) {
        for (Option x : a) {
            for (Option y : b) {
                if (x.getSection() == y.getSection()) {
                    return true;
                }
            }
        }
        return false;
    }

    /*
     * Whether a route has a place other than where it ends.
     */
    private static boolean hasPlace(List<List<Option>> steps, boolean looping) {
        int last = looping ? steps.size() : steps.size() - 1;
        for (int i = 0; i < last; i++) {
            for (Option o : steps.get(i)) {
                if (o.isPlace()) {
                    return true;
                }
            }
        }
        return false;
    }

    private static boolean sameSections(Transit transit, int a, int b) {
        return !Collections.disjoint(transit.getSectionListBySeq(a), transit.getSectionListBySeq(b));
    }

    private List<Option> options(ActiveTrain at, Transit transit, int seq, boolean back, boolean turn) {
        List<Option> list = new ArrayList<>();
        for (TransitSection ts : transit.getTransitSectionListBySeq(seq)) {
            int dir = ts.getDirection();
            if (back) {
                dir = (dir == Section.FORWARD) ? Section.REVERSE : Section.FORWARD;
            }
            list.add(new Option(ts.getSection(), dir, turn || isPlace(at, ts, dir)));
        }
        return list;
    }

    private static boolean isPlace(ActiveTrain at, TransitSection ts, int dir) {
        if (ts.isSafe() && at.getAllocateMethod() == ActiveTrain.ALLOCATE_BY_SAFE_SECTIONS) {
            // the mark is for trains allocated this way only. On other trains' Transits it says nothing about
            // where they can stop: one told to wait in a Section too short for it would run on out of it
            return true;
        }
        AutoActiveTrain aat = at.getAutoActiveTrain();
        if (!at.getAutoRun() || at.getMode() == ActiveTrain.MANUAL || aat == null) {
            return true;    // a driver can stop anywhere
        }
        if (bySafeSections(at)) {
            // Dispatcher gives such a train track only from one Safe Section to the next, and the layout's
            // signals are set out for that: it never stands anywhere else, though it could stop there
            return false;
        }
        // not only once its mode is automatic: it isn't until the train has its throttle, and it is given track before
        return aat.canStopIn(ts.getSection(), dir);
    }

    private static boolean bySafeSections(ActiveTrain at) {
        return at.getAllocateMethod() == ActiveTrain.ALLOCATE_BY_SAFE_SECTIONS;
    }

    /**
     * Where a train is: the end of the run it has been given, or else its last
     * allocated Section, holding what it has allocated.
     *
     * @param at    the train
     * @param route its route
     * @return its position
     */
    Position positionOf(@Nonnull ActiveTrain at, @Nonnull Route route) {
        Position runEnd = runEnds.get(at);
        if (runEnd != null) {
            return runEnd;
        }
        List<Section> held = new ArrayList<>();
        List<AllocatedSection> list = at.getAllocatedSectionList();
        for (int i = list.size() - 1; i >= 0; i--) {
            held.add(list.get(i).getSection());
        }
        Section last = at.getLastAllocatedSection();
        int seq = at.getLastAllocatedSectionSeqNumber();
        if (last == null || seq < 1) {
            seq = Math.max(1, at.getStartBlockSectionSequenceNumber());
            if (held.isEmpty()) {
                Section start = at.getStartBlock() == null ? null : sectionHolding(at, seq);
                if (start != null) {
                    held.add(start);
                }
            }
            return new Position(seq - firstSequence(at), held);
        }
        int end = at.getEndBlockSectionSequenceNumber();
        if (end < 1) {
            end = at.getTransit().getMaxSequence();
        }
        int first = firstSequence(at);
        int progress = at.isAllocationReversed() ? (end - first) + (end - seq) : seq - first;
        return new Position(progress, held);
    }

    /**
     * Where the trains are once each has run on to the end of the track it
     * has been given, which it can do whatever the others do: it has let go
     * of the Sections it only runs over on the way.
     * <p>
     * A train under automatic control that is moving is taken, as when it was
     * given the track, to stop at the end of the last Section, and to hold what
     * it covers there. One driven by hand may stop as soon as it is in the last
     * Section, so it is taken to cover its length behind that one too. A train
     * standing still is where it is, and one whose length or a Section's is
     * not known may cover anything: each is taken to hold all it holds now.
     *
     * @param routes       the trains and their routes
     * @param state        where the trains are now
     * @param tailsMayStay true if a train coming to a stand in its last Section
     *                     is also taken to hold all it holds now, as it may stop
     *                     with its tail still in the Section before, even if it
     *                     would fit
     * @return where they are then, a new map
     */
    private Map<Route, Position> onceArrived(Map<ActiveTrain, Route> routes, Map<Route, Position> state,
            boolean tailsMayStay) {
        Map<Route, Position> arrived = new LinkedHashMap<>(state);
        routes.forEach((t, r) -> {
            Position p = state.get(r);
            if (p == null || runEnds.containsKey(t) || r.getLength() <= 0 || isStanding(t)
                    || (tailsMayStay && isInItsLastSection(t))) {
                return;     // where a run it has been given ends is where it holds only what it covers
            }
            boolean toTheEnd = isDrivenAutomatically(t);
            List<Section> held = new ArrayList<>();
            long covered = 0;
            for (Section x : p.getHeld()) {
                if (covered >= r.getLength()) {
                    break;
                }
                if (toTheEnd || !held.isEmpty()) {
                    if (x.getActualLength() <= 0) {
                        return;
                    }
                    covered += x.getActualLength();
                }
                held.add(x);
            }
            arrived.put(r, new Position(p.getProgress(), held));
        });
        return arrived;
    }

    private static boolean isDrivenAutomatically(ActiveTrain at) {
        return at.getAutoRun() && at.getMode() != ActiveTrain.MANUAL && at.getAutoActiveTrain() != null;
    }

    /*
     * The Active Trains now. Dispatcher's own list can change as this goes
     * through it, as when a train is terminated on another thread.
     */
    private List<ActiveTrain> activeTrains() {
        List<ActiveTrain> trains = new ArrayList<>(dispatcher.getActiveTrainsList());
        trains.removeIf(Objects::isNull);
        return trains;
    }

    /*
     * Whether a train under automatic control is standing still, or hasn't its throttle yet.
     */
    private static boolean isStanding(ActiveTrain at) {
        AutoActiveTrain driver = at.getAutoActiveTrain();
        if (driver == null || !isDrivenAutomatically(at)) {
            return false;
        }
        AutoActiveTrain.AutoEngineer engineer = driver.getAutoEngineer();
        return engineer == null || engineer.isStopped();
    }

    /*
     * Whether the front of a train under automatic control is in the last Section it has been given.
     */
    private static boolean isInItsLastSection(ActiveTrain at) {
        AutoActiveTrain driver = at.getAutoActiveTrain();
        AllocatedSection front = driver == null ? null : driver.getCurrentAllocatedSection();
        return front != null && isDrivenAutomatically(at) && front.getSection() == at.getLastAllocatedSection()
                && front.getSequence() == at.getLastAllocatedSectionSeqNumber();
    }

    private static Section sectionHolding(ActiveTrain at, int seq) {
        for (Section s : at.getTransit().getSectionListBySeq(seq)) {
            if (s.containsBlock(at.getStartBlock())) {
                return s;
            }
        }
        return null;
    }

    private void report(ActiveTrain at, String why) {
        if (!why.equals(reported.get(at))) {
            reported.put(at, why);
            log.info("Prevent Deadlock: {}", why);
        }
    }

    private static String describe(Map<Route, Position> state) {
        StringBuilder b = new StringBuilder();
        for (Map.Entry<Route, Position> e : state.entrySet()) {
            b.append(e.getKey().getName()).append(" (length ").append(e.getKey().getLength()).append(", ")
                    .append(e.getKey().isLooping() ? "looping, " : "").append(e.getKey().size()).append(" steps) at ")
                    .append(e.getValue().getProgress()).append(" holding ").append(names(e.getValue().getHeld()))
                    .append("; ");
        }
        return b.toString();
    }

    private static String names(Iterable<?> items) {
        List<String> n = new ArrayList<>();
        for (Object o : items) {
            n.add(o instanceof Section ? ((Section) o).getDisplayName()
                    : o instanceof Route ? ((Route) o).getName() : String.valueOf(o));
        }
        return n.toString();
    }

    private static final Logger log = LoggerFactory.getLogger(DeadlockAvoidance.class);
}
