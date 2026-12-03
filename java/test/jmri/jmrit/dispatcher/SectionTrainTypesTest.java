package jmri.jmrit.dispatcher;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.junit.jupiter.api.Assertions.*;

import java.awt.Window;
import java.io.File;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;

import javax.swing.JDialog;

import jmri.Block;
import jmri.ConfigureManager;
import jmri.InstanceManager;
import jmri.Section;
import jmri.SectionManager;
import jmri.Transit;
import jmri.TransitManager;
import jmri.TransitSection;
import jmri.jmrit.XmlFile;
import jmri.jmrit.display.layoutEditor.LayoutEditor;
import jmri.managers.configurexml.DefaultSectionManagerXml;
import jmri.util.JUnitUtil;
import jmri.util.junit.annotations.DisabledIfHeadless;

import org.jdom2.Element;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;
import org.netbeans.jemmy.operators.JButtonOperator;
import org.netbeans.jemmy.operators.JDialogOperator;

/**
 * Tests for {@link SectionTrainTypes} and Dispatcher's use of it.
 *
 * @author Keith Bruce Copyright (C) 2026
 */
public class SectionTrainTypesTest {

    private Section section;

    @Test
    public void testSetAndGet() {
        assertTrue(SectionTrainTypes.getNotFor(section).isEmpty(), "for every train by default");
        assertNull(section.getProperty(SectionTrainTypes.PROPERTY));
        SectionTrainTypes.setNotFor(section, Set.of(ActiveTrain.EXPRESS_FREIGHT));
        assertEquals(Set.of(ActiveTrain.EXPRESS_FREIGHT), SectionTrainTypes.getNotFor(section));
        ActiveTrain freight = mock(ActiveTrain.class);
        when(freight.getTrainType()).thenReturn(ActiveTrain.EXPRESS_FREIGHT);
        ActiveTrain passenger = mock(ActiveTrain.class);
        when(passenger.getTrainType()).thenReturn(ActiveTrain.LOCAL_PASSENGER);
        assertTrue(SectionTrainTypes.isClosedTo(section, freight));
        assertFalse(SectionTrainTypes.isClosedTo(section, passenger));
        SectionTrainTypes.setNotFor(section, Set.of());
        assertNull(section.getProperty(SectionTrainTypes.PROPERTY), "property removed when for all");
        assertEquals(7, SectionTrainTypes.getTypes().length);
        assertFalse(SectionTrainTypes.getName(ActiveTrain.MOW).isEmpty());
    }

    @Test
    public void testSavedWithTheSection() {
        SectionTrainTypes.setNotFor(section, Set.of(ActiveTrain.MOW, ActiveTrain.LOCAL_FREIGHT));
        Element e = new DefaultSectionManagerXml().store(InstanceManager.getDefault(SectionManager.class));
        assertNotNull(e);
        String xml = new org.jdom2.output.XMLOutputter().outputString(e);
        assertTrue(xml.contains(SectionTrainTypes.PROPERTY), xml);
    }

    @Test
    public void testSavedFileIsValid(@TempDir File dir) throws Exception {
        // a Section with Blocks and a train type it is not for, stored in a panel file, must pass the schema
        SectionTrainTypes.setNotFor(section, Set.of(ActiveTrain.LOCAL_FREIGHT, ActiveTrain.EXPRESS_FREIGHT));
        JUnitUtil.initConfigureManager();
        ConfigureManager cm = InstanceManager.getDefault(ConfigureManager.class);
        cm.registerConfig(InstanceManager.getDefault(SectionManager.class), jmri.Manager.SECTIONS);
        File file = new File(dir, "notfor.xml");
        assertTrue(cm.storeConfig(file));
        XmlFile xf = new XmlFile() {
        };
        xf.setValidate(XmlFile.Validate.CheckDtdThenSchema);
        Element section = xf.rootFromFile(file).getChild("sections").getChild("section");
        List<String> order = new ArrayList<>();
        for (Element child : section.getChildren()) {
            order.add(child.getName());
        }
        assertEquals("properties", order.get(order.size() - 1), "properties after the Block entries: " + order);
    }

