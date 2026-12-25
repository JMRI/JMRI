package jmri.jmrit.dispatcher;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.awt.geom.Point2D;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

import jmri.Block;
import jmri.InstanceManager;
import jmri.Section;
import jmri.Sensor;
import jmri.SensorManager;
import jmri.Turnout;
import jmri.TurnoutManager;
import jmri.jmrit.display.EditorManager;
import jmri.jmrit.display.layoutEditor.*;
import jmri.jmrix.can.CanMessage;
import jmri.jmrix.can.CanReply;
import jmri.jmrix.can.CanSystemConnectionMemo;
import jmri.jmrix.can.TrafficControllerScaffold;
import jmri.jmrix.can.cbus.CbusTurnout;
import jmri.jmrix.can.cbus.CbusTurnoutManager;
import jmri.util.JUnitAppender;
import jmri.util.JUnitUtil;
import jmri.util.ThreadingUtil;
import jmri.util.junit.annotations.DisabledIfHeadless;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

/**
 * Every kind of point Dispatcher sets for a train, held for it, against every
 * way it can be changed: a change from outside JMRI is put back to the
 * position the train needs, a change asked for inside JMRI is refused, and
 * once the train has let go of it the change stands.
 * <p>
 * The turnouts are CBUS ones, so that a change from outside JMRI arrives as
 * it does on a layout: as an event on the bus.
 *
 * @author Keith Bruce Copyright (C) 2026
 */
@DisabledIfHeadless
public class TurnoutPutBackMatrixTest {

    /** The kinds of point, as drawn on a Layout Editor panel. */
    enum Kind {
        RH, LH, WYE, RH_XOVER, LH_XOVER, DOUBLE_XOVER,
        TWO_ADDRESSES, TWO_ADDRESSES_INVERTED, DOUBLE_XOVER_TWO_ADDRESSES,
        SINGLE_SLIP, DOUBLE_SLIP, THREE_WAY, TURNTABLE, TRAVERSER
    }

    /** Where a change comes from. */
    enum Source {
        /** A cab, a push button or another module sends the turnout's event. */
        BUS,
        /** Another program on the same CBUS connection sends the event. */
        BUS_FROM_JMRI_CONNECTION,
        /** Its feedback sensor reports it has moved, as when moved by hand. */
        FEEDBACK,
        /** Logix, a Route or a script sets it. */
        JMRI,
        /** A click on the panel. */
        PANEL
    }

    private TrafficControllerScaffold tc;
    private CanSystemConnectionMemo memo;
    private LayoutEditor panel;
    private TurnoutHolds holds;
    private ActiveTrain up;
    private ActiveTrain down;
    private int nextEvent = 1;

    /** A point drawn and worked as a kind of point. */
    private final class Point {
        // what the train needs: each turnout and its position
        final Map<Turnout, Integer> needs = new LinkedHashMap<>();
        // what Dispatcher is given for it
        final List<LayoutTrackExpectedState<LayoutTurnout>> expected = new ArrayList<>();
        // the other rays or lanes of a turntable or traverser
        final List<Turnout> others = new ArrayList<>();
        LayoutTurnout drawn;
        LayoutTurntable turntable;
        LayoutTraverser traverser;
    }

    private Turnout cbus(String name) {
        Turnout t = InstanceManager.getDefault(TurnoutManager.class)
                .provideTurnout("MT+N1E" + (nextEvent++));
        t.setUserName(name);
        return t;
    }

    private final List<LayoutTurnout> drawnTurnouts = new ArrayList<>();

    private LayoutTurnout draw(LayoutTurnout lt, LayoutTrackView v) {
        drawnTurnouts.add(lt);
        ThreadingUtil.runOnGUI(() -> panel.addLayoutTrack(lt, v));
        return lt;
    }

