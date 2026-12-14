package jmri.jmrit.dispatcher;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import jmri.Block;
import jmri.Section;
import jmri.jmrit.dispatcher.DeadlockCheck.Option;
import jmri.jmrit.dispatcher.DeadlockCheck.Position;
import jmri.jmrit.dispatcher.DeadlockCheck.Result;
import jmri.jmrit.dispatcher.DeadlockCheck.Route;
import jmri.util.JUnitUtil;

import org.junit.jupiter.api.*;

/**
 * Tests that {@link DeadlockCheck} finds that trains can keep running on a
 * busy layout within a limit its full search of every arrangement runs out
 * of. The routes are trains' routes from a MERG member's layout, as Prevent
 * Deadlock made them, with the Sections and Blocks renamed: four looping
 * trains, and six with a seventh, E1, that runs on to its end. Each
 * step lists the Sections a train may use; "<" marks travel in the Section's
 * reverse direction and "*" a place where the train can stop.
 */
public class DeadlockCheckSearchTest {

    private final Map<String, Section> sections = new HashMap<>();
    private final Map<String, Block> blocks = new HashMap<>();

    private void section(String name, int length, String... blockNames) {
        Section s = mock(Section.class);
        List<Block> list = new ArrayList<>();
        for (String b : blockNames) {
            list.add(blocks.computeIfAbsent(b, k -> mock(Block.class)));
        }
        when(s.getDisplayName()).thenReturn(name);
        when(s.getBlockList()).thenReturn(list);
        when(s.getActualLength()).thenReturn(length);
        sections.put(name, s);
    }

    private Section s(String name) {
        return sections.get(name);
    }

    private Route route(String name, boolean looping, long length, String steps) {
        List<List<Option>> list = new ArrayList<>();
        for (String step : steps.trim().split("\\s+")) {
            List<Option> options = new ArrayList<>();
            for (String o : step.split("\\|")) {
                boolean place = o.endsWith("*");
                String n = place ? o.substring(0, o.length() - 1) : o;
                boolean reverse = n.endsWith("<");
                n = reverse ? n.substring(0, n.length() - 1) : n;
                options.add(new Option(s(n), reverse ? Section.REVERSE : Section.FORWARD, place));
            }
            list.add(options);
        }
        return new Route(name, list, looping, length);
    }

    private static Position at(int progress, Section... held) {
        return new Position(progress, Arrays.asList(held));
    }

    private Map<Route, Position> fourTrains() {
        section("S1", 1150, "B1");
        section("S2", 1275, "B2", "B3");
        section("S3", 875, "B4");
        section("S4", 1290, "B5");
        section("S5", 307, "B6");
        section("S6", 457, "B7");
        section("S7", 1219, "B8");
        section("S8", 609, "B9");
        section("S9", 1060, "B10");
        section("S10", 787, "B11");
        section("S11", 508, "B12");
        section("S12", 402, "B13", "B14");
        section("S13", 800, "B15");
        section("S14", 304, "B16");
        section("S15", 838, "B17");
        section("S16", 800, "B18");
        section("S17", 200, "B19");
        section("S18", 440, "B20", "B21");
        section("S19", 1090, "B2");
        section("S20", 185, "B3");
        section("S21", 1202, "B13", "B14", "B18");
        section("S22", 1582, "B17", "B16", "B20", "B21");
        Route t1 = route("T1", true, 1110,
                "S1<* S2<* S3<* S4<* S5<*");
        Route t2 = route("T2", true, 137,
                "S6<* S7<* S8<* S9<*|S10<* S11<* S12<* S2<* S13<* S2* S12* S11* S9*|S10* S8* S7*");
        Route t3 = route("T3", true, 152,
                "S14<* S15<* S5<* S16<* S12<* S17<* S7<* S8<* S9<*|S10<* S11<* S12<* S2<* S3<* S18<*");
        Route t4 = route("T4", true, 600,
                "S4* S3* S19* S20 S1*|S21* S5 S4*|S22* S3* S19* S20 S12 S11 S9*|S10* S8* S7* S17 S12 S16* S5");
        Map<Route, Position> state = new LinkedHashMap<>();
        state.put(t1, at(0, s("S1")));
        state.put(t2, at(0, s("S6")));
        state.put(t3, at(8, s("S9"), s("S8"), s("S7"), s("S17")));
        state.put(t4, at(4, s("S21"), s("S20"), s("S19"), s("S3"), s("S4")));
        return state;
    }