    @Test
    @DisabledIfHeadless
    public void testDispatcherDoesNotAllocate() {
        LayoutEditor le = new LayoutEditor("Section Train Types Test");
        OptionsFile.setDefaultFileName("java/test/jmri/jmrit/dispatcher/dispatcheroptions.xml");
        DispatcherFrame d = InstanceManager.getDefault(DispatcherFrame.class);
        d.setAutoAllocate(true); // no dialog
        ActiveTrain train = mock(ActiveTrain.class);
        when(train.getTrainName()).thenReturn("Train");
        when(train.getActiveTrainName()).thenReturn("Train");
        when(train.getNextTrain()).thenReturn("");
        when(train.getTransit()).thenReturn(mock(Transit.class));
        when(train.getTrainType()).thenReturn(ActiveTrain.EXPRESS_FREIGHT);
        when(train.getTrainTypeText()).thenReturn("EXPRESS_FREIGHT");
        SectionTrainTypes.setNotFor(section, Set.of(ActiveTrain.EXPRESS_FREIGHT));
        AllocationRequest ar = new AllocationRequest(section, 1, Section.FORWARD, train);
        assertNull(d.allocateSection(ar, null), "not allocated");
        assertEquals(Section.FREE, section.getState());
        JUnitUtil.dispose(d);
        JUnitUtil.dispose(le);
    }

    /*
     * The case from the review: a local freight's Transit runs S1, then Main or its alternate Side, then S3.
     * Main is not for local freight. Allocating S1 must choose Side as the next Section, with Auto Allocate and
     * without it (with only one Section left to choose, the dispatcher isn't asked).
     */
    private void routesAround(boolean autoAllocate) {
        LayoutEditor le = new LayoutEditor("Section Train Types Test");
        OptionsFile.setDefaultFileName("java/test/jmri/jmrit/dispatcher/dispatcheroptions.xml");
        DispatcherFrame d = InstanceManager.getDefault(DispatcherFrame.class);
        d.setAutoAllocate(autoAllocate);
        SectionManager sm = InstanceManager.getDefault(SectionManager.class);
        Section main = sm.createNewSection("Main");
        Section side = sm.createNewSection("Side");
        Section s3 = sm.createNewSection("S3");
        main.addBlock(new Block("IB2", "Main Block"));
        side.addBlock(new Block("IB3", "Side Block"));
        s3.addBlock(new Block("IB4", "S3 Block"));
        // every Block empty, so with Auto Allocate the free primary, Main, would be chosen
        for (Section x : List.of(section, main, side, s3)) {
            x.getBlockList().forEach(b -> b.setState(Block.UNOCCUPIED));
        }
        SectionTrainTypes.setNotFor(main, Set.of(ActiveTrain.LOCAL_FREIGHT));
        Transit transit = InstanceManager.getDefault(TransitManager.class).createNewTransit("Goods");
        transit.addTransitSection(new TransitSection(section, 1, Section.FORWARD));
        transit.addTransitSection(new TransitSection(main, 2, Section.FORWARD));
        transit.addTransitSection(new TransitSection(side, 2, Section.FORWARD, true));
        transit.addTransitSection(new TransitSection(s3, 3, Section.FORWARD));
        ActiveTrain train = mock(ActiveTrain.class);
        when(train.getTrainName()).thenReturn("Pickup");
        when(train.getActiveTrainName()).thenReturn("Pickup");
        when(train.getNextTrain()).thenReturn("");
        when(train.getTransit()).thenReturn(transit);
        when(train.getTrainType()).thenReturn(ActiveTrain.LOCAL_FREIGHT);
        when(train.getTrainTypeText()).thenReturn("LOCAL_FREIGHT");
        when(train.getSignalType()).thenReturn(DispatcherFrame.SECTIONSALLOCATED);
        when(train.getNextSectionSeqNumber()).thenReturn(1);
        AllocationRequest ar = new AllocationRequest(section, 1, Section.FORWARD, train);
        // if the dispatcher is asked to choose the next Section, answer OK (the first choice) so the test
        // fails rather than waits
        AtomicBoolean asked = new AtomicBoolean();
        String title = Bundle.getMessage("ChoiceFrameTitle");
        Thread answer = new Thread(() -> {
            while (!Thread.currentThread().isInterrupted()) {
                for (Window w : Window.getWindows()) {
                    if (w instanceof JDialog && w.isShowing() && title.equals(((JDialog) w).getTitle())) {
                        asked.set(true);
                        new JButtonOperator(new JDialogOperator((JDialog) w), "OK").pushNoBlock();
                    }
                }
                try {
                    Thread.sleep(50);
                } catch (InterruptedException e) {
                    return;
                }
            }
        }, "answer next Section choice");
        answer.start();
        AllocatedSection as = d.allocateSection(ar, null);
        answer.interrupt();
        JUnitUtil.waitFor(() -> !answer.isAlive(), "answer thread ended");
        assertFalse(asked.get(), "the dispatcher was not asked to choose");
        assertNotNull(as, "S1 allocated");
        assertSame(side, as.getNextSection(), "routed through the alternate the train may use");
        JUnitUtil.dispose(d);
        JUnitUtil.dispose(le);
    }

