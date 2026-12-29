package jmri.jmrit.dispatcher;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;

import jmri.Section;
import jmri.Transit;
import jmri.TransitSection;
import jmri.implementation.DefaultTransit;
import jmri.jmrit.dispatcher.DeadlockCheck.Route;
import jmri.util.JUnitUtil;

import org.junit.jupiter.api.*;

/**
 * Tests where Prevent Deadlock takes a train to be able to stand. A train
 * allocated by Safe Sections stands only in the Sections marked safe in its
 * Transit and at the Transit's end, as Dispatcher allocates for it; any other
 * train, in any Section it can stop in.
 * <p>
 * Sections S1 to S5, with S3 marked safe. The train can stop in every one of
 * them, as one stopping by its speed profile can.
 */
public class DeadlockAvoidancePlacesTest {

    private final List<Section> sections = new ArrayList<>();

    private Transit transit(int... sectionNumbers) {
        Transit transit = new DefaultTransit("T" + sectionNumbers.length);
        for (int i = 0; i < sectionNumbers.length; i++) {
            TransitSection ts = new TransitSection(sections.get(sectionNumbers[i] - 1), i + 1, Section.FORWARD);
            ts.setSafe(sectionNumbers[i] == 3);
            transit.addTransitSection(ts);
        }
        return transit;
    }

    private ActiveTrain train(Transit transit, int allocateMethod, boolean resets) {
        ActiveTrain at = mock(ActiveTrain.class);
        when(at.getTrainName()).thenReturn("T");
        when(at.getTransit()).thenReturn(transit);
        when(at.getMode()).thenReturn(ActiveTrain.AUTOMATIC);
        when(at.getAutoRun()).thenReturn(true);
        when(at.getAllocateMethod()).thenReturn(allocateMethod);
        when(at.getResetWhenDone()).thenReturn(resets);
        when(at.getEndBlockSectionSequenceNumber()).thenReturn(transit.getMaxSequence());
        AutoActiveTrain aat = mock(AutoActiveTrain.class);
        when(aat.canStopIn(any(), anyInt())).thenReturn(true);
        when(at.getAutoActiveTrain()).thenReturn(aat);
        return at;
    }

    private List<Boolean> places(ActiveTrain at) {
        Route r = new DeadlockAvoidance(mock(DispatcherFrame.class), new HashMap<>(), 1000).routeOf(at);
        Assertions.assertNotNull(r);
        List<Boolean> list = new ArrayList<>();
        for (int i = 0; i < r.size(); i++) {
            list.add(r.optionsAt(i).get(0).isPlace());
        }
        return list;
    }

    @Test
    public void testAllocatedBySafeSectionsStandsOnlyInSafeSectionsAndAtItsEnd() {
        ActiveTrain at = train(transit(1, 2, 3, 4, 5), ActiveTrain.ALLOCATE_BY_SAFE_SECTIONS, false);
        Assertions.assertEquals(List.of(false, false, true, false, true), places(at));
    }

    @Test
    public void testAllocatedBySafeSectionsRoundAndRoundStandsAlsoWhereItsLapEnds() {
        // S1 is the first and the last Section of the Transit: the lap is S1 to S4
        ActiveTrain at = train(transit(1, 2, 3, 4, 1), ActiveTrain.ALLOCATE_BY_SAFE_SECTIONS, true);
        Assertions.assertEquals(List.of(true, false, true, false), places(at));
    }

    @Test
    public void testAllocatedBySafeSectionsWithNoneMarkedStandsOnlyAtItsEnd() {
        ActiveTrain at = train(transit(1, 2, 4, 5), ActiveTrain.ALLOCATE_BY_SAFE_SECTIONS, false);
        Assertions.assertEquals(List.of(false, false, false, true), places(at));
    }

    @Test
    public void testAllocatedAnotherWayStandsInAnySectionItCanStopIn() {
        ActiveTrain at = train(transit(1, 2, 3, 4, 5), ActiveTrain.ALLOCATE_AS_FAR_AS_IT_CAN, false);
        Assertions.assertEquals(List.of(true, true, true, true, true), places(at));
    }

    @BeforeEach
    public void setUp() {
        JUnitUtil.setUp();
        for (int i = 1; i <= 5; i++) {
            Section s = mock(Section.class);
            when(s.getDisplayName()).thenReturn("S" + i);
            sections.add(s);
        }
    }

    @AfterEach
    public void tearDown() {
        JUnitUtil.tearDown();
    }

}