    private Map<Route, Position> sevenTrains() {
        section("S1", 315, "B1");
        section("S2", 152, "B2");
        section("S3", 457, "B3");
        section("S4", 470, "B4");
        section("S5", 1219, "B5");
        section("S6", 609, "B6");
        section("S7", 787, "B7");
        section("S8", 1060, "B8");
        section("S9", 508, "B9");
        section("S10", 402, "B10", "B11");
        section("S11", 200, "B12");
        section("S12", 804, "B13");
        section("S13", 1469, "B14", "B15");
        section("S14", 800, "B16");
        section("S15", 355, "B17");
        section("S16", 1150, "B18");
        section("S17", 1275, "B19", "B20");
        section("S18", 875, "B21");
        section("S19", 1290, "B22");
        section("S20", 307, "B23");
        section("S21", 304, "B24");
        section("S22", 838, "B25");
        section("S23", 800, "B26");
        section("S24", 440, "B27", "B28");
        section("S25", 1090, "B19");
        section("S26", 185, "B20");
        section("S27", 1202, "B10", "B11", "B26");
        section("S28", 1582, "B25", "B24", "B27", "B28");
        section("S29", 1400, "B29");
        section("S30", 587, "B20", "B10", "B11");
        section("S31", 150, "B30");
        section("S32", 482, "B31");
        section("S33", 500, "B32");
        Route e1 = route("E1", false, 161,
                "S1<* S2<* S3<*|S4<* S5<* S6<* S7<*|S8<* S9<* S10<* S11<* S5<* S12<* S13* S14* S13<* S15<* "
                + "S13* S14* S13<* S12* S5* S3*|S4* S2* S1*");
        Route l1 = route("L1", true, 1110,
                "S16<* S17<* S18<* S19<* S20<*");
        Route l2 = route("L2", true, 137,
                "S3<* S5<* S6<* S8<*|S7<* S9<* S10<* S17<* S14<* S17* S10* S9* S8*|S7* S6* S5*");
        Route l3 = route("L3", true, 152,
                "S21<* S22<* S20<* S23<* S10<* S11<* S5<* S6<* S8<*|S7<* S9<* S10<* S17<* S18<* S24<*");
        Route l4 = route("L4", true, 600,
                "S19* S18* S25* S26 S16*|S27* S20 S19*|S28* S18* S25* S26 S10 S9 S8*|S7* S6* S5* S11 S10 "
                + "S23* S20");
        Route l5 = route("L5", true, 187,
                "S29* S14* S25* S30* S23* S20* S22* S31* S32* S31<* S22<* S20<* S23<* S30<* S25<* S14<*");
        Route l6 = route("L6", true, 380,
                "S33<* S31<* S22<* S20<* S16<*|S27<* S17<* S18<*|S14<* S13<* S12* S5* S4* S5<* S12<* S13* "
                + "S18*|S14* S17* S16*|S27* S20* S22* S31*");
        Map<Route, Position> state = new LinkedHashMap<>();
        state.put(e1, at(2, s("S4")));
        state.put(l1, at(0, s("S16")));
        state.put(l2, at(0, s("S3")));
        state.put(l3, at(8, s("S8"), s("S6"), s("S5"), s("S11")));
        state.put(l4, at(4, s("S27"), s("S26"), s("S25"), s("S18"), s("S19")));
        state.put(l5, at(0, s("S29")));
        state.put(l6, at(0, s("S33")));
        return state;
    }

    @Test
    public void testFullSearchFindsThemSafeGivenRoom() {
        assertEquals(Result.SAFE, new DeadlockCheck(Collections.emptyList(), 20000).check(fourTrains()));
    }

    @Test
    public void testSafeWithinALimitTheFullSearchRunsOutOf() {
        // the full search lists more than 5,000 arrangements before it decides; a search that can go back finds
        // a round in which every train keeps running well within that
        assertEquals(Result.SAFE, new DeadlockCheck(Collections.emptyList(), 5000).check(fourTrains()));
    }

    @Test
    public void testATrainThatEndsIsMovedOutOfTheWayFirst() {
        // with E1's moves tried after the looping trains', the search runs out of 50,000 arrangements
        assertEquals(Result.SAFE, new DeadlockCheck(Collections.emptyList(), 50000).check(sevenTrains()));
    }

    @Test
    public void testAMoveAlongTheRoundFoundIsKnownToBeSafe() {
        Map<Route, Position> start = sevenTrains();
        DeadlockCheck.ArrangementCache cache = new DeadlockCheck.ArrangementCache();
        assertEquals(Result.SAFE, new DeadlockCheck(Collections.emptyList(), 50000).check(start, cache));
        // the round is searched from the first train that can move (E1 first, as it ends, then the others in
        // turn): one move on, the trains are known to keep running from what that check found, so even a limit
        // of one arrangement is enough
        DeadlockCheck one = new DeadlockCheck(Collections.emptyList(), 1);
        Map<Route, Position> after = null;
        for (Route r : start.keySet()) {
            List<DeadlockCheck.Move> moves = one.moves(r, start.get(r), start);
            if (!moves.isEmpty()) {
                after = new LinkedHashMap<>(start);
                after.put(r, moves.get(0).getTo());
                break;
            }
        }
        Assertions.assertNotNull(after, "a train can move");
        assertEquals(Result.SAFE, one.check(after, cache));
    }

    @BeforeEach
    public void setUp() {
        JUnitUtil.setUp();
    }

    @AfterEach
    public void tearDown() {
        JUnitUtil.tearDown();
    }
}