    private Point point(Kind kind, int position) {
        Point p = new Point();
        Point2D at = new Point2D.Double(100, 100);
        ThreadingUtil.runOnGUI(() -> {
            switch (kind) {
                case RH:
                case TWO_ADDRESSES:
                case TWO_ADDRESSES_INVERTED: {
                    LayoutRHTurnout lt = new LayoutRHTurnout("TO1", panel);
                    p.drawn = draw(lt, new LayoutRHTurnoutView(lt, at, 0, 1, 1, panel));
                    break;
                }
                case LH: {
                    LayoutLHTurnout lt = new LayoutLHTurnout("TO1", panel);
                    p.drawn = draw(lt, new LayoutLHTurnoutView(lt, at, 0, 1, 1, panel));
                    break;
                }
                case WYE: {
                    LayoutWye lt = new LayoutWye("TO1", panel);
                    p.drawn = draw(lt, new LayoutWyeView(lt, at, 0, 1, 1, panel));
                    break;
                }
                case RH_XOVER: {
                    LayoutRHXOver lt = new LayoutRHXOver("TO1", panel);
                    p.drawn = draw(lt, new LayoutRHXOverView(lt, at, 0, 1, 1, panel));
                    break;
                }
                case LH_XOVER: {
                    LayoutLHXOver lt = new LayoutLHXOver("TO1", panel);
                    p.drawn = draw(lt, new LayoutLHXOverView(lt, at, 0, 1, 1, panel));
                    break;
                }
                case DOUBLE_XOVER:
                case DOUBLE_XOVER_TWO_ADDRESSES: {
                    LayoutDoubleXOver lt = new LayoutDoubleXOver("TO1", panel);
                    p.drawn = draw(lt, new LayoutDoubleXOverView(lt, at, 0, 1, 1, panel));
                    break;
                }
                case SINGLE_SLIP: {
                    LayoutSingleSlip lt = new LayoutSingleSlip("SL1", panel);
                    p.drawn = draw(lt, new LayoutSingleSlipView(lt, at, 0, panel));
                    break;
                }
                case DOUBLE_SLIP: {
                    LayoutDoubleSlip lt = new LayoutDoubleSlip("SL1", panel);
                    p.drawn = draw(lt, new LayoutDoubleSlipView(lt, at, 0, panel));
                    break;
                }
                case THREE_WAY: {
                    LayoutLHTurnout lt = new LayoutLHTurnout("TO1", panel);
                    p.drawn = draw(lt, new LayoutLHTurnoutView(lt, at, 0, 1, 1, panel));
                    break;
                }
                case TURNTABLE: {
                    LayoutTurntable tt = new LayoutTurntable("TUR1", panel);
                    tt.setTurnoutControlled(true);
                    for (int i = 0; i < 4; i++) {
                        tt.addRay(i * 45.0);
                    }
                    panel.addLayoutTrack(tt, new LayoutTurntableView(tt, at, panel));
                    p.turntable = tt;
                    break;
                }
                case TRAVERSER: {
                    LayoutTraverser tr = new LayoutTraverser("TRV1", panel);
                    tr.setTurnoutControlled(true);
                    for (int i = 0; i < 3; i++) {
                        tr.addSlotPair();
                    }
                    panel.addLayoutTrack(tr, new LayoutTraverserView(tr, at, panel));
                    p.traverser = tr;
                    break;
                }
                default:
                    throw new IllegalArgumentException(kind.toString());
            }
        });
        switch (kind) {
            case SINGLE_SLIP:
            case DOUBLE_SLIP: {
                LayoutSlip slip = (LayoutSlip) p.drawn;
                Turnout a = cbus("Slip A");
                Turnout b = cbus("Slip B");
                ThreadingUtil.runOnGUI(() -> {
                    slip.setTurnout(a.getSystemName());
                    slip.setTurnoutB(b.getSystemName());
                });
                p.needs.put(a, slip.getTurnoutState(position));
                p.needs.put(b, slip.getTurnoutBState(position));
                p.expected.add(new LayoutTrackExpectedState<>(slip, position));
                break;
            }
            case THREE_WAY: {
                Turnout first = cbus("Three-way first");
                Turnout second = cbus("Three-way second");
                LayoutRHTurnout lt2 = ThreadingUtil.runOnGUIwithReturn(() -> {
                    p.drawn.setTurnout(first.getSystemName());
                    LayoutRHTurnout t2 = new LayoutRHTurnout("TO2", panel);
                    draw(t2, new LayoutRHTurnoutView(t2, new Point2D.Double(140, 100), 0, 1, 1, panel));
                    t2.setTurnout(second.getSystemName());
                    return t2;
                });
                // position 0: straight on (both closed); 1: left; 2: right
                int firstNeeds = position == 1 ? Turnout.THROWN : Turnout.CLOSED;
                int secondNeeds = position == 2 ? Turnout.THROWN : Turnout.CLOSED;
                p.needs.put(first, firstNeeds);
                p.expected.add(new LayoutTrackExpectedState<>(p.drawn, firstNeeds));
                if (position != 1) {
                    // the second is only passed over when the first is closed
                    p.needs.put(second, secondNeeds);
                    p.expected.add(new LayoutTrackExpectedState<>(lt2, secondNeeds));
                }
                break;
            }
            case TURNTABLE:
            case TRAVERSER: {
                int rays = kind == Kind.TURNTABLE ? 4 : 3;
                List<Turnout> rayTurnouts = new ArrayList<>();
                for (int i = 0; i < rays; i++) {
                    Turnout t = cbus((kind == Kind.TURNTABLE ? "Ray " : "Lane ") + i);
                    rayTurnouts.add(t);
                    int index = i;
                    ThreadingUtil.runOnGUI(() -> {
                        if (kind == Kind.TURNTABLE) {
                            p.turntable.setRayTurnout(index, t.getSystemName(), Turnout.THROWN);
                        } else {
                            p.traverser.setSlotTurnout(index * 2, t.getSystemName(), Turnout.THROWN);
                        }
                    });
                }
                Turnout ray = rayTurnouts.get(position);
                p.needs.put(ray, Turnout.THROWN);
                rayTurnouts.stream().filter(t -> t != ray).forEach(p.others::add);
                // as the turntable or traverser gives it to Dispatcher: a turnout not on any panel
                LayoutLHTurnout wrapper = ThreadingUtil.runOnGUIwithReturn(() -> {
                    LayoutLHTurnout w = new LayoutLHTurnout("WRAPPER", panel);
                    w.setTurnout(ray.getSystemName());
                    return w;
                });
                p.expected.add(new LayoutTrackExpectedState<>(wrapper, Turnout.THROWN));
                break;
            }
            default: {
                Turnout t = cbus("Points");
                ThreadingUtil.runOnGUI(() -> p.drawn.setTurnout(t.getSystemName()));
                p.needs.put(t, position);
                p.expected.add(new LayoutTrackExpectedState<>(p.drawn, position));
                if (kind == Kind.TWO_ADDRESSES || kind == Kind.TWO_ADDRESSES_INVERTED
                        || kind == Kind.DOUBLE_XOVER_TWO_ADDRESSES) {
                    Turnout t2 = cbus("Points second address");
                    boolean inverted = kind == Kind.TWO_ADDRESSES_INVERTED;
                    ThreadingUtil.runOnGUI(() -> {
                        p.drawn.setSecondTurnout(t2.getSystemName());
                        p.drawn.setSecondTurnoutInverted(inverted);
                    });
                    p.needs.put(t2, inverted ? Turnout.invertTurnoutState(position) : position);
                }
                break;
            }
        }
        return p;
    }