    @Test
    @DisabledIfHeadless
    public void testAutoAllocateRoutesThroughAlternate() {
        routesAround(true);
    }

    @Test
    @DisabledIfHeadless
    public void testManualAllocationRoutesThroughAlternate() {
        routesAround(false);
    }

    @Test
    public void testNoTypeIsNeverBarred() {
        // a train with no type is not affected, even by a stored value naming type 0 (none)
        ActiveTrain untyped = mock(ActiveTrain.class);
        when(untyped.getTrainType()).thenReturn(ActiveTrain.NONE);
        section.setProperty(SectionTrainTypes.PROPERTY, "0,1,2,3,4,5,6,7,99");
        assertEquals(Set.of(1, 2, 3, 4, 5, 6, 7), SectionTrainTypes.getNotFor(section));
        assertFalse(SectionTrainTypes.isClosedTo(section, untyped));
        // and a real train set to <none> in the Activate New Train window is such a train
        ActiveTrain none = new ActiveTrain(new jmri.implementation.DefaultTransit("TN"), "None", ActiveTrain.USER);
        none.setTrainType(ActiveTrain.getNoTrainTypeText());
        assertFalse(SectionTrainTypes.isClosedTo(section, none), "Local Freight barred, <none> not");
    }

    @Test
    public void testOpenTo() {
        Section other = InstanceManager.getDefault(SectionManager.class).createNewSection("Other");
        ActiveTrain freight = mock(ActiveTrain.class);
        when(freight.getTrainType()).thenReturn(ActiveTrain.LOCAL_FREIGHT);
        SectionTrainTypes.setNotFor(section, Set.of(ActiveTrain.LOCAL_FREIGHT));
        assertEquals(List.of(other), SectionTrainTypes.openTo(List.of(section, other), freight));
        SectionTrainTypes.setNotFor(other, Set.of(ActiveTrain.LOCAL_FREIGHT));
        assertEquals(List.of(section, other), SectionTrainTypes.openTo(List.of(section, other), freight),
                "none open: all returned, so the allocation is refused as for one Section");
    }

    @BeforeEach
    public void setUp() {
        JUnitUtil.setUp();
        JUnitUtil.resetProfileManager();
        JUnitUtil.initSectionManager();
        section = InstanceManager.getDefault(SectionManager.class).createNewSection("Goods Loop");
        section.addBlock(new Block("IB1", "Loop"));
    }

    @AfterEach
    public void tearDown() {
        JUnitUtil.clearShutDownManager();
        JUnitUtil.deregisterBlockManagerShutdownTask();
        JUnitUtil.tearDown();
    }
}
