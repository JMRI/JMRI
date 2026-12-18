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
 * of. The routes are four looping trains' routes from a MERG member's layout,
 * as Prevent Deadlock made them, with the Sections and Blocks renamed. Each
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

    @BeforeEach
    public void setUp() {
        JUnitUtil.setUp();
    }

    @AfterEach
    public void tearDown() {
        JUnitUtil.tearDown();
    }
}