    private static int other(int position) {
        return position == Turnout.CLOSED ? Turnout.THROWN : Turnout.CLOSED;
    }

    /** The position the last event sent for the turnout on the bus set it to. */
    private int lastSent(Turnout t) {
        String address = t.getSystemName().substring("MT".length());
        int event = Integer.parseInt(address.substring(address.indexOf('E') + 1));
        for (int i = tc.outbound.size() - 1; i >= 0; i--) {
            CanMessage m = tc.outbound.get(i);
            if (m.getNumDataElements() == 5 && m.getElement(4) == event && m.getElement(3) == 0
                    && m.getElement(2) == 1 && m.getElement(1) == 0) {
                return m.getElement(0) == 0x90 ? Turnout.THROWN : Turnout.CLOSED;
            }
        }
        return Turnout.UNKNOWN;
    }

    private int sentCount() {
        return tc.outbound.size();
    }

    private void set(Point p) {
        // as Dispatcher sets it for the train
        p.needs.forEach((t, position) -> ThreadingUtil.runOnLayout(() -> t.setCommandedState(position)));
    }

    private static int[] frame(Turnout t, int position) {
        String address = t.getSystemName().substring("MT".length());
        int event = Integer.parseInt(address.substring(address.indexOf('E') + 1));
        return new int[]{position == Turnout.THROWN ? 0x90 : 0x91, 0, 1, 0, event};
    }

