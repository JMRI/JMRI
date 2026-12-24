package jmri.jmrit.dispatcher;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.File;
import java.io.IOException;
import java.util.List;

import jmri.InstanceManager;
import jmri.Section;
import jmri.Transit;
import jmri.TransitManager;
import jmri.TransitSection;
import jmri.TransitSectionAction;
import jmri.implementation.DefaultSection;
import jmri.util.JUnitAppender;
import jmri.util.JUnitUtil;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.Mockito;

/**
 * Tests for LoadTrainActionCheck: the warnings for Load Train actions that
 * can't load a train.
 *
 * @author Keith Bruce Copyright (C) 2026
 */
public class LoadTrainActionCheckTest {

    @TempDir
    File folder;

    private TrainInfoFile files;
    private Transit round;

    /** A Transit with one Section, whose only action loads a train info file. */
    private Transit transitLoading(String systemName, String userName, String file) {
        Transit transit = InstanceManager.getDefault(TransitManager.class).createNewTransit(systemName, userName);
        Section section = new DefaultSection("IY:" + systemName, "Platform " + userName);
        assertEquals(userName, transit.getUserName());
        TransitSection ts = new TransitSection(section, 1, Section.FORWARD);
        if (file != null) {
            ts.addAction(new TransitSectionAction(TransitSectionAction.ENTRY, TransitSectionAction.LOADTRAININFO,
                    0, 0, TransitSectionAction.LOCOADDRESSTYPEDEFAULT, "", file));
        }
        transit.addTransitSection(ts);
        return transit;
    }

    private void write(String file, String transit, boolean adHoc) throws IOException {
        TrainInfo info = new TrainInfo();
        info.setTransitName(transit);
        info.setTransitId(transit);
        info.setDynamicTransit(adHoc);
        info.setTrainName("Next");
        files.writeTrainInfo(info, file);
    }

    @Test
    public void testNoLoadTrainActions() {
        Transit plain = transitLoading("TT2", "Plain", null);
        // the folder is not read for a Transit with no Load Train action
        TrainInfoFile unread = Mockito.mock(TrainInfoFile.class);
        assertTrue(LoadTrainActionCheck.check(plain, unread).isEmpty());
        Mockito.verifyNoInteractions(unread);
    }

    @Test
    public void testFileMissing() {
        assertEquals(List.of("the Load Train action in Section Platform Round of Transit Round names train "
                + "info file \"Back.xml\", which is not in the train info folder. No train will be loaded there."),
                LoadTrainActionCheck.check(round, files));
    }

    @Test
    public void testFileNamesItsTransit() throws IOException {
        write("Back.xml", "Round", false);
        assertTrue(LoadTrainActionCheck.check(round, files).isEmpty(), "by user name");
        write("Back.xml", round.getSystemName(), false);
        assertTrue(LoadTrainActionCheck.check(round, files).isEmpty(), "by system name");
    }

    @Test
    public void testFileNamesAMissingTransit() throws IOException {
        write("Back.xml", "Renamed", false);
        assertEquals(List.of("the Load Train action in Section Platform Round of Transit Round loads train "
                + "info file \"Back.xml\", which names Transit \"Renamed\", and there is no such Transit. "
                + "No train will be loaded there."),
                LoadTrainActionCheck.check(round, files));
    }

    @Test
    public void testFileForAnAdHocTransit() throws IOException {
        write("Back.xml", "", true);
        assertTrue(LoadTrainActionCheck.check(round, files).isEmpty(),
                "Dispatcher makes an ad hoc Transit when the train starts");
    }

    /** The warning is logged as the automatic train is created. */
    @Test
    public void testWarnedAsTheTrainIsCreated() {
        InstanceManager.setDefault(DispatcherFrame.class, Mockito.mock(DispatcherFrame.class));
        ActiveTrain train = new ActiveTrain(round, "Express", ActiveTrain.USER);
        new AutoActiveTrain(train);
        JUnitAppender.assertWarnMessage("Train Express: the Load Train action in Section Platform Round of Transit Round "
                + "names train info file \"Back.xml\", which is not in the train info folder. "
                + "No train will be loaded there.");
    }

    @BeforeEach
    public void setUp() {
        JUnitUtil.setUp();
        JUnitUtil.resetProfileManager();
        files = new TrainInfoFile();
        files.setFileLocation(folder.getPath() + File.separator);
        round = transitLoading("TT1", "Round", "Back.xml");
    }

    @AfterEach
    public void tearDown() {
        JUnitUtil.deregisterBlockManagerShutdownTask();
        JUnitUtil.tearDown();
    }
}
