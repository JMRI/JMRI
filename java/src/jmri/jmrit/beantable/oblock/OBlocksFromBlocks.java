package jmri.jmrit.beantable.oblock;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import javax.annotation.CheckForNull;
import javax.annotation.Nonnull;

import jmri.BeanSetting;
import jmri.Block;
import jmri.BlockManager;
import jmri.InstanceManager;
import jmri.JmriException;
import jmri.NamedBean;
import jmri.Path;
import jmri.jmrit.display.EditorManager;
import jmri.jmrit.display.layoutEditor.LayoutBlock;
import jmri.jmrit.display.layoutEditor.LayoutBlockManager;
import jmri.jmrit.display.layoutEditor.LayoutEditor;
import jmri.jmrit.logix.OBlock;
import jmri.jmrit.logix.OBlockManager;
import jmri.jmrit.logix.OPath;
import jmri.jmrit.logix.Portal;
import jmri.jmrit.logix.PortalManager;

/**
 * Makes an OBlock for each Block, with a Portal between each pair of
 * neighbours and an OPath for each way a train can go through, so that Warrants
 * can run on track drawn in Layout Editor.
 * <p>
 * An OPath runs from one Portal to another and sets every turnout on the way,
 * while a Block's Path only says how to reach one neighbour. So each OPath is
 * made from two of the Block's Paths whose turnouts can be set together. Where
 * Layout Editor has worked out the ways through a Block, only those are used.
 * <p>
 * Run again, it adds what is missing. It doesn't remove or change Portals and
 * OPaths already there.
 *
 * @author Keith Bruce Copyright (C) 2026
 */
final class OBlocksFromBlocks {

    private static final String PORTAL_PREFIX = "IP";
    private static final String PATH_PREFIX = "IP";
    private static final String AUTO = ":AUTO:";

    private final OBlockManager oblocks = InstanceManager.getDefault(OBlockManager.class);
    private final PortalManager portals = InstanceManager.getDefault(PortalManager.class);
    private final Map<Block, OBlock> made = new LinkedHashMap<>();

    /**
     * Make the OBlocks, Portals and OPaths for every Block.
     *
     * @return the number of Blocks imported
     */
    int importAll() {
        List<Block> blocks = new ArrayList<>(InstanceManager.getDefault(BlockManager.class).getNamedBeanSet());
        Set<OBlock> used = new HashSet<>();
        for (Block b : blocks) {
            OBlock ob = oblockFor(b, used);
            used.add(ob);
            made.put(b, ob);
            copySettings(b, ob);
        }
        made.forEach(this::addPaths);
        return blocks.size();
    }

    /**
     * Find the OBlock of a Block's track, or make it. One with the Block's user
     * name is taken to be the same track. Otherwise it is named after the
     * Block's system name: IB12 gives OB12 and IB:AUTO:0001 gives OB0001.
     */
    @Nonnull
    private OBlock oblockFor(@Nonnull Block b, @Nonnull Set<OBlock> used) {
        String userName = b.getUserName();
        if (userName != null && !userName.isEmpty()) {
            OBlock same = oblocks.getByUserName(userName);
            if (same != null && !used.contains(same)) {
                return same;
            }
        }
        String base = oblocks.getSystemNamePrefix() + number(b);
        String name = base;
        for (int n = 2;; n++) {
            OBlock ob = oblocks.getBySystemName(name);
            if (ob == null) {
                ob = oblocks.provideOBlock(name);
                ob.setUserName(userName);
                return ob;
            }
            String obName = ob.getUserName();
            if (!used.contains(ob) && (obName == null || obName.isEmpty())) {
                ob.setUserName(userName);
                return ob;
            }
            name = base + "-" + n; // taken by other track
        }
    }

    /** The part of a Block's system name after its prefix, IB or IB:AUTO: */
    @Nonnull
    private static String number(@Nonnull Block b) {
        String name = b.getSystemName();
        String prefix = InstanceManager.getDefault(BlockManager.class).getSystemNamePrefix();
        String rest = name.startsWith(prefix) ? name.substring(prefix.length()) : name;
        return rest.startsWith(AUTO) ? rest.substring(AUTO.length()) : rest;
    }