    /**
     * Change a turnout from a source.
     */
    private void change(Point p, Turnout t, int position, Source source) {
        switch (source) {
            case BUS: {
                CanReply r = new CanReply(frame(t, position), 0x12);
                ThreadingUtil.runOnLayout(() -> ((CbusTurnout) t).reply(r));
                break;
            }
            case BUS_FROM_JMRI_CONNECTION: {
                CanMessage m = new CanMessage(frame(t, position), 0x12);
                ThreadingUtil.runOnLayout(() -> ((CbusTurnout) t).message(m));
                break;
            }
            case FEEDBACK: {
                Sensor s = InstanceManager.getDefault(SensorManager.class).provideSensor("IS" + t.getSystemName());
                ThreadingUtil.runOnLayout(() -> {
                    try {
                        if (t.getFeedbackMode() != Turnout.ONESENSOR) {
                            s.setKnownState(t.getCommandedState() == Turnout.THROWN ? Sensor.ACTIVE : Sensor.INACTIVE);
                            t.setFeedbackMode(Turnout.ONESENSOR);
                            t.provideFirstFeedbackSensor(s.getSystemName());
                        }
                        s.setKnownState(position == Turnout.THROWN ? Sensor.ACTIVE : Sensor.INACTIVE);
                    } catch (jmri.JmriException e) {
                        throw new IllegalStateException(e);
                    }
                });
                break;
            }
            case JMRI:
                ThreadingUtil.runOnLayout(() -> t.setCommandedState(position));
                break;
            case PANEL:
                ThreadingUtil.runOnGUI(() -> click(p, t, position));
                break;
            default:
                throw new IllegalArgumentException(source.toString());
        }
    }

    // a click on the panel that would set the turnout to the position
    private void click(Point p, Turnout t, int position) {
        if (p.turntable != null) {
            if (position == Turnout.THROWN) {
                p.turntable.setPosition(rayIndex(p, t));
            }
            return;
        }
        if (p.traverser != null) {
            if (position == Turnout.THROWN) {
                p.traverser.setPosition(rayIndex(p, t) * 2);
            }
            return;
        }
        if (p.drawn instanceof LayoutSlip) {
            LayoutSlip slip = (LayoutSlip) p.drawn;
            slip.toggleState(slip.getTurnout() == t ? HitPointType.SLIP_LEFT : HitPointType.SLIP_RIGHT);
            return;
        }
        for (LayoutTurnout lt : drawnTurnouts) {
            if (lt.getTurnout() == t) {
                lt.setState(position);
                return;
            }
            if (lt.getSecondTurnout() == t) {
                lt.setState(lt.isSecondTurnoutInverted() ? Turnout.invertTurnoutState(position) : position);
                return;
            }
        }
    }

    private int rayIndex(Point p, Turnout t) {
        int n = p.turntable != null ? p.turntable.getNumberRays() : p.traverser.getNumberSlots();
        for (int i = 0; i < n; i++) {
            Turnout r = p.turntable != null ? p.turntable.getRayTurnout(i) : p.traverser.getSlotTurnout(i);
            if (r == t) {
                return p.turntable != null ? i : i / 2;
            }
        }
        throw new IllegalArgumentException(t.getDisplayName());
    }

    // the feedback sensors show where the points went: where they were last commanded
    private void feedbackFollowsCommands(Point p) {
        List<Turnout> all = new ArrayList<>(p.needs.keySet());
        all.addAll(p.others);
        for (Turnout t : all) {
            Sensor s = InstanceManager.getDefault(SensorManager.class).getSensor("IS" + t.getSystemName());
            if (s != null && t.getFeedbackMode() == Turnout.ONESENSOR) {
                ThreadingUtil.runOnLayout(() -> {
                    try {
                        s.setKnownState(t.getCommandedState() == Turnout.THROWN ? Sensor.ACTIVE : Sensor.INACTIVE);
                    } catch (jmri.JmriException e) {
                        throw new IllegalStateException(e);
                    }
                });
            }
        }
        JUnitUtil.waitFor(50);
    }

