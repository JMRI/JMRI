package jmri.jmrit.dispatcher;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import javax.annotation.Nonnull;

import jmri.Block;
import jmri.InstanceManager;
import jmri.JmriException;
import jmri.Section;
import jmri.SectionManager;
import jmri.SignalHead;
import jmri.SignalHeadManager;
import jmri.SignalMast;
import jmri.SignalMastLogicManager;
import jmri.SignalMastManager;
import jmri.implementation.VirtualSignalHead;
import jmri.implementation.VirtualSignalMast;
import jmri.jmrit.blockboss.BlockBossLogic;
import jmri.jmrit.blockboss.BlockBossLogicProvider;
import jmri.jmrit.display.layoutEditor.LayoutBlockManager;
import jmri.jmrit.display.layoutEditor.LayoutTurnout;
import jmri.jmrit.display.layoutEditor.PositionablePoint;
import jmri.managers.DefaultSignalMastLogicManager;
import jmri.util.ThreadingUtil;

/**
 * Signals with their logic for a {@link DispatcherScenario} on the loop with a
 * passing loop: one each way at every Block boundary a signal can stand at, as
 * the Layout Editor's tools put them, each with the logic those tools give it.
 *
 * @author Keith Bruce Copyright (C) 2026
 */
final class ScenarioSignalLogic {

    /** Round the loop, the way the Blocks are named: Line1 to Line4, West, the station, East. */
    private static final List<String> LINE = List.of("Line1", "Line2", "Line3", "Line4");

    private final DispatcherScenario s;
    private final Map<String, String> names = new HashMap<>();

    private ScenarioSignalLogic(DispatcherScenario s) {
        this.s = s;
    }

    /**
     * Put Signal Heads with Simple Signal Logic at every boundary, and have
     * Dispatcher's trains follow Signal Heads, adding the Sections' direction
     * sensors to the logic where they are missing.
     *
     * @param s the scenario, on the loop with a passing loop, its Sections made
     * @return the signals
     */
    @Nonnull
    static ScenarioSignalLogic heads(@Nonnull DispatcherScenario s) {
        ScenarioSignalLogic l = new ScenarioSignalLogic(s);
        ThreadingUtil.runOnGUI(() -> {
            for (int i = 0; i + 1 < LINE.size(); i++) {
                PositionablePoint p = l.boundary(LINE.get(i), LINE.get(i + 1));
                p.setEastBoundSignal(l.head());
                p.setWestBoundSignal(l.head());
            }
            for (LayoutTurnout t : s.layout().getEditor().getLayoutTurnouts()) {
                t.setSignalA1Name(l.head());
                t.setSignalB1Name(l.head());
                t.setSignalC1Name(l.head());
            }
        });
        l.nameHeads();
        l.block("Line1", "Line2", "Line2 to Line3");
        l.block("Line2", "Line3", "Line3 to Line4");
        l.block("Line3", "Line4", "Line4 to West");
        l.facing("Line4", "West", "Main to East", "Loop to East");
        l.trailing("Main", "East", "Line1", "Line1 to Line2", BlockBossLogic.TRAILINGMAIN);
        l.trailing("Loop", "East", "Line1", "Line1 to Line2", BlockBossLogic.TRAILINGDIVERGING);
        l.block("Line4", "Line3", "Line3 to Line2");
        l.block("Line3", "Line2", "Line2 to Line1");
        l.block("Line2", "Line1", "Line1 to East");
        l.facing("Line1", "East", "Main to West", "Loop to West");
        l.trailing("Main", "West", "Line4", "Line4 to Line3", BlockBossLogic.TRAILINGMAIN);
        l.trailing("Loop", "West", "Line4", "Line4 to Line3", BlockBossLogic.TRAILINGDIVERGING);
        s.dispatcher().setSignalType(DispatcherFrame.SIGNALHEAD);
        s.dispatcher().setSetSSLDirectionalSensors(true);
        return l;
    }

    /**
     * Have the Signal Heads at the turnouts watch the turnouts' own Blocks too,
     * which the Layout Editor's tools leave out and users add.
     */
    void watchTurnoutBlocks() {
        for (String[] b : boundaries()) {
            if (s.layout().getTurnouts().containsKey(b[1])) {
                BlockBossLogic logic = BlockBossLogic.getStoppedObject(names.get(b[0] + " to " + b[1]));
                logic.setSensor5(sensor(b[1]));
                start(logic);
            }
        }
    }

    /**
     * Put Signal Masts at every boundary, have JMRI find the logic between
     * them and make the Sections from it, and have Dispatcher's trains follow
     * Signal Masts.
     *
     * @param s the scenario, on the loop with a passing loop
     * @return the signals
     * @throws JmriException if the logic can't be found
     */
    @Nonnull
    static ScenarioSignalLogic masts(@Nonnull DispatcherScenario s) throws JmriException {
        ScenarioSignalLogic l = new ScenarioSignalLogic(s);
        LayoutBlockManager lbm = InstanceManager.getDefault(LayoutBlockManager.class);
        ThreadingUtil.runOnGUI(() -> {
            for (int i = 0; i + 1 < LINE.size(); i++) {
                PositionablePoint p = l.boundary(LINE.get(i), LINE.get(i + 1));
                p.setEastBoundSignalMast(l.mast());
                p.setWestBoundSignalMast(l.mast());
            }
            for (LayoutTurnout t : s.layout().getEditor().getLayoutTurnouts()) {
                t.setSignalAMast(l.mast());
                t.setSignalBMast(l.mast());
                t.setSignalCMast(l.mast());
            }
            lbm.enableAdvancedRouting(true);
        });
        l.nameMasts();
        s.waitFor(lbm::routingStablised, "routing worked out");
        SignalMastLogicManager smlm = InstanceManager.getDefault(SignalMastLogicManager.class);
        ThreadingUtil.runOnGUI(() -> {
            try {
                smlm.automaticallyDiscoverSignallingPairs();
            } catch (JmriException ex) {
                throw new IllegalStateException(ex);
            }
            ((DefaultSignalMastLogicManager) smlm).generateSection();
        });
        s.dispatcher().setSignalType(DispatcherFrame.SIGNALMAST);
        return l;
    }

