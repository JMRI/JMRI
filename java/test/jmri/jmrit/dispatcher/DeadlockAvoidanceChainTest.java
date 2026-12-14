package jmri.jmrit.dispatcher;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.io.File;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;

import jmri.InstanceManager;
import jmri.Section;
import jmri.Transit;
import jmri.TransitManager;
import jmri.TransitSection;
import jmri.jmrit.dispatcher.DeadlockCheck.Option;
import jmri.jmrit.dispatcher.DeadlockCheck.Route;
import jmri.util.JUnitUtil;

import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;

/**
 * Tests that {@link DeadlockAvoidance} follows a train, when it ends, into
 * the train its Train Info names next, for as long as each next train starts
 * by itself.
 * <p>
 * A single line A1, S1, B1. Out runs from A1 to B1 and names Back next,
 * which runs from B1 to A1.
 */
public class DeadlockAvoidanceChainTest {

    private Section a1;
    private Section s1;
    private Section b1;
    private Transit out;

    private Section section(String name) {
        Section s = mock(Section.class);
        when(s.getSystemName()).thenReturn("IY" + name);
        when(s.getDisplayName()).thenReturn(name);
        when(s.getDisplayName(any())).thenReturn(name);
        when(s.getBlockList()).thenReturn(new ArrayList<>());
        when(s.getActualLength()).thenReturn(1000);
        return s;
    }

    private Transit transit(String name, Section... sections) throws Exception {
        Transit t = InstanceManager.getDefault(TransitManager.class).createNewTransit("IZ" + name, name);
        int seq = 1;
        for (Section s : sections) {
            t.addTransitSection(new TransitSection(s, seq++, Section.FORWARD));
        }
        return t;
    }

    private void trainInfo(String file, String transit, int delayedStart, String next) throws Exception {
        TrainInfo info = new TrainInfo();
        info.setTransitName(transit);
        info.setTrainName(file);
        info.setStartBlockSeq(1);
        info.setDestinationBlockSeq(3);
        info.setDelayedStart(delayedStart);
        info.setTerminateWhenDone(true);
        info.setNextTrain(next);
        new TrainInfoFile().writeTrainInfo(info, file);
    }

    private ActiveTrain train(String next) {
        ActiveTrain at = mock(ActiveTrain.class);
        when(at.getTrainName()).thenReturn("Out");
        when(at.getTransit()).thenReturn(out);
        when(at.getMode()).thenReturn(ActiveTrain.MANUAL);   // a driver can stop anywhere: every Section a place
        when(at.getStartBlockSectionSequenceNumber()).thenReturn(1);
        when(at.getEndBlockSectionSequenceNumber()).thenReturn(3);
        when(at.getNextTrain()).thenReturn(next);
        when(at.getAllocationDirectionFromSectionAndSeq(any(), anyInt())).thenReturn(Section.FORWARD);
        return at;
    }

    private static List<String> sections(Route r) {
        List<String> names = new ArrayList<>();
        for (int i = 0; i < r.size(); i++) {
            List<String> step = new ArrayList<>();
            for (Option o : r.optionsAt(i)) {
                step.add(o.getSection().getDisplayName());
            }
            names.add(String.join("|", step));
        }
        return names;
    }

    private Route routeOf(ActiveTrain at) {
        DispatcherFrame df = mock(DispatcherFrame.class);
        when(df.getActiveTrainsList()).thenReturn(new ArrayList<>(List.of(at)));
        return new DeadlockAvoidance(df, new HashMap<>(), DeadlockCheck.DEFAULT_BUDGET).routeOf(at);
    }

    @Test
    public void testNoNextTrain() {
        Route r = routeOf(train("None"));
        assertEquals(List.of("A1", "S1", "B1"), sections(r));
        assertFalse(r.isLooping(), "ends at B1");
    }

    @Test
    public void testOnIntoTheNextTrainsTransit() throws Exception {
        trainInfo("back.xml", "Back", ActiveTrain.NODELAY, "None");
        Route r = routeOf(train("back.xml"));
        assertEquals(List.of("A1", "S1", "B1", "S1", "A1"), sections(r), "out, then back, from where Out ended");
        assertFalse(r.isLooping(), "ends at A1");
    }

    @Test
    public void testNotIntoATrainThatWaitsForASensor() throws Exception {
        trainInfo("back.xml", "Back", ActiveTrain.SENSORDELAY, "None");
        Route r = routeOf(train("back.xml"));
        assertEquals(List.of("A1", "S1", "B1"), sections(r), "Back may wait for good: Out stands at B1");
        assertFalse(r.isLooping());
    }

    @Test
    public void testAChainBackToItsOwnTransitLoops() throws Exception {
        trainInfo("out.xml", "Out", ActiveTrain.NODELAY, "back.xml");
        trainInfo("back.xml", "Back", ActiveTrain.NODELAY, "out.xml");
        Route r = routeOf(train("back.xml"));
        assertEquals(List.of("A1", "S1", "B1", "S1"), sections(r), "one lap: out and back, then out again");
        assertTrue(r.isLooping());
    }

    @BeforeEach
    public void setUp(@TempDir File dir) throws Exception {
        JUnitUtil.setUp();
        JUnitUtil.resetProfileManager(new jmri.profile.NullProfile(dir));
        jmri.util.FileUtil.createDirectory(jmri.util.FileUtil.getUserFilesPath() + "dispatcher" + File.separator
                + "traininfo");
        a1 = section("A1");
        s1 = section("S1");
        b1 = section("B1");
        out = transit("Out", a1, s1, b1);
        transit("Back", b1, s1, a1);
    }

    @AfterEach
    public void tearDown() {
        JUnitUtil.deregisterBlockManagerShutdownTask();
        JUnitUtil.tearDown();
    }

}