    private static boolean fromOutside(Source source) {
        return source == Source.BUS || source == Source.BUS_FROM_JMRI_CONNECTION || source == Source.FEEDBACK;
    }

    /** The changes that would move a point away from what the train needs. */
    private static List<Object[]> changes(Point p) {
        List<Object[]> result = new ArrayList<>();
        p.needs.forEach((t, position) -> result.add(new Object[]{t, other(position)}));
        if (!p.others.isEmpty()) {
            // another ray or lane: the turntable or traverser sent elsewhere
            result.add(new Object[]{p.others.get(0), Turnout.THROWN});
        }
        return result;
    }

    static Stream<Arguments> cases() {
        List<Arguments> result = new ArrayList<>();
        for (Kind kind : Kind.values()) {
            for (int position : positions(kind)) {
                for (Source source : Source.values()) {
                    result.add(Arguments.of(kind, position, source));
                }
            }
        }
        return result.stream();
    }

    private static int[] positions(Kind kind) {
        switch (kind) {
            case SINGLE_SLIP:
                return new int[]{LayoutTurnout.STATE_AC, LayoutTurnout.STATE_AD, LayoutTurnout.STATE_BD};
            case DOUBLE_SLIP:
                return new int[]{LayoutTurnout.STATE_AC, LayoutTurnout.STATE_AD, LayoutTurnout.STATE_BD,
                        LayoutTurnout.STATE_BC};
            case THREE_WAY:
                return new int[]{0, 1, 2};
            case TURNTABLE:
                return new int[]{0, 3};
            case TRAVERSER:
                return new int[]{0, 2};
            default:
                return new int[]{Turnout.CLOSED, Turnout.THROWN};
        }
    }

    private static AllocatedSection section(ActiveTrain at) {
        AllocatedSection as = mock(AllocatedSection.class);
        when(as.getActiveTrain()).thenReturn(at);
        return as;
    }

    /** What the point is set to now, turnout by turnout, as JMRI and the bus last had it. */
    private String state(Point p) {
        StringBuilder sb = new StringBuilder();
        p.needs.keySet().forEach(t -> sb.append(t.getUserName()).append(" commanded ")
                .append(t.getCommandedState()).append(" sent ").append(lastSent(t)).append("; "));
        p.others.forEach(t -> sb.append(t.getUserName()).append(" commanded ")
                .append(t.getCommandedState()).append(" sent ").append(lastSent(t)).append("; "));
        return sb.toString();
    }

    /** The panel draws a held turntable or traverser at the ray or lane it is held at. */
    private void assertDrawnWhereHeld(Point p, String after) {
        if (p.turntable == null && p.traverser == null) {
            return;
        }
        int ray = rayIndex(p, p.needs.keySet().iterator().next());
        int drawn = ThreadingUtil.runOnGUIwithReturn(() -> p.turntable != null ? p.turntable.getPosition()
                : p.traverser.getPosition() / 2);
        assertEquals(ray, drawn, "drawn where it is held after " + after);
        if (p.turntable != null) {
            assertEquals(ray, (int) ThreadingUtil.runOnGUIwithReturn(() -> p.turntable.getCommandedPosition()),
                    "drawn there, not hidden as on the move, after " + after);
        }
    }