    /**
     * @param from a Block
     * @param to   the Block after it
     * @return the Signal Head a train sees leaving the first for the second
     */
    @Nonnull
    SignalHead head(@Nonnull String from, @Nonnull String to) {
        return InstanceManager.getDefault(SignalHeadManager.class).getSignalHead(names.get(from + " to " + to));
    }

    /**
     * @param from a Block
     * @param to   the Block after it
     * @return the Signal Mast a train sees leaving the first for the second
     */
    @Nonnull
    SignalMast mast(@Nonnull String from, @Nonnull String to) {
        return InstanceManager.getDefault(SignalMastManager.class).getSignalMast(names.get(from + " to " + to));
    }

    /**
     * @param first the name of a signal, such as "Line3 to Line4"
     * @param next  the name of the next
     * @return the Section made from the Signal Mast Logic between them
     */
    @Nonnull
    Section section(@Nonnull String first, @Nonnull String next) {
        String name = first + ":" + next;
        Section section = InstanceManager.getDefault(SectionManager.class).getSection(name);
        if (section == null) {
            throw new IllegalArgumentException("no Section " + name);
        }
        return section;
    }

    private String head() {
        SignalHeadManager manager = InstanceManager.getDefault(SignalHeadManager.class);
        SignalHead head = new VirtualSignalHead("IH" + (manager.getNamedBeanSet().size() + 1));
        manager.register(head);
        return head.getSystemName();
    }

    private String mast() {
        SignalMastManager manager = InstanceManager.getDefault(SignalMastManager.class);
        SignalMast mast = new VirtualSignalMast(
                "IF$vsm:basic:one-searchlight($" + (manager.getNamedBeanSet().size() + 1) + ")");
        manager.register(mast);
        return mast.getSystemName();
    }

    private List<String[]> boundaries() {
        List<String[]> l = new ArrayList<>();
        for (int i = 0; i + 1 < LINE.size(); i++) {
            l.add(new String[]{LINE.get(i), LINE.get(i + 1)});
            l.add(new String[]{LINE.get(i + 1), LINE.get(i)});
        }
        for (String[] t : new String[][]{{"West", "Line4"}, {"East", "Line1"}}) {
            l.add(new String[]{t[1], t[0]});
            l.add(new String[]{"Main", t[0]});
            l.add(new String[]{"Loop", t[0]});
        }
        return l;
    }

    private void nameHeads() {
        LayoutBlockManager lbm = InstanceManager.getDefault(LayoutBlockManager.class);
        for (String[] b : boundaries()) {
            SignalHead head = lbm.getFacingSignalHead(s.block(b[0]), s.block(b[1]));
            head.setUserName(b[0] + " to " + b[1]);
            names.put(head.getUserName(), head.getSystemName());
        }
    }

    private void nameMasts() {
        LayoutBlockManager lbm = InstanceManager.getDefault(LayoutBlockManager.class);
        for (String[] b : boundaries()) {
            SignalMast mast = lbm.getFacingSignalMast(s.block(b[0]), s.block(b[1]));
            mast.setUserName(b[0] + " to " + b[1]);
            names.put(mast.getUserName(), mast.getSystemName());
        }
    }

    private String sensor(String block) {
        Block b = s.block(block);
        return b.getSensor().getDisplayName();
    }

    private void block(String from, String to, String next) {
        BlockBossLogic logic = logic(from, to, BlockBossLogic.SINGLEBLOCK);
        logic.setSensor1(sensor(to));
        logic.setWatchedSignal1(names.get(next), false);
        start(logic);
    }

    private void facing(String from, String turnoutBlock, String closedNext, String thrownNext) {
        BlockBossLogic logic = logic(from, turnoutBlock, BlockBossLogic.FACING);
        logic.setTurnout(s.layout().turnout(turnoutBlock).getDisplayName());
        logic.setWatchedSensor1(sensor("Main"));
        logic.setWatchedSignal1(names.get(closedNext), false);
        logic.setWatchedSensor2(sensor("Loop"));
        logic.setWatchedSignal2(names.get(thrownNext));
        logic.setLimitSpeed2(true);
        start(logic);
    }

    private void trailing(String from, String turnoutBlock, String beyond, String next, int mode) {
        BlockBossLogic logic = logic(from, turnoutBlock, mode);
        logic.setTurnout(s.layout().turnout(turnoutBlock).getDisplayName());
        logic.setSensor1(sensor(beyond));
        logic.setWatchedSignal1(names.get(next), false);
        start(logic);
    }

    private BlockBossLogic logic(String from, String to, int mode) {
        BlockBossLogic logic = BlockBossLogic.getStoppedObject(names.get(from + " to " + to));
        logic.setMode(mode);
        return logic;
    }

    private static void start(BlockBossLogic logic) {
        InstanceManager.getDefault(BlockBossLogicProvider.class).register(logic);
        logic.start();
    }

    private PositionablePoint boundary(String first, String second) {
        for (PositionablePoint p : s.layout().getEditor().getPositionablePoints()) {
            if (p.getConnect1() != null && p.getConnect2() != null
                    && List.of(p.getConnect1().getBlockName(), p.getConnect2().getBlockName())
                            .containsAll(List.of(first, second))) {
                return p;
            }
        }
        throw new IllegalArgumentException("no anchor point between " + first + " and " + second);
    }
}