    private static void copySettings(@Nonnull Block b, @Nonnull OBlock ob) {
        if (b.getSensor() != null) {
            ob.setSensor(b.getSensor().getDisplayName());
        }
        ob.setMetricUnits(true);
        ob.setLength(b.getLengthMm());
        ob.setCurvature(b.getCurvature());
        ob.setPermissiveWorking(b.getPermissiveWorking());
        if (b.getReporter() != null) {
            ob.setReporter(b.getReporter());
            ob.setReportingCurrent(b.isReportingCurrent());
        }
        if (ob.getComment() == null) {
            ob.setComment(b.getComment());
        }
        if (!b.getBlockSpeed().isEmpty() && !b.getBlockSpeed().contains("Global")) { // NOI18N
            try {
                ob.setBlockSpeed(b.getBlockSpeed());
            } catch (JmriException ex) {
                log.warn("Speed of Block {} not copied: {}", b.getDisplayName(), ex.getMessage());
            }
        }
    }

    private void addPaths(@Nonnull Block b, @Nonnull OBlock ob) {
        List<Path> paths = new ArrayList<>();
        for (Path p : b.getPaths()) {
            if (p.getBlock() != null && p.getBlock() != b && made.containsKey(p.getBlock())) {
                paths.add(p);
                portalBetween(ob, made.get(p.getBlock()));
            }
        }
        Set<Path> paired = new HashSet<>();
        for (int i = 0; i < paths.size(); i++) {
            for (int j = i + 1; j < paths.size(); j++) {
                Path p = paths.get(i);
                Path q = paths.get(j);
                List<BeanSetting> settings = together(p, q);
                if (settings != null && isWayThrough(b, p, q, paths.size())) {
                    paired.add(p);
                    paired.add(q);
                    addPath(ob, portalTo(ob, p), portalTo(ob, q), settings,
                            b.getRouteLengthMm(p.getBlock(), q.getBlock()));
                }
            }
        }
        for (Path p : paths) {
            if (!paired.contains(p)) { // the track ends in this Block
                addPath(ob, portalTo(ob, p), null, p.getSettings(), b.getLengthMm());
            }
        }
    }

    /**
     * Can a train go from one neighbour to the other? Not if they are the same
     * Block, nor across a turntable or traverser, which has to move between
     * them, nor where Layout Editor knows there is no way. Where it hasn't
     * worked the ways out, two Paths that need no turnout, of three or more,
     * are a way only if they leave in opposite directions, as at a crossing.
     */
    private static boolean isWayThrough(@Nonnull Block b, @Nonnull Path p, @Nonnull Path q, int count) {
        if (p.getBlock() == q.getBlock()) {
            return false;
        }
        LayoutBlock lb = InstanceManager.getDefault(LayoutBlockManager.class).getLayoutBlock(b);
        if (lb != null && isMovingTrack(lb)) {
            return false;
        }
        if (lb != null && lb.getNumberOfThroughPaths() > 0) {
            return lb.validThroughPath(p.getBlock(), q.getBlock());
        }
        if (count < 3 || !p.getSettings().isEmpty() || !q.getSettings().isEmpty()) {
            return true;
        }
        int pd = p.getToBlockDirection();
        int qd = q.getToBlockDirection();
        return pd == Path.NONE || qd == Path.NONE
                || east(pd) * east(qd) + north(pd) * north(qd) < 0;
    }

    private static boolean isMovingTrack(@Nonnull LayoutBlock lb) {
        return InstanceManager.getDefault(EditorManager.class).getAll(LayoutEditor.class).stream()
                .anyMatch(panel -> panel.getLayoutTurntables().stream().anyMatch(t -> t.getLayoutBlock() == lb)
                        || panel.getLayoutTraversers().stream().anyMatch(t -> t.getLayoutBlock() == lb));
    }

    private static int east(int direction) {
        return ((direction & Path.EAST) != 0 ? 1 : 0) - ((direction & Path.WEST) != 0 ? 1 : 0);
    }

    private static int north(int direction) {
        return ((direction & Path.NORTH) != 0 ? 1 : 0) - ((direction & Path.SOUTH) != 0 ? 1 : 0);
    }

    /**
     * The settings of two Paths, each turnout once.
     *
     * @return null if one turnout would have to be set both ways
     */
    @CheckForNull
    private static List<BeanSetting> together(@Nonnull Path p, @Nonnull Path q) {
        Map<NamedBean, BeanSetting> all = new LinkedHashMap<>();
        List<BeanSetting> both = new ArrayList<>(p.getSettings());
        both.addAll(q.getSettings());
        for (BeanSetting s : both) {
            BeanSetting other = all.putIfAbsent(s.getBean(), s);
            if (other != null && other.getSetting() != s.getSetting()) {
                return null;
            }
        }
        return new ArrayList<>(all.values());
    }