    @ParameterizedTest(name = "{0} {1} {2}")
    @MethodSource("cases")
    public void testHeldThenLetGo(Kind kind, int position, Source source) {
        Point p = point(kind, position);
        set(p);
        JUnitUtil.waitFor(() -> p.needs.entrySet().stream()
                .allMatch(e -> e.getKey().getCommandedState() == e.getValue()), "set for the train");
        AllocatedSection as = section(up);
        holds.hold(as, p.expected);

        for (Object[] c : changes(p)) {
            Turnout t = (Turnout) c[0];
            int to = (Integer) c[1];
            int sentBefore = sentCount();
            change(p, t, to, source);
            JUnitUtil.waitFor(100);
            JUnitUtil.waitFor(() -> p.needs.entrySet().stream()
                    .allMatch(e -> e.getKey().getCommandedState() == e.getValue()),
                    "held as the train needs it after " + t.getUserName() + " was set " + to + " from " + source
                    + ": " + state(p));
            if (source == Source.FEEDBACK) {
                feedbackFollowsCommands(p);
            }
            assertDrawnWhereHeld(p, t.getUserName() + " was set " + to + " from " + source);
            if (fromOutside(source)) {
                // the turnouts the train needs, sent the way it needs them
                p.needs.forEach((nt, needed) -> {
                    if (lastSent(nt) != Turnout.UNKNOWN || nt == t) {
                        assertEquals((int) needed, lastSent(nt), nt.getUserName() + " sent back for the train after "
                                + t.getUserName() + " was set " + to + " from " + source + ": " + state(p));
                    }
                });
            } else {
                // nothing sent that moves it away from what the train needs
                for (int i = sentBefore; i < tc.outbound.size(); i++) {
                    CanMessage m = tc.outbound.get(i);
                    for (Map.Entry<Turnout, Integer> e : p.needs.entrySet()) {
                        int[] wrong = frame(e.getKey(), other(e.getValue()));
                        boolean same = m.getNumDataElements() == 5;
                        for (int j = 0; same && j < 5; j++) {
                            same = m.getElement(j) == wrong[j];
                        }
                        assertEquals(false, same, e.getKey().getUserName() + " sent the wrong way after "
                                + t.getUserName() + " was set " + to + " from " + source + ": " + state(p));
                    }
                }
            }
        }
        JUnitAppender.suppressMessagesContaining("Turnout ", "from outside JMRI");

        holds.release(as);
        if (source == Source.FEEDBACK) {
            // the points moved back when they were put back: their feedback shows it
            feedbackFollowsCommands(p);
        }
        Object[] c = changes(p).get(0);
        Turnout t = (Turnout) c[0];
        int to = (Integer) c[1];
        change(p, t, to, source);
        JUnitUtil.waitFor(150);
        if (source != Source.PANEL || p.turntable == null && p.traverser == null || to == Turnout.THROWN) {
            assertEquals(to, t.getCommandedState(), "let go: the change stands for " + t.getUserName() + " from "
                    + source + ": " + state(p));
        }
    }

    // --- a turntable through a train's route: in by one ray, out by another ---

    private Section sectionOf(Block... blocks) {
        Section s = mock(Section.class);
        when(s.getBlockList()).thenReturn(List.of(blocks));
        return s;
    }

    private AllocatedSection section(ActiveTrain at, Section s) {
        AllocatedSection as = section(at);
        when(as.getSection()).thenReturn(s);
        return as;
    }

    private Turnout ray(Point p, int i) {
        return p.turntable.getRayTurnout(i);
    }

    private static List<LayoutTrackExpectedState<LayoutTurnout>> needs(Turnout ray) {
        LayoutTurnout lt = mock(LayoutTurnout.class);
        when(lt.getTurnout()).thenReturn(ray);
        return List.of(new LayoutTrackExpectedState<>(lt, Turnout.THROWN));
    }

    @Test
    public void testTrainTakesItsTurntableHoldToTheRayItLeavesBy() {
        Point p = point(Kind.TURNTABLE, 0);
        LayoutBlock lb = InstanceManager.getDefault(LayoutBlockManager.class).createNewLayoutBlock("ILB1", "Turntable");
        lb.initializeLayoutBlock();
        ThreadingUtil.runOnGUI(() -> p.turntable.setLayoutBlock(lb));
        Block shed = new Block("IB3", "Shed road");
        AllocatedSection in = section(up, sectionOf(lb.getBlock()));
        AllocatedSection out = section(up, sectionOf(shed));
        set(p);
        holds.hold(in, needs(ray(p, 0)));
        assertEquals(Turnout.THROWN, ray(p, 0).getLockedPosition(), "held at the ray it comes in by");
        assertEquals(Turnout.CLOSED, ray(p, 2).getLockedPosition(), "the other rays held closed");

        // on the turntable, its next Section is allocated: Dispatcher sends the turntable to the ray it leaves by
        assertTrue(holds.canSet(ray(p, 2), Turnout.THROWN, up), "its own turntable");
        holds.aboutToSet(ray(p, 2), Turnout.THROWN, up);
        ThreadingUtil.runOnLayout(() -> ray(p, 2).setCommandedState(Turnout.THROWN));
        holds.hold(out, needs(ray(p, 2)));
        assertEquals(Turnout.THROWN, ray(p, 2).getCommandedState(), "sent on");
        assertEquals(Turnout.CLOSED, ray(p, 0).getCommandedState(), "the turntable closed the ray it came in by");
        assertEquals(Turnout.THROWN, ray(p, 2).getLockedPosition(), "the hold went with it");
        assertEquals(Turnout.CLOSED, ray(p, 0).getLockedPosition());

        // something else asks for the turntable while the train is on it
        AllocatedSection other = section(down, sectionOf(lb.getBlock()));
        assertFalse(holds.canSet(ray(p, 1), Turnout.THROWN, down), "another train waits for it");

        // off the turntable, on the shed road: the turntable is free, though the shed road is still allocated
        holds.release(in);
        assertFalse(ray(p, 0).isLocked() || ray(p, 1).isLocked() || ray(p, 2).isLocked() || ray(p, 3).isLocked(),
                "let go once the train has left the turntable's Section");
        assertTrue(holds.canSet(ray(p, 1), Turnout.THROWN, down), "free for the next train");
        holds.release(out);
        holds.release(other);
    }

    @Test
    public void testTurntableHeldWhileOffAndOn() {
        Point p = point(Kind.TURNTABLE, 1);
        set(p);
        holds.hold(section(up), needs(ray(p, 1)));
        holds.setEnabled(false);
        assertFalse(ray(p, 1).isLocked() || ray(p, 0).isLocked(), "off: let go");
        change(p, ray(p, 0), Turnout.THROWN, Source.BUS);
        JUnitUtil.waitFor(100);
        assertEquals(Turnout.THROWN, ray(p, 0).getCommandedState(), "off: not sent back");
        holds.setEnabled(true);
        assertEquals(Turnout.THROWN, ray(p, 1).getLockedPosition(), "on: held again at its ray");
        assertEquals(Turnout.CLOSED, ray(p, 0).getLockedPosition());
    }

    /** A person has taken the train over: the turntable is theirs, and nothing says it is sent back. */
    @Test
    public void testTurntableLeftToThePersonDriving() {
        Point p = point(Kind.TURNTABLE, 1);
        set(p);
        holds.hold(section(up), needs(ray(p, 1)));
        assertEquals(Turnout.THROWN, ray(p, 1).getLockedPosition(), "Dispatcher drives it: held");
        when(up.getMode()).thenReturn(ActiveTrain.MANUAL);
        holds.driverMayHaveChanged(up);
        JUnitUtil.waitFor(() -> !ray(p, 1).isLocked() && !ray(p, 0).isLocked(), "taken over: let go");
        change(p, ray(p, 0), Turnout.THROWN, Source.BUS);
        JUnitUtil.waitFor(100);
        assertEquals(Turnout.THROWN, ray(p, 0).getCommandedState(), "where the person sent it");
        assertTrue(JUnitAppender.verifyNoBacklog(), "nothing said to be sent back");
    }

    @BeforeEach
    public void setUp() {
        JUnitUtil.setUp();
        JUnitUtil.resetProfileManager();
        JUnitUtil.initInternalSensorManager();
        memo = new CanSystemConnectionMemo();
        tc = new TrafficControllerScaffold();
        memo.setTrafficController(tc);
        InstanceManager.setTurnoutManager(new CbusTurnoutManager(memo));
        panel = ThreadingUtil.runOnGUIwithReturn(() -> new LayoutEditor("Put back"));
        holds = new TurnoutHolds();
        up = mock(ActiveTrain.class);
        when(up.getTrainName()).thenReturn("Up");
        down = mock(ActiveTrain.class);
        when(down.getTrainName()).thenReturn("Down");
    }

    @AfterEach
    public void tearDown() {
        holds.releaseAll();
        JUnitAppender.suppressMessagesContaining("Turnout ", "from outside JMRI");
        if (panel != null) {
            ThreadingUtil.runOnGUI(() -> {
                InstanceManager.getDefault(EditorManager.class).remove(panel);
                JUnitUtil.dispose(panel);
            });
        }
        tc.terminateThreads();
        memo.dispose();
        JUnitUtil.deregisterBlockManagerShutdownTask();
        JUnitUtil.tearDown();
    }
}