    @Nonnull
    private Portal portalTo(@Nonnull OBlock ob, @Nonnull Path p) {
        return portalBetween(ob, made.get(p.getBlock()));
    }

    @Nonnull
    private Portal portalBetween(@Nonnull OBlock a, @Nonnull OBlock b) {
        for (Portal p : a.getPortals()) {
            if ((p.getFromBlock() == a && p.getToBlock() == b) || (p.getFromBlock() == b && p.getToBlock() == a)) {
                return p;
            }
        }
        int start = oblocks.getSystemNamePrefix().length();
        String base = PORTAL_PREFIX + a.getSystemName().substring(start) + "-" + b.getSystemName().substring(start);
        String name = base;
        for (int n = 2; portals.getPortal(name) != null; n++) {
            name = base + "-" + n; // a Portal elsewhere has this name
        }
        Portal portal = portals.providePortal(name);
        portal.setFromBlock(a, false);
        portal.setToBlock(b, false);
        return portal;
    }

    private static void addPath(@Nonnull OBlock ob, @Nonnull Portal from, @CheckForNull Portal to,
            @Nonnull List<BeanSetting> settings, float length) {
        int n = 0;
        while (ob.getPathByName(PATH_PREFIX + n) != null) {
            n++;
        }
        OPath path = new OPath(PATH_PREFIX + n, ob, from, to, settings);
        if (ob.getPaths().contains(path)) {
            return; // there already
        }
        path.setLength(length);
        ob.addPath(path);
    }

    /**
     * A signal Layout Editor has where a train enters an OBlock's track from
     * a neighbour, for the Portal between them: a signal mast, or else a
     * signal head, as Dispatcher finds them.
     */
    static final class PortalSignal {
        final Portal portal;
        final OBlock protectedBlock;
        final NamedBean signal;
        /** The signal on the Portal already for that way, or null if there is none. */
        final NamedBean present;

        PortalSignal(Portal portal, OBlock protectedBlock, NamedBean signal, NamedBean present) {
            this.portal = portal;
            this.protectedBlock = protectedBlock;
            this.signal = signal;
            this.present = present;
        }
    }

    /**
     * The signals Layout Editor has at the Portals between the OBlocks made
     * here, each way. Call after {@link #importAll()}.
     *
     * @return one for each way into an OBlock that Layout Editor has a signal
     *         for
     */
    @Nonnull
    List<PortalSignal> layoutSignals() {
        List<PortalSignal> found = new ArrayList<>();
        LayoutBlockManager lbm = InstanceManager.getDefault(LayoutBlockManager.class);
        Map<OBlock, Block> blockOf = new HashMap<>();
        made.forEach((b, ob) -> blockOf.put(ob, b));
        for (Map.Entry<Block, OBlock> e : made.entrySet()) {
            OBlock ob = e.getValue();
            for (Portal p : ob.getPortals()) {
                OBlock other = p.getOpposingBlock(ob);
                Block from = other == null ? null : blockOf.get(other);
                if (from == null || lbm.getLayoutBlock(from) == null || lbm.getLayoutBlock(e.getKey()) == null) {
                    continue; // not both on a Layout Editor panel
                }
                // facing a train in the neighbour, protecting this Block
                NamedBean signal = lbm.getFacingNamedBean(from, e.getKey(), null);
                if (signal instanceof jmri.SignalMast || signal instanceof jmri.SignalHead) {
                    found.add(new PortalSignal(p, ob, signal, p.getSignalProtectingBlock(ob)));
                }
            }
        }
        return found;
    }

    /**
     * Put on each Portal the signals Layout Editor has there, where the Portal
     * has none for that way, with an offset of 0, as Layout Editor has no
     * offset to give. A signal already on a Portal stays.
     *
     * @param signals the signals, from {@link #layoutSignals()}
     * @return the number put on Portals
     */
    static int copySignals(@Nonnull List<PortalSignal> signals) {
        int copied = 0;
        for (PortalSignal s : signals) {
            if (s.present == null && s.portal.setProtectSignal(s.signal, 0.0f, s.protectedBlock)) {
                copied++;
            } else if (s.present != null && s.present != s.signal) {
                log.warn("Portal {}: signal {} protects {}, not Layout Editor's {}: left as it is",
                        s.portal.getName(), s.present.getDisplayName(), s.protectedBlock.getDisplayName(),
                        s.signal.getDisplayName());
            }
        }
        return copied;
    }

    private static final org.slf4j.Logger log = org.slf4j.LoggerFactory.getLogger(OBlocksFromBlocks.class);
}
